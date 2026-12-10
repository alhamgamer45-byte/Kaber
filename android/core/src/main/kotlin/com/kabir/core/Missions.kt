package com.kabir.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.*
import kotlin.math.abs

enum class StepState { PENDING, RUNNING, DONE, FAILED, SKIPPED }

/** CREATED -> PLANNING -> AWAITING_APPROVAL -> RUNNING <-> AWAITING_USER_INPUT / PAUSED -> COMPLETED | FAILED | CANCELLED */
enum class MissionState {
    CREATED, PLANNING, AWAITING_APPROVAL, RUNNING, AWAITING_USER_INPUT, PAUSED, COMPLETED, FAILED, CANCELLED;
    val terminal get() = this == COMPLETED || this == FAILED || this == CANCELLED
}

data class MissionEvent(val at: Long, val text: String)

/** verified: true = read back from the phone, false = read back and wrong, null = the phone can't be asked. */
data class MissionStep(
    val id: String, val title: String, val action: Action, val state: StepState = StepState.PENDING,
    val needsConfirmation: Boolean = false, val startedAt: Long? = null, val finishedAt: Long? = null,
    val result: String = "", val error: String = "", val verified: Boolean? = null,
) {
    val toolName: String get() = ActionCodec.encode(action)?.get("tool")?.jsonPrimitive?.contentOrNull ?: action::class.simpleName.orEmpty()
}

data class Mission(
    val id: String, val name: String, val request: String, val state: MissionState, val steps: List<MissionStep>,
    val events: List<MissionEvent>, val createdAt: Long, val updatedAt: Long, val routineId: String? = null,
) {
    val done get() = steps.count { it.state == StepState.DONE }
    val progress: Float get() = if (steps.isEmpty()) 0f else done / steps.size.toFloat()
    val currentStep: MissionStep? get() = steps.firstOrNull { it.state == StepState.RUNNING } ?: steps.firstOrNull { it.state == StepState.PENDING }

    fun summary(): String = buildString {
        append("Mission '$name' (${state.name.lowercase().replace('_', ' ')}): $done of ${steps.size} steps done.")
        steps.forEachIndexed { i, s ->
            val note = s.error.ifEmpty { s.result }
            append("\n${i + 1}. ${s.title}: ${s.state.name.lowercase()}${if (note.isNotEmpty()) " ($note)" else ""}")
        }
    }
}

object ActionText {
    fun describe(a: Action): String = when (a) {
        is Action.OpenApp -> "Open ${a.name}"
        is Action.SearchContact -> "Find contact ${a.name}"
        is Action.Dial -> "Call ${a.to.name ?: a.to.number}"
        is Action.Sms -> "Prepare SMS to ${a.to.name ?: a.to.number}"
        is Action.WhatsApp -> "Prepare WhatsApp to ${a.to.name ?: a.to.number}"
        is Action.SetBrightness -> "Set brightness to ${a.percent}%"
        is Action.AdjustBrightness -> "Brightness ${if (a.up) "up" else "down"}"
        is Action.SetVolume -> "Set ${a.stream.name.lowercase()} volume to ${a.percent}%"
        is Action.AdjustVolume -> "${a.stream.name.lowercase().replaceFirstChar { it.uppercase() }} volume ${a.direction.name.lowercase()}"
        is Action.Flashlight -> "Torch ${a.state.name.lowercase()}"
        is Action.OpenPanel -> "Open ${a.panel.name.lowercase().replace('_', ' ')} settings"
        is Action.OpenScreen -> "Open ${a.screen.name.lowercase()}"
        is Action.Alarm -> "Alarm at %02d:%02d".format(a.hour, a.minute)
        is Action.Timer -> "Timer for ${a.seconds / 60} min"
        is Action.Reminder -> "Remind in ${a.inMinutes} min: ${a.text}"
        is Action.Event -> "Calendar event: ${a.title}"
        Action.Battery -> "Check battery"
        Action.DeviceInfo -> "Check device info"
        Action.CurrentTime -> "Check the time"
        is Action.Weather -> "Weather in ${a.place}"
        is Action.Research -> "Research: ${a.topic}"
        is Action.Remember -> "Remember ${a.key}"
        is Action.Briefing -> if (a.speak) "Read the daily briefing" else "Show the daily briefing"
        Action.ShowTasks -> "Show pending tasks"
        is Action.SaveMemory -> "Save ${a.category.label.lowercase()}: ${a.title}"
        is Action.Mission -> "Mission ${a.title}"
        is Action.MissionControl -> "Mission ${a.op.name.lowercase()}"
        is Action.RunRoutine -> "Run routine ${a.name}"
        is Action.SearchMemory -> "Search memory: ${a.query}"
        is Action.UpdateMemory -> "Update memory ${a.title}"
        is Action.DeleteMemory -> "Delete memory ${a.title}"
        is Action.ListMemories -> "List memories"
        is Action.CreateRoutine -> "Create routine ${a.name}"
        is Action.EditRoutine -> "Edit routine ${a.name}"
        is Action.PauseRoutine -> "${if (a.paused) "Pause" else "Enable"} routine ${a.name}"
        is Action.DeleteRoutine -> "Delete routine ${a.name}"
        Action.ListRoutines -> "List routines"
    }

