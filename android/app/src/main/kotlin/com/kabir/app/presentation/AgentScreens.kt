package com.kabir.app.presentation

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kabir.app.device.CalendarReader
import com.kabir.app.engine.KabirEngine
import com.kabir.app.notifications.NotificationStore
import com.kabir.core.*
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

/** Loading / error / success, so no result is ever shown without a real response behind it. */
sealed interface Load<out T> {
    data object Idle : Load<Nothing>
    data object Busy : Load<Nothing>
    data class Failed(val message: String) : Load<Nothing>
    data class Done<T>(val value: T) : Load<T>
}

private suspend fun <T> attempt(block: suspend () -> T): Load<T> =
    try { Load.Done(block()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Load.Failed(e.message ?: "Something went wrong.") }

@Composable
private fun StateLine(state: Load<*>) {
    when (state) {
        Load.Busy -> Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Text("  Working…", color = Muted, fontSize = 13.sp) }
        is Load.Failed -> Text(state.message, color = Warn, fontSize = 13.sp)
        else -> {}
    }
}

private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun JsonObject.arr(k: String) = (this[k] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

@Composable
fun AgentScreen(engine: KabirEngine, onBack: () -> Unit, onRoutines: () -> Unit, onMissions: () -> Unit, onMemory: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    PageFrame("Agent tools", onBack) {
        BriefingSection(engine)
        Section("AGENT") {
            Text("Missions run multi-step tasks you can watch, pause and cancel. Memory holds only what you approve. Routines are saved action lists.", color = Muted, fontSize = 12.sp)
            Button(onClick = onMissions, Modifier.fillMaxWidth()) { Text("Agent missions") }
            Button(onClick = onMemory, Modifier.fillMaxWidth()) { Text("Memory") }
            Button(onClick = onRoutines, Modifier.fillMaxWidth()) { Text("Smart routines") }
            val list = remember { engine.routines.enabled() }
            list.forEach { r -> OutlinedButton(onClick = { engine.runRoutine(r); onMissions() }, Modifier.fillMaxWidth()) { Text("Run ${r.name}") } }
        }
        StudySection(engine)
        NotificationSection(engine)
        Section("SCREEN INTELLIGENCE") {
            Text(
                "Share a screenshot, image or PDF to Kabir from any app's Share menu. Only that file is sent to your Kabir server, only when you share it. " +
                    "Kabir never captures your screen on its own.",
                color = Muted, fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun BriefingSection(engine: KabirEngine) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = engine.agentPrefs
    var place by remember { mutableStateOf(prefs.place) }
    var calendar by remember { mutableStateOf(prefs.useCalendar && CalendarReader.allowed(context)) }
    var speak by remember { mutableStateOf(prefs.speakBriefing) }
    var state by remember { mutableStateOf<Load<JsonObject>>(Load.Idle) }
    val askCalendar = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        calendar = ok; prefs.useCalendar = ok
    }
    Section("DAILY BRIEFING") {
        OutlinedTextField(place, { place = it.take(80); prefs.place = it }, Modifier.fillMaxWidth(), label = { Text("Your city (for weather)") }, singleLine = true)
        Toggle("Include today's calendar", "Read-only. Asks for Calendar permission.", calendar) { on ->
            if (on && !CalendarReader.allowed(context)) askCalendar.launch(android.Manifest.permission.READ_CALENDAR)
            else { calendar = on; prefs.useCalendar = on }
        }
        Toggle("Read it aloud", "Speaks the briefing when it arrives.", speak) { speak = it; prefs.speakBriefing = it }
        Button(onClick = { state = Load.Busy; scope.launch { state = attempt { engine.dailyBriefing() } } }, enabled = state != Load.Busy) { Text("Get my briefing") }
        StateLine(state)
        (state as? Load.Done)?.value?.let { b ->
            Text(b.s("text"), fontSize = 14.sp)
            val missing = (b["unavailable"] as? JsonArray)?.joinToString("; ") { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }.orEmpty()
            if (missing.isNotEmpty()) Text("Not available: $missing", color = Muted, fontSize = 12.sp)
            (b["news"] as? JsonObject)?.arr("sources")?.forEach { src ->
                val url = src.s("url")
                TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }) { Text("[${src["id"]}] ${src.s("title")}", maxLines = 1) }
            }
            OutlinedButton(onClick = { engine.speak(b.s("text").take(900)) }) { Text("Read aloud") }
        }
    }
}

@Composable
private fun StudySection(engine: KabirEngine) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var topic by remember { mutableStateOf("") }
    var pdf by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }
    var state by remember { mutableStateOf<Load<JsonObject>>(Load.Idle) }
    var pdfError by remember { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        pdfError = ""
        val bytes = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readNBytes(5_000_001) } }.getOrNull()
        when {
            bytes == null || bytes.isEmpty() -> pdfError = "I couldn't read that file."
            bytes.size > 5_000_000 -> pdfError = "That PDF is larger than 5 MB."
            else -> pdf = (uri.lastPathSegment ?: "document.pdf") to bytes
        }
    }
    fun go(mode: String) {
        state = Load.Busy
        scope.launch {
            state = attempt {
                engine.study(buildJsonObject {
                    put("mode", mode); put("topic", topic)
                    if (mode == "quiz") put("count", 5)
                    if (mode == "plan") put("days", 7)
                    pdf?.let { (_, b) -> put("file", buildJsonObject { put("mime", "application/pdf"); put("data", java.util.Base64.getEncoder().encodeToString(b)) }) }
                })
            }
        }
    }
    Section("STUDY COMPANION") {
        OutlinedTextField(topic, { topic = it.take(200) }, Modifier.fillMaxWidth(), label = { Text("Topic or question") })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { pick.launch(arrayOf("application/pdf")) }) { Text(if (pdf == null) "Attach PDF" else "PDF attached") }
            if (pdf != null) TextButton(onClick = { pdf = null }) { Text("Remove") }
        }
        if (pdfError.isNotEmpty()) Text(pdfError, color = Warn, fontSize = 12.sp)
        val ready = (topic.isNotBlank() || pdf != null) && state != Load.Busy
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = { go("explain") }, enabled = ready, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Explain") }
            Button(onClick = { go("quiz") }, enabled = ready, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Quiz") }
            Button(onClick = { go("plan") }, enabled = ready, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Plan") }
            Button(onClick = { go("revise") }, enabled = ready, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Revise") }
        }
        StateLine(state)
        (state as? Load.Done)?.value?.let { StudyResult(it, engine) }
    }
}

