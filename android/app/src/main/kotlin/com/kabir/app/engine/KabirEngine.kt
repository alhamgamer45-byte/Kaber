package com.kabir.app.engine

import android.Manifest
import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.Settings
import android.speech.SpeechRecognizer
import android.widget.Toast
import com.kabir.app.ai.BackendClient
import com.kabir.app.data.MemoryRepository
import com.kabir.app.data.SecureStore
import com.kabir.app.device.AndroidDeviceController
import com.kabir.app.permissions.Permissions
import com.kabir.app.research.ResearchService
import com.kabir.app.settings.AppSettings
import com.kabir.app.settings.SettingsRepository
import com.kabir.app.voice.SpeechInput
import com.kabir.app.voice.SpeechOutput
import com.kabir.app.voice.VoiceListener
import com.kabir.core.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

enum class OrbState { IDLE, LISTENING, THINKING, SPEAKING }
enum class Kind { USER, KABIR, STATUS, OK, FAIL, NOTICE }
data class Message(
    val kind: Kind,
    val text: String,
    val sources: List<Source> = emptyList(),
    val id: Long = nextId(),
) {
    private companion object {
        var counter = System.currentTimeMillis()
        fun nextId() = ++counter
    }
}

sealed interface Prompt {
    data class Confirm(val title: String, val detail: String, val answer: CompletableDeferred<Boolean>) : Prompt
    data class Choose(val title: String, val options: List<String>, val answer: CompletableDeferred<Int?>) : Prompt
    class Pick(val answer: CompletableDeferred<Contact?>) : Prompt {
        var launched = false
    }
}

data class UiState(
    val messages: List<Message> = emptyList(),
    val orb: OrbState = OrbState.IDLE,
    val level: Float = 0f,
    val partial: String = "",
    val prompt: Prompt? = null,
    val connection: Connection = Connection.NOT_CONFIGURED,
    val connectionDetail: String = "",
    val busy: Boolean = false,
)

class KabirEngine(private val app: Application) : UserPrompter {
    private val scope = MainScope()
    private val secure = SecureStore(app)
    private val settingsRepo = SettingsRepository(app, secure)

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings
    private val _ui = MutableStateFlow(UiState(messages = loadHistory()))
    val ui: StateFlow<UiState> = _ui

    /** True while the floating panel is on screen, so the bubble can hide. */
    val panelOpen = MutableStateFlow(false)
    private var surfaces = 0

    private val accessChannel = Channel<Access>(Channel.CONFLATED)
    val accessRequests: Flow<Access> = accessChannel.receiveAsFlow()

    val memory = MemoryRepository(secure) { _settings.value.memoryEnabled }
    private val device = AndroidDeviceController(app) { accessChannel.trySend(it) }
    private var backend: BackendClient? = null
    private val info = ResearchService({ backend }, { report ->
        add(Message(Kind.KABIR, report.toDisplayText(), report.sources))
    }) { speak -> briefingOutcome(speak) }
    private val observed = ObservedPrompter(this)
    private val pipeline = ActionPipeline(device, info, observed, memory) {
        ActionSettings(_settings.value.directCall, _settings.value.countryCode)
    }
    val agentPrefs = com.kabir.app.agent.AgentPrefs(app)
    val notifPrefs = com.kabir.app.notifications.NotifPrefsRepository(app)

    /** Missions, memory and routines are controlled in one place, whether by AI, voice or the screens. Saved encrypted on this phone. */
    val agent = AgentTools(
        pipeline, device, observed, memory.book, { _settings.value.memoryEnabled },
        RoutineBook(Persist({ secure.get(ROUTINES) ?: legacyRoutines() }, { secure.put(ROUTINES, it); com.kabir.app.agent.RoutineScheduler.refresh(app, it) })),
        scope, Persist({ secure.get(MISSIONS) }, { secure.put(MISSIONS, it) }),
    ) { m ->
        val ok = m.state == MissionState.COMPLETED
        add(Message(if (ok) Kind.OK else Kind.FAIL, m.summary()))
        if (surfaces == 0) Toast.makeText(app, m.summary().take(160), Toast.LENGTH_LONG).show()
    }
    val routines get() = agent.routines
    val missions: StateFlow<Mission?> get() = agent.runner.current
    val missionHistory: StateFlow<List<Mission>> get() = agent.runner.history
    fun pauseMission() = agent.runner.pause()
    fun resumeMission() = agent.runner.resume()
    fun cancelMission() = agent.runner.cancel()
    fun dismissMission() = agent.runner.dismiss()
    fun retryMission(id: String? = null): Boolean = agent.runner.continueMission(id) != null

