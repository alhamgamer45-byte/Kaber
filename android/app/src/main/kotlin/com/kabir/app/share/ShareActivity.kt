package com.kabir.app.share

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.IntentCompat
import com.kabir.app.engine
import com.kabir.app.presentation.KabirTheme
import com.kabir.app.presentation.Muted
import com.kabir.app.presentation.Warn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Screen Intelligence: opens from the system Share menu. Kabir sees only the one file the user shares,
 * sends it to their own server when they tap Analyze, and keeps nothing.
 */
class ShareActivity : ComponentActivity() {
    private val limit = 5_000_000

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        val mime = uri?.let { contentResolver.getType(it) } ?: intent.type.orEmpty()
        setContent { KabirTheme { Content(uri, mime) } }
    }

    @Composable
    private fun Content(uri: Uri?, mime: String) {
        val engine = applicationContext.engine
        val scope = rememberCoroutineScope()
        val supported = uri != null && (mime.startsWith("image/") || mime == "application/pdf")
        var mode by remember { mutableStateOf("explain") }
        var question by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var result by remember { mutableStateOf("") }
        var error by remember { mutableStateOf("") }
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Analyze with Kabir", fontSize = 20.sp)
            Text("Only this file is sent to your Kabir server, and only when you tap Analyze.", color = Muted, fontSize = 12.sp)
            if (!supported) Text("Kabir can analyze PNG, JPEG, WebP or GIF images and PDF files.", color = Warn)
            else {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("explain" to "Explain", "summarize" to "Summarize", "extract" to "Extract info").forEach { (m, label) ->
                        FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(label) })
                    }
                }
                OutlinedTextField(question, { question = it.take(500) }, Modifier.fillMaxWidth(), label = { Text("Ask something about it (optional)") })
                Button(
                    enabled = !busy,
                    onClick = {
                        busy = true; error = ""; result = ""
                        scope.launch {
                            try {
                                val bytes = withContext(Dispatchers.IO) { contentResolver.openInputStream(uri!!)?.use { it.readNBytes(limit + 1) } }
                                when {
                                    bytes == null || bytes.isEmpty() -> error = "I couldn't read that file."
                                    bytes.size > limit -> error = "That file is larger than 5 MB."
                                    else -> result = engine.analyze(mime, bytes, mode, question)
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (e: Exception) { error = e.message ?: "The analysis failed." }
                            busy = false
                        }
                    },
                ) { Text(if (busy) "Analyzing…" else "Analyze") }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (error.isNotEmpty()) Text(error, color = Warn)
            if (result.isNotEmpty()) {
                SelectionContainer { Text(result, fontSize = 14.sp) }
                OutlinedButton(onClick = { engine.speak(result.take(900)) }) { Text("Read aloud") }
            }
            TextButton(onClick = { finish() }) { Text("Close") }
        }
    }
}
