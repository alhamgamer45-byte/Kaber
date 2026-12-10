package com.kabir.app.presentation

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kabir.app.engine.KabirEngine
import com.kabir.app.engine.Kind
import com.kabir.app.engine.Message
import com.kabir.app.engine.OrbState
import com.kabir.app.engine.UiState
import com.kabir.app.settings.AppSettings
import com.kabir.core.Connection

private class Quick(val label: String, val icon: ImageVector, val run: () -> Unit)

@Composable
fun HomeScreen(
    ui: UiState,
    settings: AppSettings,
    engine: KabirEngine,
    floating: Boolean,
    onFloating: () -> Unit,
    onSettings: () -> Unit,
    onProfile: () -> Unit,
    onMic: () -> Unit,
    onAgent: () -> Unit = {},
    onMissions: () -> Unit = {},
) {
    var input by rememberSaveable { mutableStateOf("") }
    var tools by rememberSaveable { mutableStateOf(false) }
    val list = rememberLazyListState()
    LaunchedEffect(ui.messages.size) {
        if (ui.messages.isNotEmpty()) list.animateScrollToItem(ui.messages.lastIndex)
    }
    fun submit() {
        if (!ui.busy && input.isNotBlank()) {
            engine.send(input)
            input = ""
        }
    }
    fun run(command: String) {
        tools = false
        engine.send(command)
    }
    fun fill(prefix: String) {
        tools = false
        input = prefix
    }
    val quick = listOf(
        Quick("Apps", Icons.Default.Apps) { fill("Open ") },
        Quick("Call", Icons.Default.Call) { fill("Call ") },
        Quick("WhatsApp", Icons.AutoMirrored.Filled.Chat) { run("Open WhatsApp") },
        Quick("Controls", Icons.Default.Tune) { run("Open settings") },
        Quick("Research", Icons.Default.TravelExplore) { fill("Research ") },
        Quick("Alarm", Icons.Default.Alarm) { fill("Set an alarm for ") },
        Quick("Torch", Icons.Default.FlashlightOn) { run("Toggle flashlight") },
        Quick("Agent", Icons.Default.AutoAwesome) { onAgent() },
    )
    val offline = ui.connection != Connection.ONLINE

    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF0B1226), Navy, Color(0xFF080A10))))
            .safeDrawingPadding(),
    ) {
        val short = maxHeight < 520.dp
        Column(Modifier.fillMaxSize()) {
            Header(ui, floating, onFloating, onProfile, onSettings, onStatus = { engine.checkConnection(fresh = true) })

            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (ui.messages.isEmpty()) {
                    // Scrolls, so large font sizes and small screens never clip anything.
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        AiCore(ui.orb, ui.level, offline, Modifier.fillMaxWidth().height(if (short) 140.dp else 260.dp))
                        Text(statusLine(ui), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                        Text(
                            if (offline) ui.connection.help else "Ask me anything, in English, Hindi or Hinglish.",
                            color = Muted, fontSize = 14.sp, textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 6.dp, bottom = 20.dp),
                        )
                        QuickGrid(quick)
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        AiCore(ui.orb, ui.level, offline, Modifier.fillMaxWidth().height(if (short) 56.dp else 104.dp))
                        LazyColumn(
                            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp),
                            state = list,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(ui.messages, key = { it.id }) { MessageRow(it, engine, ui.busy) }
                        }
                    }
                }
            }

            AnimatedVisibility(tools && ui.messages.isNotEmpty()) {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { QuickGrid(quick) }
            }

            val mission by engine.missions.collectAsStateWithLifecycle()
            mission?.let { MissionCard(engine, it, onDetails = onMissions) }

            Composer(
                ui = ui,
                voiceOn = settings.voiceOutput,
                input = input,
                onInput = { input = it.take(2000) },
                onSubmit = { submit() },
                onTools = if (ui.messages.isEmpty()) null else ({ tools = !tools }),
                onVoiceToggle = {
                    if (settings.voiceOutput) engine.stopSpeaking()
                    engine.save(settings.copy(voiceOutput = !settings.voiceOutput))
                },
                onMain = {
                    when {
                        ui.busy -> engine.cancel()
                        ui.orb == OrbState.SPEAKING -> engine.stopSpeaking()
                        else -> onMic()
                    }
                },
            )
        }
    }
}

fun statusLine(ui: UiState): String = when (ui.orb) {
    OrbState.LISTENING -> ui.partial.ifEmpty { "Listening…" }
    OrbState.THINKING -> "Thinking…"
    OrbState.SPEAKING -> "Speaking…"
    OrbState.IDLE -> if (ui.connection == Connection.ONLINE) "How can I help?" else ui.connection.title
}

@Composable
private fun Header(
    ui: UiState,
    floating: Boolean,
    onFloating: () -> Unit,
    onProfile: () -> Unit,
    onSettings: () -> Unit,
    onStatus: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Logo(Modifier.size(36.dp))
        Column(Modifier.weight(1f).padding(start = 10.dp).clickable(onClickLabel = "Retry connection") { onStatus() }) {
            Text("KABIR", fontSize = 18.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp, color = Color.White)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).background(if (ui.connection == Connection.ONLINE) Good else Warn, CircleShape))
                Text(
                    "  ${ui.connection.title}${if (floating) " · Floating on" else ""}",
                    color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = onFloating) {
            Icon(
                Icons.Default.PictureInPictureAlt,
                if (floating) "Stop floating assistant" else "Enable floating assistant",
                tint = if (floating) Cyan else Muted,
            )
        }
        IconButton(onClick = onProfile) { Icon(Icons.Default.Person, "Personalization", tint = Muted) }
        IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Settings", tint = Muted) }
    }
}

