package com.kabir.app.presentation

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kabir.app.engine.KabirEngine
import com.kabir.app.engine.UiState
import com.kabir.app.permissions.PermissionItem
import com.kabir.app.permissions.Permissions
import com.kabir.app.settings.AppSettings
import com.kabir.core.Access
import com.kabir.core.Connection
import kotlinx.coroutines.launch

@Composable
internal fun PageFrame(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(Navy).safeDrawingPadding().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
internal fun Toggle(label: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label)
            Text(detail, color = Muted, fontSize = 12.sp)
        }
        Switch(checked, onChange)
    }
}

@Composable
internal fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().glass(18).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, color = Cyan, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        content()
    }
}

@Composable
fun SettingsScreen(
    ui: UiState,
    settings: AppSettings,
    engine: KabirEngine,
    floating: Boolean,
    onFloating: () -> Unit,
    onBack: () -> Unit,
    onNavigate: (Page) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var url by remember(settings.serverUrl) { mutableStateOf(settings.serverUrl) }
    var token by remember { mutableStateOf(engine.token) }
    var code by remember(settings.countryCode) { mutableStateOf(settings.countryCode) }
    var report by remember { mutableStateOf<List<Pair<String, Boolean?>>>(emptyList()) }
    var running by remember { mutableStateOf(false) }
    var rate by remember(settings.speechRate) { mutableFloatStateOf(settings.speechRate) }
    val voices = remember { engine.voices() }
    var voiceMenu by remember { mutableStateOf(false) }

    PageFrame("Settings", onBack) {
        Section("AI CONNECTION") {
            Text(ui.connection.title, color = if (ui.connection == Connection.ONLINE) Good else Warn)
            Text(ui.connectionDetail.ifEmpty { ui.connection.help }, color = Muted, fontSize = 12.sp)
            OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("Backend URL") }, singleLine = true)
            Text(
                "Same phone (Termux): http://127.0.0.1:8787 · Emulator: http://10.0.2.2:8787 · " +
                    "Another computer or host: an https:// address.",
                color = Muted, fontSize = 11.sp,
            )
            OutlinedTextField(
                token, { token = it }, Modifier.fillMaxWidth(), label = { Text("App token") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
            )
            Button(onClick = { engine.save(settings.copy(serverUrl = url), token) }) { Text("Save connection") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { engine.checkConnection(fresh = true) }) { Text("Retry") }
                OutlinedButton(
                    onClick = {
                        running = true
                        scope.launch {
                            report = engine.diagnose()
                            running = false
                        }
                    },
                    enabled = !running,
                ) { Text(if (running) "Checking…" else "Diagnose") }
            }
            report.forEach { (label, ok) ->
                Text(
                    (if (ok == null) "·  " else if (ok) "✓  " else "✗  ") + label,
                    color = if (ok == null) Muted else if (ok) Good else Warn, fontSize = 13.sp,
                )
            }
        }

        Section("VOICE") {
            Text("Language")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("en-IN" to "English / Hinglish", "hi-IN" to "हिन्दी").forEach { (tag, label) ->
                    FilterChip(settings.language == tag, { engine.save(settings.copy(language = tag)) }, { Text(label) })
                }
            }
            Toggle("Spoken replies", "Read answers aloud.", settings.voiceOutput) { engine.save(settings.copy(voiceOutput = it)) }
            Box {
                OutlinedButton(onClick = { voiceMenu = true }, Modifier.fillMaxWidth()) {
                    Text("Voice: ${settings.voiceName.ifEmpty { "System default" }}")
                }
                DropdownMenu(expanded = voiceMenu, onDismissRequest = { voiceMenu = false }) {
                    (listOf("") + voices).forEach { name ->
                        DropdownMenuItem(
                            text = { Text(name.ifEmpty { "System default" }) },
                            onClick = {
                                voiceMenu = false
                                engine.save(settings.copy(voiceName = name))
                            },
                        )
                    }
                }
            }
            Text("Speech speed: ${(rate * 100).toInt()}%")
            Slider(
                value = rate, onValueChange = { rate = it }, valueRange = 0.5f..1.8f,
                onValueChangeFinished = { engine.save(settings.copy(speechRate = rate)) },
            )
            OutlinedButton(onClick = { engine.speak("Hello, I am Kabir.") }) { Text("Test voice") }
        }

        Section("FLOATING ASSISTANT") {
            Toggle("Floating Kabir", "A draggable button over other apps, with a Stop action in notifications.", floating) { onFloating() }
            Text(
                "Display over other apps: ${if (Settings.canDrawOverlays(context)) "allowed" else "not allowed"}",
                color = Muted, fontSize = 12.sp,
            )
            Text(
                "Force-stopping Kabir or strict battery saving removes the button. After a reboot it returns when you open Kabir.",
                color = Muted, fontSize = 12.sp,
            )
        }

        Section("CALLING") {
            Toggle(
                "Direct calling",
                "After you confirm, place the call instead of opening the dialer. Never used for emergency numbers.",
                settings.directCall,
            ) {
                engine.save(settings.copy(directCall = it))
                if (it) onNavigate(Page.PERMISSIONS)
            }
            OutlinedTextField(code, { code = it.filter(Char::isDigit).take(4) }, Modifier.fillMaxWidth(), label = { Text("Default country code") }, singleLine = true)
            OutlinedButton(onClick = { engine.save(settings.copy(countryCode = code)) }) { Text("Save code") }
        }

        Section("MEMORY AND PRIVACY") {
            Toggle("Memory", "Save things you ask Kabir to remember, encrypted on this phone.", settings.memoryEnabled) {
                engine.save(settings.copy(memoryEnabled = it))
            }
            Toggle("Send memories to the AI", "Includes them with requests so replies are personal.", settings.shareMemory) {
                engine.save(settings.copy(shareMemory = it))
            }
            Toggle("Keep chat history", "Encrypted on this phone. Turning this off deletes the saved copy.", settings.saveHistory) {
                engine.save(settings.copy(saveHistory = it))
            }
            Text(
                "What you say or type goes to your server and AI provider. Your contact list never does.",
                color = Muted, fontSize = 12.sp,
            )
            OutlinedButton(onClick = { onNavigate(Page.MEMORY) }, Modifier.fillMaxWidth()) { Text("Memories and contact aliases") }
            OutlinedButton(onClick = { engine.clearConversation() }, Modifier.fillMaxWidth()) { Text("Clear chat history") }
        }
        OutlinedButton(onClick = { onNavigate(Page.PERMISSIONS) }, Modifier.fillMaxWidth()) { Text("Permissions") }
    }
}