    /** Steps that reach other people, create reminders or change stored data need the user's authorization up front. */
    fun needsConfirmation(a: Action) = a is Action.Dial || a is Action.Sms || a is Action.WhatsApp || a is Action.Event ||
        a is Action.Remember || a is Action.Reminder || a is Action.Alarm || a is Action.SaveMemory
}

/** Lets the runner know when the user is being asked something, so the state can read AWAITING_USER_INPUT. */
class ObservedPrompter(private val inner: UserPrompter) : UserPrompter {
    @Volatile var listener: (Boolean) -> Unit = {}
    private suspend fun <T> watch(block: suspend () -> T): T { listener(true); try { return block() } finally { listener(false) } }
    override suspend fun confirm(title: String, detail: String) = watch { inner.confirm(title, detail) }
    override suspend fun choose(title: String, options: List<String>) = watch { inner.choose(title, options) }
    override suspend fun pickContact() = watch { inner.pickContact() }
}

object MissionCodec {
    fun encode(list: List<Mission>): String = buildJsonArray {
        list.forEach { m ->
            val steps = m.steps.map { ActionCodec.encode(it.action) }
            if (steps.any { it == null }) return@forEach
            add(buildJsonObject {
                put("id", m.id); put("name", m.name); put("request", m.request); put("state", m.state.name)
                put("created", m.createdAt); put("updated", m.updatedAt); m.routineId?.let { put("routineId", it) }
                put("steps", buildJsonArray {
                    m.steps.forEachIndexed { i, s ->
                        add(buildJsonObject {
                            put("id", s.id); put("title", s.title); put("state", s.state.name); put("confirm", s.needsConfirmation)
                            put("action", steps[i]!!)
                            s.startedAt?.let { put("startedAt", it) }; s.finishedAt?.let { put("finishedAt", it) }
                            put("result", s.result); put("error", s.error); s.verified?.let { put("verified", it) }
                        })
                    }
                })
                put("events", buildJsonArray { m.events.forEach { add(buildJsonObject { put("at", it.at); put("text", it.text) }) } })
            })
        }
    }.toString()