@Composable
private fun StudyResult(r: JsonObject, engine: KabirEngine) {
    when (r.s("mode")) {
        "explain" -> {
            r.arr("steps").forEachIndexed { i, st -> Text("${i + 1}. ${st.s("title")}", fontWeight = FontWeight.SemiBold); Text(st.s("body"), fontSize = 14.sp) }
            if (r.s("summary").isNotEmpty()) Text("In short: ${r.s("summary")}", color = Muted, fontSize = 13.sp)
            if (r.s("spoken").isNotEmpty()) OutlinedButton(onClick = { engine.speak(r.s("spoken")) }) { Text("Hear it") }
        }
        "quiz" -> Quiz(r.arr("questions"), r["requested"]?.jsonPrimitive?.intOrNull ?: 0)
        "plan" -> r.arr("days").forEach { d ->
            Text("Day ${d["day"]?.jsonPrimitive?.content}: ${d.s("focus")} (${d["minutes"]?.jsonPrimitive?.content ?: 0} min)", fontWeight = FontWeight.SemiBold)
            (d["tasks"] as? JsonArray)?.forEach { Text("• ${(it as? JsonPrimitive)?.contentOrNull.orEmpty()}", fontSize = 14.sp) }
        }
        else -> {
            Text(r.s("summary"))
            (r["keyPoints"] as? JsonArray)?.forEach { Text("• ${(it as? JsonPrimitive)?.contentOrNull.orEmpty()}", fontSize = 14.sp) }
            r.arr("flashcards").forEach { c -> var open by remember(c) { mutableStateOf(false) }; OutlinedButton(onClick = { open = !open }, Modifier.fillMaxWidth()) { Text(if (open) c.s("back") else c.s("front")) } }
        }
    }
}