/** Four equal columns: nothing can run off the screen. */
@Composable
private fun QuickGrid(items: List<Quick>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.chunked(4).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { item ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).clickable { item.run() }.glass(18)
                            .heightIn(min = 72.dp).padding(vertical = 12.dp, horizontal = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(item.icon, null, tint = Cyan, modifier = Modifier.size(22.dp))
                        Text(item.label, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageRow(message: Message, engine: KabirEngine, busy: Boolean) {
    when (message.kind) {
        Kind.USER -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Text(
                message.text, color = Color.White, fontSize = 15.sp,
                modifier = Modifier.widthIn(max = 300.dp)
                    .background(Brush.linearGradient(listOf(Color(0xFF1D4ED8), Color(0xFF0E7490))), RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
        Kind.STATUS, Kind.OK, Kind.FAIL -> Text(
            (if (message.kind == Kind.OK) "✓  " else if (message.kind == Kind.FAIL) "!  " else "→  ") + message.text,
            color = if (message.kind == Kind.OK) Good else if (message.kind == Kind.FAIL) Warn else Muted,
            fontSize = 12.sp,
        )
        Kind.NOTICE -> Column(Modifier.fillMaxWidth().glass(16).padding(14.dp)) {
            Text(message.text, color = Warn, fontSize = 14.sp)
            Row {
                TextButton(onClick = { engine.retry() }, enabled = !busy) { Text("Retry") }
                TextButton(onClick = { engine.checkConnection(fresh = true) }) { Text("Check connection") }
            }
        }
        Kind.KABIR -> Answer(message, engine, busy)
    }
}

@Composable
private fun Answer(message: Message, engine: KabirEngine, busy: Boolean) {
    val clipboard = LocalClipboardManager.current
    val uri = LocalUriHandler.current
    Column(Modifier.fillMaxWidth().animateContentSize()) {
        MarkdownText(message.text)
        message.sources.forEach { source ->
            Column(
                Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(14.dp))
                    .clickable { runCatching { uri.openUri(source.url) } }.glass(14).padding(12.dp),
            ) {
                Text("[${source.id}] ${source.title}", fontSize = 13.sp, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val host = source.url.substringAfter("://").substringBefore('/')
                Text(host + (source.date?.let { " · $it" } ?: ""), fontSize = 11.sp, color = Cyan)
            }
        }
        Row {
            SmallAction(Icons.Default.ContentCopy, "Copy") { clipboard.setText(AnnotatedString(message.text)) }
            SmallAction(Icons.Default.Refresh, "Retry last request") { if (!busy) engine.retry() }
            SmallAction(Icons.AutoMirrored.Filled.VolumeUp, "Read aloud") { engine.speak(message.text) }
            SmallAction(Icons.Default.StopCircle, "Stop speech") { engine.stopSpeaking() }
        }
    }
}

@Composable
private fun SmallAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(icon, label, tint = Muted, modifier = Modifier.size(18.dp)) }
}

@Composable
private fun Composer(
    ui: UiState,
    voiceOn: Boolean,
    input: String,
    onInput: (String) -> Unit,
    onSubmit: () -> Unit,
    onTools: (() -> Unit)?,
    onVoiceToggle: () -> Unit,
    onMain: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(10.dp).glass(28).padding(8.dp)) {
        if (ui.orb != OrbState.IDLE) {
            Text(statusLine(ui), color = Cyan, fontSize = 12.sp, modifier = Modifier.padding(start = 12.dp, bottom = 4.dp))
        }
        TextField(
            value = input,
            onValueChange = onInput,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Message Kabir…", color = Muted) },
            maxLines = 4,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { onSubmit() }),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onTools != null) IconButton(onClick = onTools) { Icon(Icons.Default.Apps, "Quick actions", tint = Muted) }
            IconButton(onClick = onVoiceToggle) {
                Icon(
                    if (voiceOn) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                    "Voice replies ${if (voiceOn) "on" else "off"}",
                    tint = if (voiceOn) Cyan else Muted,
                )
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onSubmit, enabled = input.isNotBlank() && !ui.busy) {
                Icon(Icons.AutoMirrored.Filled.Send, "Send")
            }
            MicButton(ui, onMain)
        }
    }
}

@Composable
fun MicButton(ui: UiState, onClick: () -> Unit) {
    val stop = ui.busy || ui.orb == OrbState.LISTENING || ui.orb == OrbState.SPEAKING
    FloatingActionButton(
        onClick = onClick,
        containerColor = if (ui.orb == OrbState.LISTENING) Blue else Cyan,
        contentColor = Navy,
        shape = CircleShape,
        modifier = Modifier.size(60.dp),
    ) {
        Icon(if (stop) Icons.Default.Stop else Icons.Default.Mic, if (stop) "Stop" else "Speak", Modifier.size(28.dp))
    }
}