    fun decode(json: String): List<Mission> = try {
        (Json.parseToJsonElement(json) as JsonArray).mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
            val steps = (o["steps"] as? JsonArray)?.map { se ->
                val so = se as? JsonObject ?: return@mapNotNull null
                fun t(k: String) = (so[k] as? JsonPrimitive)?.contentOrNull
                val action = ActionCodec.decode(so["action"] ?: return@mapNotNull null) ?: return@mapNotNull null
                MissionStep(
                    t("id") ?: return@mapNotNull null, t("title").orEmpty(), action,
                    StepState.entries.firstOrNull { it.name == t("state") } ?: StepState.PENDING,
                    (so["confirm"] as? JsonPrimitive)?.booleanOrNull ?: false,
                    t("startedAt")?.toLongOrNull(), t("finishedAt")?.toLongOrNull(), t("result").orEmpty(), t("error").orEmpty(),
                    (so["verified"] as? JsonPrimitive)?.booleanOrNull,
                )
            } ?: return@mapNotNull null
            Mission(
                s("id") ?: return@mapNotNull null, s("name").orEmpty(), s("request").orEmpty(),
                MissionState.entries.firstOrNull { it.name == s("state") } ?: return@mapNotNull null, steps,
                (o["events"] as? JsonArray)?.mapNotNull { ev -> (ev as? JsonObject)?.let { MissionEvent((it["at"] as? JsonPrimitive)?.longOrNull ?: 0L, (it["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()) } }.orEmpty(),
                s("created")?.toLongOrNull() ?: 0L, s("updated")?.toLongOrNull() ?: 0L, s("routineId"),
            )
        }
    } catch (e: Exception) { emptyList() }
}

/**
 * Deterministic mission engine. Every step goes through [exec] (validation, permission, confirmation and the real
 * Android call). A step is DONE only if the phone reported success and, where it can be asked, the value reads back correctly.
 * Missions run in the background scope and are saved after every change, so the last ones can be inspected after a restart.
 */
class MissionRunner(
    private val device: DeviceGateway,
    private val user: UserPrompter,
    private val scope: CoroutineScope,
    private val exec: suspend (Action) -> Outcome,
    private val store: Persist? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onFinished: (Mission) -> Unit = {},
) {
    private val _current = MutableStateFlow<Mission?>(null)
    val current: StateFlow<Mission?> = _current
    private val _history = MutableStateFlow<List<Mission>>(emptyList())
    /** Newest first. */
    val history: StateFlow<List<Mission>> = _history

    private val lock = Any()
    private var pauseGate: CompletableDeferred<Unit>? = null
    private var job: Job? = null
    @Volatile private var cancelled = false
    private var counter = 0L

    val active get() = job?.isActive == true

    init {
        val loaded = store?.load?.invoke()?.let { MissionCodec.decode(it) }.orEmpty()
        // A mission that was still running when the app closed did not finish; say so instead of pretending.
        _history.value = loaded.map { m ->
            if (m.state.terminal) m else m.copy(
                state = MissionState.CANCELLED,
                steps = m.steps.map { if (it.state == StepState.PENDING || it.state == StepState.RUNNING) it.copy(state = StepState.SKIPPED, error = "Kabir was closed before this ran") else it },
                events = m.events + MissionEvent(clock(), "Interrupted: Kabir was closed before this finished."),
            )
        }.sortedByDescending { it.createdAt }
        counter = loaded.maxOfOrNull { it.id.removePrefix("mi").toLongOrNull() ?: 0 } ?: 0
        (user as? ObservedPrompter)?.listener = { waiting -> setWaiting(waiting) }
    }

    fun pause() = synchronized(lock) { if (active && pauseGate == null && current.value?.state?.terminal == false) pauseGate = CompletableDeferred() }
    fun resume() = synchronized(lock) { pauseGate?.complete(Unit); pauseGate = null }
    fun cancel() { cancelled = true; resume() }
    fun dismiss() { if (!active) _current.value = null }
    fun get(id: String) = _history.value.firstOrNull { it.id == id }

    /** Starts a new mission in the background. Returns null if another one is still running. */
    fun start(name: String, request: String, actions: List<Action>, routineId: String? = null): Mission? {
        synchronized(lock) {
            if (active) return null
            val now = clock()
            val id = "mi${++counter}"
            val steps = actions.mapIndexed { i, a -> MissionStep("$id-s${i + 1}", ActionText.describe(a), a, needsConfirmation = ActionText.needsConfirmation(a)) }
            val m = Mission(id, name, request, MissionState.CREATED, steps, listOf(MissionEvent(now, "Mission created with ${steps.size} steps.")), now, now, routineId)
            cancelled = false
            publish(m)
            job = scope.launch { execute(approval = true) }
            return m
        }
    }

    /** Retries failed steps and runs what was skipped or left pending. Finished steps are not repeated. */
    fun continueMission(id: String? = null): Mission? {
        synchronized(lock) {
            if (active) return null
            val m = (id?.let { get(it) } ?: _history.value.firstOrNull { !it.state.isComplete() }) ?: return null
            if (m.state == MissionState.COMPLETED) return null
            val reset = m.copy(
                state = MissionState.CREATED,
                steps = m.steps.map { if (it.state != StepState.DONE) it.copy(state = StepState.PENDING, error = "", result = "", startedAt = null, finishedAt = null, verified = null) else it },
                events = m.events + MissionEvent(clock(), "Continuing: retrying unfinished steps."),
            )
            cancelled = false
            publish(reset)
            job = scope.launch { execute(approval = reset.steps.any { it.state == StepState.PENDING && it.needsConfirmation }) }
            return reset
        }
    }

    private fun MissionState.isComplete() = this == MissionState.COMPLETED

    private fun publish(m: Mission) {
        val n = m.copy(updatedAt = clock())
        synchronized(lock) {
            _current.value = n
            _history.value = (listOf(n) + _history.value.filterNot { it.id == n.id }).take(30)
        }
        store?.save?.invoke(MissionCodec.encode(_history.value))
    }

    private fun edit(f: (Mission) -> Mission) { val c = _current.value ?: return; publish(f(c)) }
    private fun event(text: String) = edit { it.copy(events = it.events + MissionEvent(clock(), text)) }
    private fun state(s: MissionState, note: String? = null) = edit { it.copy(state = s, events = if (note != null) it.events + MissionEvent(clock(), note) else it.events) }
    private fun step(i: Int, f: (MissionStep) -> MissionStep) = edit { m -> m.copy(steps = m.steps.mapIndexed { j, s -> if (j == i) f(s) else s }) }

    private fun setWaiting(waiting: Boolean) {
        val c = _current.value ?: return
        if (waiting && c.state == MissionState.RUNNING) state(MissionState.AWAITING_USER_INPUT)
        else if (!waiting && c.state == MissionState.AWAITING_USER_INPUT) state(MissionState.RUNNING)
    }

    private fun finish(s: MissionState, from: Int, why: String, note: String? = null) {
        edit { m -> m.copy(steps = m.steps.mapIndexed { j, st -> if (j >= from && st.state == StepState.PENDING) st.copy(state = StepState.SKIPPED, error = why) else st }) }
        state(s, note ?: "Mission ${s.name.lowercase()}.")
    }

    private suspend fun execute(approval: Boolean) {
        try {
            state(MissionState.PLANNING, "Plan ready.")
            val pendingSensitive = _current.value!!.steps.filter { it.state == StepState.PENDING && it.needsConfirmation }
            if (approval && pendingSensitive.isNotEmpty()) {
                state(MissionState.AWAITING_APPROVAL, "Waiting for your approval.")
                val m = _current.value!!
                val list = m.steps.mapIndexed { i, s -> "${i + 1}. ${s.title}${if (s.needsConfirmation) "  (needs your approval)" else ""}" }
                if (!user.confirm("Run mission '${m.name}'?", list.joinToString("\n"))) {
                    finish(MissionState.CANCELLED, 0, "Not approved", "You did not approve the mission.")
                    return
                }
            }
            state(MissionState.RUNNING, "Started.")
            val total = _current.value!!.steps.size
            for (i in 0 until total) {
                if (_current.value!!.steps[i].state == StepState.DONE) continue
                if (cancelled) { finish(MissionState.CANCELLED, i, "Cancelled", "Cancelled by you."); return }
                val gate = synchronized(lock) { pauseGate }
                if (gate != null) {
                    state(MissionState.PAUSED, "Paused.")
                    gate.await()
                    if (cancelled) { finish(MissionState.CANCELLED, i, "Cancelled", "Cancelled by you."); return }
                    state(MissionState.RUNNING, "Resumed.")
                }
                val action = _current.value!!.steps[i].action
                step(i) { it.copy(state = StepState.RUNNING, startedAt = clock()) }
                event("Step ${i + 1}: ${_current.value!!.steps[i].title}")
                val outcome = try { exec(action) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Outcome.failure(e.message ?: "The action failed.") }
                if (!outcome.ok) {
                    step(i) { it.copy(state = StepState.FAILED, finishedAt = clock(), error = outcome.message) }
                    finish(MissionState.FAILED, i + 1, "Skipped because step ${i + 1} failed", "Step ${i + 1} failed: ${outcome.message}")
                    return
                }
                val (verified, note) = verify(action)
                if (verified == false) {
                    step(i) { it.copy(state = StepState.FAILED, finishedAt = clock(), error = note, verified = false) }
                    finish(MissionState.FAILED, i + 1, "Skipped because step ${i + 1} failed", "Step ${i + 1} failed verification: $note")
                    return
                }
                step(i) { it.copy(state = StepState.DONE, finishedAt = clock(), result = "${outcome.message} - $note", verified = verified) }
            }
            state(MissionState.COMPLETED, "All steps completed.")
        } catch (e: kotlinx.coroutines.CancellationException) {
            _current.value?.let { if (!it.state.terminal) finish(MissionState.CANCELLED, 0, "Cancelled", "Stopped.") }
            throw e
        } finally {
            synchronized(lock) { pauseGate = null }
            _current.value?.takeIf { it.state.terminal }?.let(onFinished)
        }
    }

    private fun verify(a: Action): Pair<Boolean?, String> = when (a) {
        is Action.SetBrightness -> {
            val now = device.brightnessPercent()
            when {
                now == null -> null to "could not read brightness back"
                abs(now - a.percent) <= 8 -> true to "verified: brightness is $now%"
                else -> false to "brightness reads $now%, not ${a.percent}%"
            }
        }
        else -> null to "reported by the phone; not readable afterwards"
    }
}