private fun open(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent) }
}

@Composable
fun PermissionsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    var asked by remember { mutableStateOf(setOf<String>()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }

    fun request(item: PermissionItem) {
        val runtime = item.runtime
        when {
            item.access == Access.WRITE_SETTINGS -> open(context, Permissions.writeSettingsIntent(context))
            // After a refusal Android may not prompt again, so the second tap opens app settings.
            runtime == null || runtime in asked -> open(context, Permissions.appDetailsIntent(context))
            runtime == android.Manifest.permission.POST_NOTIFICATIONS && android.os.Build.VERSION.SDK_INT < 33 ->
                open(context, Permissions.appDetailsIntent(context))
            else -> {
                asked = asked + runtime
                launcher.launch(runtime)
            }
        }
    }

    PageFrame("Permissions", onBack) {
        Text("Kabir asks only for what a feature needs. Everything here is optional.", color = Muted)
        Permissions.items.forEach { item ->
            val granted = remember(refresh) { Permissions.granted(context, item) }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text(item.title, fontWeight = FontWeight.SemiBold)
                    Text(item.why, color = Muted, fontSize = 13.sp)
                    if (granted) Text("Allowed", color = Good, modifier = Modifier.padding(top = 8.dp))
                    else TextButton(onClick = { request(item) }) { Text("Allow") }
                }
            }
        }
    }
}