    private fun legacyRoutines(): String? = app.getSharedPreferences("routines", android.content.Context.MODE_PRIVATE).getString("list", null)
        ?.let { """{"routines":$it,"runs":[]}""" }

    private val assistant = Assistant(
        ai = object : AiClient {
            override suspend fun chat(messages: JsonArray, memories: List<String>): JsonArray {
                val client = backend ?: error("The AI backend isn't set up yet.")
                return client.chat(messages, memories).also { client.providerNote?.let { n -> add(Message(Kind.STATUS, n)) } }
            }
        },
        pipeline = pipeline,
        memories = { q -> if (_settings.value.memoryEnabled && _settings.value.shareMemory) memory.relevant(q) else emptyList() },
        onStatus = { text, ok -> add(Message(if (ok == null) Kind.STATUS else if (ok) Kind.OK else Kind.FAIL, text)) },
        agent = agent,
    )

    private val speaker = SpeechOutput(
        app,
        onSpeaking = { speaking ->
            _ui.update {
                when {
                    speaking -> it.copy(orb = OrbState.SPEAKING)
                    it.orb == OrbState.SPEAKING -> it.copy(orb = OrbState.IDLE, level = 0f)
                    else -> it
                }
            }
        },
        onWord = {
            scope.launch {
                _ui.update { it.copy(level = 0.9f) }
                delay(110)
                _ui.update { if (it.orb == OrbState.SPEAKING) it.copy(level = 0.25f) else it }
            }
        },
    )

    private val microphone = SpeechInput(app, object : VoiceListener {
        override fun onPartial(text: String) = _ui.update { it.copy(partial = text) }
        override fun onLevel(level: Float) = _ui.update { it.copy(level = level) }
        override fun onFinal(text: String) {
            idle()
            send(text)
        }
        override fun onError(message: String) {
            idle()
            add(Message(Kind.FAIL, message))
        }
    })

    private var job: Job? = null
    private var checking: Job? = null

    init {
        // Re-arm scheduled routines (WorkManager keeps them across restarts; this also repairs anything out of date).
        secure.get(ROUTINES)?.let { com.kabir.app.agent.RoutineScheduler.refresh(app, it) }
        scope.launch {
            settingsRepo.settings.collect {
                val urlChanged = it.serverUrl != _settings.value.serverUrl || backend == null
                _settings.value = it
                if (urlChanged) configureBackend()
            }
        }
    }

    val token: String get() = settingsRepo.token

    private fun configureBackend() {
        val url = _settings.value.serverUrl
        val token = settingsRepo.token
        backend = if (url.isBlank() || token.isBlank()) null else BackendClient(url, token)
        checkConnection(fresh = false)
    }

