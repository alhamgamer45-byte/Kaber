package com.kabir.app.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kabir.app.engine.KabirEngine
import com.kabir.core.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun stamp(ms: Long): String = if (ms <= 0) "-" else SimpleDateFormat("d MMM, h:mm:ss a", Locale.getDefault()).format(Date(ms))

private fun MissionState.label() = name.lowercase().replace('_', ' ')
private fun stepMark(s: StepState) = when (s) { StepState.DONE -> "✓"; StepState.FAILED -> "✗"; StepState.RUNNING -> "…"; StepState.SKIPPED -> "–"; StepState.PENDING -> "○" }

@Composable
private fun StepRow(s: MissionStep, detailed: Boolean) {
    Column {
        Text(
            "${stepMark(s.state)}  ${s.title}${if (s.needsConfirmation) "  · needs approval" else ""}", fontSize = 13.sp,
            color = when (s.state) { StepState.DONE -> Good; StepState.FAILED -> Warn; else -> Muted },
        )
        if (s.error.isNotEmpty()) Text(s.error, color = Warn, fontSize = 11.sp, modifier = Modifier.padding(start = 20.dp))
        if (detailed && s.state == StepState.DONE) {
            Text(s.result, color = Muted, fontSize = 11.sp, modifier = Modifier.padding(start = 20.dp))
            if (s.verified == true) Text("Read back from the phone: matched", color = Good, fontSize = 11.sp, modifier = Modifier.padding(start = 20.dp))
        }
        if (detailed && s.startedAt != null) Text("Started ${stamp(s.startedAt!!)}${s.finishedAt?.let { " · finished ${stamp(it)}" } ?: ""}", color = Muted, fontSize = 10.sp, modifier = Modifier.padding(start = 20.dp))
    }
}

/** Compact live card shown on the home screen while a mission is active. */
@Composable
fun MissionCard(engine: KabirEngine, mission: Mission, onDetails: () -> Unit = {}) {
    val active = !mission.state.terminal
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).glass(16).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("${mission.name} · ${mission.state.label()}", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        LinearProgressIndicator(progress = { mission.progress }, Modifier.fillMaxWidth())
        mission.steps.forEach { StepRow(it, detailed = false) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (active) {
                if (mission.state == MissionState.PAUSED) TextButton(onClick = engine::resumeMission) { Text("Resume") }
                else TextButton(onClick = engine::pauseMission) { Text("Pause") }
                TextButton(onClick = engine::cancelMission) { Text("Cancel") }
            } else {
                if (mission.state == MissionState.FAILED || mission.state == MissionState.CANCELLED) TextButton(onClick = { engine.retryMission(mission.id) }) { Text("Retry failed steps") }
                TextButton(onClick = engine::dismissMission) { Text("Dismiss") }
            }
            TextButton(onClick = onDetails) { Text("Details") }
        }
    }
}

@Composable
fun MissionsScreen(engine: KabirEngine, onBack: () -> Unit) {
    val current by engine.missions.collectAsStateWithLifecycle()
    val history by engine.missionHistory.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<String?>(null) }
    PageFrame("Agent missions", onBack) {
        Text(
            "A mission is a checklist Kabir runs step by step. Steps are marked done only when the phone reports success. " +
                "Calls, messages and reminders always ask you first, and messages are only prefilled, never sent.",
            color = Muted, fontSize = 12.sp,
        )
        if (history.isEmpty() && current == null) Section("NO MISSIONS YET") {
            Text("Try saying: \"prepare my study plan for tomorrow\" or \"get ready to study\". You can also run a routine from the Routines page.", color = Muted)
        }
        history.forEach { m ->
            val live = current?.takeIf { it.id == m.id } ?: m
            Section(live.name.uppercase()) {
                Text("${live.state.label()} · ${live.done} of ${live.steps.size} steps", fontWeight = FontWeight.SemiBold)
                if (live.request.isNotBlank()) Text("Request: ${live.request}", color = Muted, fontSize = 12.sp)
                LinearProgressIndicator(progress = { live.progress }, Modifier.fillMaxWidth())
                live.currentStep?.let { if (!live.state.terminal) Text("Now: ${it.title}", fontSize = 13.sp) }
                live.steps.forEach { StepRow(it, detailed = open == live.id) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!live.state.terminal) {
                        if (live.state == MissionState.PAUSED) TextButton(onClick = engine::resumeMission) { Text("Resume") }
                        else TextButton(onClick = engine::pauseMission) { Text("Pause") }
                        TextButton(onClick = engine::cancelMission) { Text("Cancel") }
                    } else if (live.state != MissionState.COMPLETED) {
                        TextButton(onClick = { engine.retryMission(live.id) }) { Text("Retry failed steps") }
                    }
                    TextButton(onClick = { open = if (open == live.id) null else live.id }) { Text(if (open == live.id) "Hide details" else "View details") }
                }
                if (open == live.id) {
                    Text("History", color = Cyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    live.events.forEach { Text("${stamp(it.at)}  ${it.text}", color = Muted, fontSize = 11.sp) }
                }
            }
        }
        if (history.isNotEmpty()) Text("Kabir keeps your last 30 missions on this phone, encrypted. A mission that was running when Kabir closed is shown as cancelled, not completed.", color = Muted, fontSize = 11.sp)
    }
}