@Composable
private fun Quiz(questions: List<JsonObject>, requested: Int) {
    var index by remember(questions) { mutableIntStateOf(0) }
    var chosen by remember(questions) { mutableStateOf<Int?>(null) }
    var score by remember(questions) { mutableIntStateOf(0) }
    if (questions.size < requested) Text("Only ${questions.size} of $requested questions passed my checks.", color = Muted, fontSize = 12.sp)
    if (index >= questions.size) { Text("Finished: $score of ${questions.size} correct.", fontWeight = FontWeight.SemiBold); return }
    val q = questions[index]
    val answer = q["answer"]?.jsonPrimitive?.intOrNull ?: -1
    Text("Question ${index + 1} of ${questions.size}", color = Muted, fontSize = 12.sp)
    Text(q.s("question"), fontWeight = FontWeight.SemiBold)
    (q["options"] as? JsonArray)?.forEachIndexed { i, o ->
        val label = (o as? JsonPrimitive)?.contentOrNull.orEmpty()
        val mark = when { chosen == null -> ""; i == answer -> "  ✓"; i == chosen -> "  ✗"; else -> "" }
        OutlinedButton(onClick = { if (chosen == null) { chosen = i; if (i == answer) score++ } }, Modifier.fillMaxWidth()) { Text(label + mark) }
    }
    if (chosen != null) {
        if (q.s("explanation").isNotEmpty()) Text(q.s("explanation"), color = Muted, fontSize = 13.sp)
        Button(onClick = { index++; chosen = null }) { Text(if (index == questions.lastIndex) "Finish" else "Next") }
    }
}

@Composable
private fun NotificationSection(engine: KabirEngine) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = engine.notifPrefs
    var enabled by remember { mutableStateOf(prefs.enabled) }
    var allowed by remember { mutableStateOf(prefs.allowed) }
    var blocked by remember { mutableStateOf(prefs.blocked) }
    var state by remember { mutableStateOf<Load<JsonObject>>(Load.Idle) }
    var tasks by remember { mutableStateOf<List<TaskCandidate>>(emptyList()) }
    val access = NotificationStore.listenerEnabled(context)
    Section("NOTIFICATION INTELLIGENCE (OPTIONAL)") {
        Text(
            "Off by default. Choose the apps Kabir may read. Codes, banking messages and your blocked words are never read or sent. " +
                "Notification text stays in memory only and is sent to your server only when you tap Summarize.",
            color = Muted, fontSize = 12.sp,
        )
        Toggle("Use notifications", if (access) "Android access is on." else "Android access is off. Tap below to grant it.", enabled) { enabled = it; prefs.enabled = it }
        OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) { Text("Open Android notification access") }
        val apps = NotificationStore.knownApps()
        if (enabled && apps.isEmpty()) Text("Apps appear here after they post a notification.", color = Muted, fontSize = 12.sp)
        if (enabled) apps.forEach { (pkg, label) ->
            Toggle(label, pkg, pkg in allowed) { on ->
                allowed = if (on) allowed + pkg else allowed - pkg
                prefs.allowed = allowed
                if (!on) NotificationStore.forget(pkg)
            }
        }
        OutlinedTextField(blocked, { blocked = it; prefs.blocked = it }, Modifier.fillMaxWidth(), label = { Text("Blocked words (comma separated)") })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { state = Load.Busy; scope.launch { state = attempt { engine.summarizeNotifications() } } }, enabled = enabled && access && state != Load.Busy) { Text("Summarize") }
            OutlinedButton(onClick = { tasks = engine.notificationTasks() }, enabled = enabled && access) { Text("Find tasks") }
        }
        StateLine(state)
        (state as? Load.Done)?.value?.let { r ->
            Text(r.s("summary"))
            if (r.s("dropped") != "0") Text("${r.s("dropped")} private-looking notifications were left out.", color = Muted, fontSize = 12.sp)
        }
        tasks.forEach { t ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${t.app}: ${t.text}", Modifier.weight(1f), fontSize = 13.sp)
                TextButton(onClick = { engine.memory.add(MemoryCategory.PROJECT, t.text.take(60), t.text); tasks = tasks - t }) { Text("Save task") }
            }
        }
        if (tasks.isEmpty() && state is Load.Idle) Text("Tasks are only suggestions; nothing is saved until you tap Save task.", color = Muted, fontSize = 11.sp)
    }
}
