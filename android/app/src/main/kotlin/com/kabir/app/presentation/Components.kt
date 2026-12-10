package com.kabir.app.presentation

import androidx.compose.ui.draw.clip
import android.content.Intent
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kabir.app.engine.KabirEngine
import com.kabir.app.engine.Prompt
import com.kabir.core.Block
import com.kabir.core.Markdown

@Composable
fun Logo(modifier: Modifier = Modifier) {
    androidx.compose.foundation.Image(
        painter = androidx.compose.ui.res.painterResource(com.kabir.app.R.drawable.kabir_logo),
        contentDescription = "KABIR logo",
        modifier = modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(22)),
    )
}

fun Modifier.glass(radius: Int = 20): Modifier =
    background(Glass, RoundedCornerShape(radius.dp)).border(1.dp, Hairline, RoundedCornerShape(radius.dp))

@Composable
private fun annotated(text: String) = buildAnnotatedString {
    Markdown.spans(text).forEach { span ->
        val url = span.url
        when {
            url != null -> withLink(
                LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = Cyan, textDecoration = TextDecoration.Underline))),
            ) { append(span.text) }
            span.bold -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(span.text) }
            span.code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = Glass)) { append(span.text) }
            else -> append(span.text)
        }
    }
}

@Composable
fun MarkdownText(source: String, modifier: Modifier = Modifier) {
    val blocks = remember(source) { Markdown.blocks(source) }
    SelectionContainer(modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            blocks.forEach { block ->
                when (block) {
                    is Block.Heading -> Text(
                        annotated(block.text), fontWeight = FontWeight.SemiBold,
                        fontSize = if (block.level <= 2) 18.sp else 16.sp, color = Color.White,
                    )
                    is Block.Paragraph -> Text(annotated(block.text), color = Color.White, fontSize = 15.sp, lineHeight = 22.sp)
                    is Block.Bullet -> Row {
                        Text("${block.marker}  ", color = Cyan, fontSize = 15.sp)
                        Text(annotated(block.text), color = Color.White, fontSize = 15.sp, lineHeight = 22.sp)
                    }
                    is Block.Code -> Column(Modifier.fillMaxWidth().background(Color(0xFF05070D), RoundedCornerShape(10.dp)).padding(10.dp)) {
                        if (block.language.isNotEmpty()) Text(block.language, color = Muted, fontSize = 11.sp)
                        Text(
                            block.code, color = Color(0xFFD6E4FF), fontFamily = FontFamily.Monospace, fontSize = 13.sp,
                            softWrap = false, modifier = Modifier.horizontalScroll(rememberScrollState()),
                        )
                    }
                }
            }
        }
    }
}

/** Confirmations, choices and the contact picker. Used by both screens. */
@Composable
fun PromptHost(prompt: Prompt?, engine: KabirEngine) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        engine.contactPicked(it.data?.data)
    }
    when (prompt) {
        null -> Unit
        is Prompt.Pick -> LaunchedEffect(prompt) {
            if (!prompt.launched) {
                prompt.launched = true
                val intent = Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)
                runCatching { picker.launch(intent) }.onFailure { engine.contactPicked(null) }
            }
        }
        is Prompt.Confirm -> AlertDialog(
            onDismissRequest = { prompt.answer.complete(false) },
            title = { Text(prompt.title) },
            text = { Text(prompt.detail) },
            confirmButton = { Button(onClick = { prompt.answer.complete(true) }) { Text("Yes, continue") } },
            dismissButton = { TextButton(onClick = { prompt.answer.complete(false) }) { Text("Cancel") } },
        )
        is Prompt.Choose -> AlertDialog(
            onDismissRequest = { prompt.answer.complete(null) },
            title = { Text(prompt.title) },
            text = {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(prompt.options.size) { i ->
                        Row(
                            Modifier.fillMaxWidth().clickable { prompt.answer.complete(i) }.padding(vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) { Text(prompt.options[i]) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { prompt.answer.complete(null) }) { Text("Cancel") } },
        )
    }
}
