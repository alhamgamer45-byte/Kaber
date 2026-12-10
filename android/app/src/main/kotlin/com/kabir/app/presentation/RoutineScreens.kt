package com.kabir.app.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kabir.app.engine.KabirEngine
import com.kabir.core.*

private val DAYS = listOf(1 to "Mon", 2 to "Tue", 3 to "Wed", 4 to "Thu", 5 to "Fri", 6 to "Sat", 7 to "Sun")
private fun two(n: Int) = n.toString().padStart(2, '0')
private fun Schedule.label() = "${if (days.isEmpty() || days.size == 7) "Every day" else DAYS.filter { it.first in days }.joinToString(" ") { it.second }} at ${two(hour)}:${two(minute)}"
private val QUICK = listOf("brightness 50", "volume 40", "5 minute timer", "torch off", "open YouTube")

@Composable
fun RoutinesScreen(engine: KabirEngine, onBack: () -> Unit) {
    var tick by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<Routine?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Routine?>(null) }
    var notice by remember { mutableStateOf("") }
    val list = remember(tick) { engine.routines.list() }

    if (creating || editing != null) {
        RoutineEditor(engine, editing, onClose = { creating = false; editing = null; tick++ })
        return
    }
    PageFrame("Smart routines", onBack) {
        Text(
            "A routine is a saved list of actions. Run it from here, by voice (say its name), from a home-screen shortcut, or on a schedule. " +
                "Scheduled routines show a notification at the time; tap it and Kabir runs the routine, because Android doesn't let apps change settings silently in the background. " +
                "Kabir never listens or watches in the background.",
            color = Muted, fontSize = 12.sp,
        )
        Button(onClick = { creating = true }) { Text("New routine") }
        if (notice.isNotEmpty()) Text(notice, color = Warn, fontSize = 12.sp)
        list.forEach { r ->
            Section("${r.name.uppercase()}${if (r.enabled) "" else "  (PAUSED)"}") {
                Text("Say: ${r.phrases.firstOrNull() ?: r.name.lowercase()}", color = Muted, fontSize = 12.sp)
                r.schedule?.let { Text("Scheduled: ${it.label()}", color = Cyan, fontSize = 12.sp) }
                if (r.shortcut) Text("Home-screen shortcut on", color = Cyan, fontSize = 12.sp)
                r.steps.forEachIndexed { i, a -> Text("${i + 1}. ${ActionText.describe(a)}", fontSize = 13.sp) }
                engine.routines.runs(r.id).take(2).forEach { Text("Last run ${stamp(it.at)} (${it.trigger.name.lowercase()}): ${it.result}", color = Muted, fontSize = 11.sp) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(enabled = r.enabled, onClick = { engine.runRoutine(r); notice = "Started ${r.name}. Watch it on the Missions page." }) { Text("Run") }
                    TextButton(onClick = { editing = r }) { Text("Edit") }
                    TextButton(onClick = { deleting = r }) { Text("Delete") }
                    Spacer(Modifier.weight(1f))
                    Text(if (r.enabled) "On" else "Paused", color = Muted, fontSize = 12.sp)
                    Switch(r.enabled, { on -> engine.routines.update(r.id) { it.copy(enabled = on) }; tick++ })
                }
            }
        }
        OutlinedButton(onClick = { engine.routines.restoreDefaults(); tick++ }) { Text("Restore Morning, Night and Study") }
    }
    deleting?.let { r ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete ${r.name}?") }, text = { Text("This cannot be undone.") },
            confirmButton = { TextButton(onClick = { engine.routines.delete(r.id); deleting = null; tick++ }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Keep") } })
    }
}

@Composable
private fun RoutineEditor(engine: KabirEngine, existing: Routine?, onClose: () -> Unit) {
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var phrase by remember { mutableStateOf(existing?.phrases?.firstOrNull().orEmpty()) }
    var icon by remember { mutableStateOf(existing?.icon ?: "bolt") }
    var steps by remember { mutableStateOf(existing?.steps ?: emptyList<Action>()) }
    var days by remember { mutableStateOf(existing?.schedule?.days ?: emptySet()) }
    var scheduled by remember { mutableStateOf(existing?.schedule != null) }
    var hour by remember { mutableIntStateOf(existing?.schedule?.hour ?: 7) }
    var minute by remember { mutableIntStateOf(existing?.schedule?.minute ?: 0) }
    var shortcut by remember { mutableStateOf(existing?.shortcut ?: false) }
    var command by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }

    fun addStep(text: String) {
        val a = OfflineIntents.parse(text)
        when {
            a == null || a is Action.AgentAction -> error = "I didn't understand that action. Try \"volume 40\", \"brightness 30\", \"open Spotify\" or \"10 minute timer\"."
            steps.size >= ToolValidator.MAX_MISSION_STEPS -> error = "A routine can have up to ${ToolValidator.MAX_MISSION_STEPS} actions."
            else -> { steps = steps + a; command = ""; error = "" }
        }
    }

    PageFrame(if (existing == null) "New routine" else "Edit routine", onClose) {
        OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
        OutlinedTextField(phrase, { phrase = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Voice phrase (optional)") }, singleLine = true)
        Text("Icon", color = Muted, fontSize = 12.sp)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(Routines.ICONS) { i -> FilterChip(selected = icon == i, onClick = { icon = i }, label = { Text(i.replace('_', ' ')) }) }
        }
        Section("ACTIONS (in order)") {
            if (steps.isEmpty()) Text("No actions yet.", color = Muted)
            steps.forEachIndexed { i, a ->
                Column {
                    Text("${i + 1}. ${ActionText.describe(a)}", fontWeight = FontWeight.Medium, fontSize = 13.sp)
                    ActionParams.number(a)?.let { p ->
                        var v by remember(a) { mutableFloatStateOf(p.value.toFloat()) }
                        Text("${p.label}: ${v.toInt()}", color = Muted, fontSize = 11.sp)
                        Slider(v, { v = it }, valueRange = p.min.toFloat()..p.max.toFloat(), onValueChangeFinished = {
                            ActionParams.withNumber(a, v.toInt())?.let { n -> steps = steps.mapIndexed { j, s -> if (j == i) n else s } }
                        })
                    }
                    ActionParams.text(a)?.let { (label, value) ->
                        var t by remember(a) { mutableStateOf(value) }
                        OutlinedTextField(t, { t = it; ActionParams.withText(a, it)?.let { n -> steps = steps.mapIndexed { j, s -> if (j == i) n else s } } },
                            Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true)
                    }
                    Row {
                        TextButton(enabled = i > 0, onClick = { steps = ActionParams.move(steps, i, i - 1) }) { Text("Up") }
                        TextButton(enabled = i < steps.lastIndex, onClick = { steps = ActionParams.move(steps, i, i + 1) }) { Text("Down") }
                        TextButton(onClick = { steps = steps.filterIndexed { j, _ -> j != i } }) { Text("Remove") }
                    }
                }
            }
            OutlinedTextField(command, { command = it.take(120) }, Modifier.fillMaxWidth(), label = { Text("Add an action, e.g. \"volume 40\"") }, singleLine = true)
            Button(onClick = { addStep(command) }, enabled = command.isNotBlank()) { Text("Add action") }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { items(QUICK) { q -> AssistChip(onClick = { addStep(q) }, label = { Text(q) }) } }
            if (error.isNotEmpty()) Text(error, color = Warn, fontSize = 12.sp)
        }
        Section("WHEN") {
            Text("Manual and voice always work. You can also add:", color = Muted, fontSize = 12.sp)
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Run at a set time", Modifier.weight(1f)); Switch(scheduled, { scheduled = it }) }
            if (scheduled) {
                Text("Days (none selected = every day)", color = Muted, fontSize = 12.sp)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(DAYS) { (n, label) -> FilterChip(selected = n in days, onClick = { days = if (n in days) days - n else days + n }, label = { Text(label) }) }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { hour = (hour + 23) % 24 }) { Text("−h") }
                    Text("${two(hour)}:${two(minute)}", fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = { hour = (hour + 1) % 24 }) { Text("+h") }
                    TextButton(onClick = { minute = (minute + 55) % 60 }) { Text("−5m") }
                    TextButton(onClick = { minute = (minute + 5) % 60 }) { Text("+5m") }
                }
                Text("At that time Kabir shows a notification; tap it to run the routine. Android may delay it by a few minutes to save battery.", color = Muted, fontSize = 11.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Home-screen shortcut (long-press the app icon)", Modifier.weight(1f)); Switch(shortcut, { shortcut = it }) }
        }
        Button(
            enabled = name.isNotBlank() && steps.isNotEmpty(),
            onClick = {
                val sched = if (scheduled) Schedule(days, hour, minute) else null
                val phrases = listOfNotNull(phrase.trim().ifEmpty { null })
                val saved = if (existing == null) engine.routines.create(name, steps, phrases, icon)?.let { r -> engine.routines.update(r.id) { it.copy(schedule = sched, shortcut = shortcut) } }
                else engine.routines.update(existing.id) { it.copy(name = name.trim().take(40), phrases = phrases, steps = steps, icon = icon, schedule = sched, shortcut = shortcut) }
                if (saved == null) error = "Couldn't save. Is the name already used?" else onClose()
            },
        ) { Text("Save routine") }
        OutlinedButton(onClick = onClose) { Text("Cancel") }
    }
}