    private fun hasInternet(): Boolean {
        val manager = app.getSystemService(ConnectivityManager::class.java)
        return manager.getNetworkCapabilities(manager.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    fun checkConnection(fresh: Boolean) {
        checking?.cancel()
        val client = backend
        if (client == null) {
            _ui.update { it.copy(connection = Connection.NOT_CONFIGURED, connectionDetail = "") }
            return
        }
        checking = scope.launch {
            _ui.update { it.copy(connection = Connection.CONNECTING, connectionDetail = "") }
            val internet = hasInternet()
            val status = if (internet) client.status(fresh) else null
            _ui.update {
                it.copy(
                    connection = ConnectionRules.classify(true, internet, status?.httpStatus, status?.aiOk),
                    connectionDetail = status?.detail.orEmpty(),
                )
            }
        }
    }

    /** Label to result; null means "can't be checked from here". */
    suspend fun diagnose(): List<Pair<String, Boolean?>> {
        val client = backend
        val status = if (client != null && hasInternet()) client.status(true) else null
        return listOf(
            "Server address and token saved" to (client != null),
            "Internet available" to hasInternet(),
            "Server reachable" to (status?.httpStatus != null),
            "Token accepted" to (status?.httpStatus == 200),
            "AI answered${status?.model?.takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""}" to (status?.aiOk == true),
            "Research key configured (not test-run)" to (status?.researchConfigured == true),
            "Speech recognition installed" to SpeechRecognizer.isRecognitionAvailable(app),
            "Voice for spoken replies found" to speaker.voices().isNotEmpty(),
            "Microphone permission" to Permissions.granted(app, Manifest.permission.RECORD_AUDIO),
            "Contacts permission" to Permissions.has(app, Access.CONTACTS),
            "Brightness access" to Permissions.has(app, Access.WRITE_SETTINGS),
            "Floating assistant (overlay) access" to Settings.canDrawOverlays(app),
        ) + (status?.detail?.takeIf { it.isNotEmpty() }?.let { listOf("Server says: $it" to null) } ?: emptyList())
    }

    fun voices() = speaker.voices()

    fun save(settings: AppSettings, token: String? = null) {
        scope.launch {
            if (token != null) settingsRepo.token = token
            settingsRepo.save(settings)
            _settings.value = settings
            if (!settings.saveHistory) secure.put(HISTORY, "[]")
            if (token != null) configureBackend()
        }
    }

    // --- Surfaces: the full app or the floating panel ---
    fun surfaceShown() { surfaces++ }
    fun surfaceHidden() {
        surfaces = (surfaces - 1).coerceAtLeast(0)
        stopListening()
    }

    // --- Voice ---
    fun toggleListening() {
        if (_ui.value.orb == OrbState.LISTENING) {
            stopListening()
            return
        }
        if (_ui.value.busy) return
        speaker.stop() // tapping the mic interrupts Kabir
        _ui.update { it.copy(orb = OrbState.LISTENING, partial = "") }
        microphone.start(_settings.value.language)
    }

    private fun idle() = _ui.update { it.copy(orb = OrbState.IDLE, partial = "", level = 0f) }

    fun stopListening() {
        microphone.release()
        if (_ui.value.orb == OrbState.LISTENING) idle()
    }

    fun speak(text: String) = speaker.speak(text, _settings.value.speechRate, _settings.value.voiceName)
    fun stopSpeaking() = speaker.stop()
    fun note(text: String) = add(Message(Kind.FAIL, text))

    // --- Requests ---
    fun send(text: String) {
        val request = text.trim()
        if (request.isEmpty() || _ui.value.busy) return
        speaker.stop()
        add(Message(Kind.USER, request))
        _ui.update { it.copy(busy = true, orb = OrbState.THINKING) }
        job = scope.launch {
            try {
                val turn = assistant.handle(request)
                add(Message(if (turn.notice) Kind.NOTICE else Kind.KABIR, turn.reply))
                // A command opened another app: still tell the user what happened.
                if (surfaces == 0) Toast.makeText(app, turn.reply.take(200), Toast.LENGTH_LONG).show()
                if (_settings.value.voiceOutput && !turn.notice) speak(turn.reply)
                if (!turn.offline) _ui.update { it.copy(connection = Connection.ONLINE, connectionDetail = "") }
                else if (backend != null) checkConnection(fresh = true)
            } finally {
                _ui.update { it.copy(busy = false, orb = if (it.orb == OrbState.THINKING) OrbState.IDLE else it.orb) }
                persist()
            }
        }
    }

    /** Re-runs the most recent request. Confirmations apply again. */
    fun retry() {
        _ui.value.messages.lastOrNull { it.kind == Kind.USER }?.let { send(it.text) }
    }

    fun cancel() {
        job?.cancel()
        speaker.stop()
        dismissPrompt()
    }

    fun clearConversation() {
        cancel()
        assistant.reset()
        _ui.update { it.copy(messages = emptyList()) }
        persist()
    }

    private fun add(message: Message) = _ui.update { state ->
        // A repeated notice moves to the bottom instead of piling up.
        val kept = if (message.kind != Kind.NOTICE) state.messages
        else state.messages.filterNot { it.kind == Kind.NOTICE && it.text == message.text }
        state.copy(messages = (kept + message).takeLast(100))
    }

    // --- History (encrypted, on this phone only) ---
    private fun persist() {
        if (!_settings.value.saveHistory) return
        val snapshot = _ui.value.messages.takeLast(40)
        scope.launch {
            withContext(Dispatchers.IO) {
                val json = buildJsonArray {
                    snapshot.forEach { m ->
                        addJsonObject {
                            put("kind", m.kind.name)
                            put("text", m.text)
                            putJsonArray("sources") {
                                m.sources.forEach { s ->
                                    addJsonObject { put("id", s.id); put("title", s.title); put("url", s.url); put("date", s.date) }
                                }
                            }
                        }
                    }
                }
                secure.put(HISTORY, json.toString())
            }
        }
    }

    private fun loadHistory(): List<Message> = runCatching {
        Json.parseToJsonElement(secure.get(HISTORY) ?: "[]").jsonArray.map { element ->
            val o = element.jsonObject
            Message(
                Kind.valueOf(o.getValue("kind").jsonPrimitive.content),
                o.getValue("text").jsonPrimitive.content,
                o.getValue("sources").jsonArray.map {
                    val s = it.jsonObject
                    Source(
                        s.getValue("id").jsonPrimitive.int, s.getValue("title").jsonPrimitive.content,
                        s.getValue("url").jsonPrimitive.content, s.getValue("date").jsonPrimitive.contentOrNull,
                    )
                },
            )
        }
    }.getOrDefault(emptyList())

    // --- Prompts ---
    override suspend fun confirm(title: String, detail: String): Boolean {
        if (surfaces == 0) return false // nobody can see the question, so the answer is no
        val answer = CompletableDeferred<Boolean>()
        return ask(Prompt.Confirm(title, detail, answer)) { answer.await() }
    }

    override suspend fun choose(title: String, options: List<String>): Int? {
        if (surfaces == 0) return null
        val answer = CompletableDeferred<Int?>()
        return ask(Prompt.Choose(title, options, answer)) { answer.await() }
    }

    override suspend fun pickContact(): Contact? {
        if (surfaces == 0) return null
        val answer = CompletableDeferred<Contact?>()
        return ask(Prompt.Pick(answer)) { answer.await() }
    }

    private suspend fun <T> ask(prompt: Prompt, wait: suspend () -> T): T {
        _ui.update { it.copy(prompt = prompt) }
        return try { wait() } finally { _ui.update { it.copy(prompt = null) } }
    }

    fun dismissPrompt() {
        when (val prompt = _ui.value.prompt) {
            is Prompt.Confirm -> prompt.answer.complete(false)
            is Prompt.Choose -> prompt.answer.complete(null)
            is Prompt.Pick -> prompt.answer.complete(null)
            null -> Unit
        }
    }

    fun contactPicked(uri: Uri?) {
        val prompt = _ui.value.prompt as? Prompt.Pick ?: return
        scope.launch {
            prompt.answer.complete(uri?.let { com.kabir.app.contacts.ContactRepository(app).picked(it) })
        }
    }

    private companion object { const val HISTORY = "history"; const val ROUTINES = "routines2"; const val MISSIONS = "missions" }

    // ---- KABIR 3.0 agent features (all go through your own backend; nothing is faked) ----

    /** Starts the routine as a tracked mission. Returns the honest outcome ("started", never "done"). */
    fun runRoutine(r: Routine, trigger: Trigger = Trigger.MANUAL) {
        val outcome = agent.runRoutine(r, trigger)
        add(Message(if (outcome.ok) Kind.STATUS else Kind.FAIL, outcome.message))
    }

    fun runRoutineById(id: String) {
        val r = routines.list().firstOrNull { it.id == id } ?: return note("That routine no longer exists.")
        runRoutine(r, Trigger.SCHEDULE)
    }

    private fun client() = backend ?: throw com.kabir.app.ai.BackendException("The AI backend isn't set up yet. Open Settings.")

    private suspend fun briefingOutcome(speak: Boolean): Outcome = try {
        val b = dailyBriefing(speak)
        val text = (b["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (text.isEmpty()) Outcome.failure("The briefing came back empty.") else { add(Message(Kind.KABIR, text)); Outcome.success(text.take(600)) }
    } catch (e: com.kabir.app.ai.BackendException) { Outcome.failure(e.message ?: "The briefing failed.") }

    suspend fun dailyBriefing(speakNow: Boolean = false): JsonObject {
        val events = if (agentPrefs.useCalendar) com.kabir.app.device.CalendarReader.today(app) else emptyList()
        val text = client().briefing(agentPrefs.place, events, memory.tasks())
        if (speakNow || agentPrefs.speakBriefing) (text["text"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.let { speak(it.take(900)) }
        return text
    }

    suspend fun analyze(mime: String, bytes: ByteArray, mode: String, question: String) = client().analyze(mime, bytes, mode, question)
    suspend fun study(body: JsonObject) = client().study(body)

    /** Only opted-in apps, never codes or bank messages, and only when the user asks for a summary. */
    suspend fun summarizeNotifications(): JsonObject {
        val items = com.kabir.core.NotificationIntel.eligible(com.kabir.app.notifications.NotificationStore.snapshot(), notifPrefs.toCore())
        if (items.isEmpty()) throw com.kabir.app.ai.BackendException("No notifications from your allowed apps are waiting.")
        return client().summarizeNotifications(com.kabir.core.NotificationIntel.payload(items))
    }

    fun notificationTasks() = com.kabir.core.NotificationIntel.extractTasks(com.kabir.app.notifications.NotificationStore.snapshot(), notifPrefs.toCore())
}
