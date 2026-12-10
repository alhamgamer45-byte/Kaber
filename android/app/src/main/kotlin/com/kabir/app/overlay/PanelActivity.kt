package com.kabir.app.overlay

import android.Manifest
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.kabir.app.engine
import com.kabir.app.engine.Kind
import com.kabir.app.engine.Prompt
import com.kabir.app.permissions.Permissions
import com.kabir.app.presentation.*
import com.kabir.core.Connection

/**
 * The expanded floating assistant: a see-through activity over the current app. Being a visible
 * activity is what lawfully allows the microphone and the keyboard.
 */
class PanelActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { KabirTheme { Panel(onClose = { finish() }, onOpenApp = { openApp(null) }, openPermissions = { openApp(Page.PERMISSIONS) }) } }
    }

    private fun openApp(page: Page?) {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (page != null) intent.putExtra(MainActivity.EXTRA_PAGE, page.name)
        startActivity(intent)
        finish()
    }

    override fun onStart() {
        super.onStart()
        engine.surfaceShown()
        engine.panelOpen.value = true
        engine.checkConnection(fresh = false)
    }

    override fun onStop() {
        engine.panelOpen.value = false
        engine.surfaceHidden()
        // Leaving the panel closes it, except while Android's contact picker is on top.
        if (!isChangingConfigurations && engine.ui.value.prompt !is Prompt.Pick) {
            engine.dismissPrompt()
            finish()
        }
        super.onStop()
    }
}

@Composable
private fun Panel(onClose: () -> Unit, onOpenApp: () -> Unit, openPermissions: () -> Unit) {
    val context = LocalContext.current
    val engine = context.engine
    val ui by engine.ui.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) engine.toggleListening() else engine.note("Microphone permission was denied. You can type instead.")
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { engine.accessRequests.collect { openPermissions() } }
    }
    fun submit() {
        if (!ui.busy && input.isNotBlank()) {
            engine.send(input)
            input = ""
        }
    }
    val command = ui.messages.lastOrNull { it.kind == Kind.USER }
    // Only what belongs to the latest command.
    val after = ui.messages.dropWhile { it.id != command?.id }.drop(1)
    val reply = after.lastOrNull { it.kind == Kind.KABIR || it.kind == Kind.NOTICE } ?: after.lastOrNull()

    Box(
        Modifier.fillMaxSize()
            .clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = "Close") { onClose() }
            .safeDrawingPadding(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier.padding(10.dp).widthIn(max = 520.dp).fillMaxWidth()
                .background(Graphite.copy(alpha = 0.97f), RoundedCornerShape(26.dp))
                .glass(26)
                .clickable(remember { MutableInteractionSource() }, indication = null) {}
                .padding(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Logo(Modifier.size(28.dp))
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text("KABIR", fontWeight = FontWeight.Bold, letterSpacing = 3.sp, fontSize = 14.sp)
                    Text(
                        if (ui.connection == Connection.ONLINE) statusLine(ui) else ui.connection.title,
                        color = Muted, fontSize = 11.sp, maxLines = 1,
                    )
                }
                IconButton(onClick = onOpenApp) { Icon(Icons.Default.OpenInFull, "Open full app", tint = Muted) }
                IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Minimize", tint = Muted) }
            }
            AiCore(ui.orb, ui.level, ui.connection != Connection.ONLINE, Modifier.fillMaxWidth().height(84.dp))
            Column(Modifier.fillMaxWidth().heightIn(max = 190.dp).verticalScroll(rememberScrollState())) {
                if (ui.partial.isNotEmpty()) Text(ui.partial, color = Cyan, fontSize = 14.sp)
                else command?.let { Text("“${it.text}”", color = Muted, fontSize = 13.sp) }
                reply?.let { MarkdownText(it.text, Modifier.padding(top = 6.dp)) }
            }
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it.take(2000) },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Type…", color = Muted) },
                    singleLine = true,
                    shape = RoundedCornerShape(24.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submit() }),
                )
                IconButton(onClick = { submit() }, enabled = input.isNotBlank() && !ui.busy) {
                    Icon(Icons.AutoMirrored.Filled.Send, "Send")
                }
                MicButton(ui) {
                    when {
                        ui.busy -> engine.cancel()
                        ui.orb == com.kabir.app.engine.OrbState.SPEAKING -> engine.stopSpeaking()
                        Permissions.granted(context, Manifest.permission.RECORD_AUDIO) -> engine.toggleListening()
                        else -> mic.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
            }
        }
    }
    PromptHost(ui.prompt, engine)
}
