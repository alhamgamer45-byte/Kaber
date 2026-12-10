package com.kabir.app.presentation

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.kabir.app.engine.OrbState
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Compact core with waveform ribbons, orbits and particles, driven by real assistant state. */
@Composable
fun AiCore(state: OrbState, level: Float, offline: Boolean, modifier: Modifier = Modifier) {
    val muted = offline && state == OrbState.IDLE
    val calm = state == OrbState.IDLE
    // Idle redraws at a low frame rate to save battery.
    val time by produceState(0f, state, muted) {
        while (true) {
            val step = if (muted) 100L else if (calm) 50L else 16L
            delay(step)
            value += step / 1000f * if (state == OrbState.THINKING) 3f else 1f
        }
    }
    val energy = when (state) {
        OrbState.IDLE -> 0.12f
        OrbState.LISTENING -> 0.2f + level * 0.8f
        OrbState.THINKING -> 0.4f
        OrbState.SPEAKING -> 0.25f + level * 0.6f
    }
    val main = if (muted) Color(0xFF64748B) else Cyan
    val second = if (muted) Color(0xFF475569) else Blue

    Canvas(modifier.semantics { contentDescription = "Kabir is ${if (muted) "offline" else state.name.lowercase()}" }) {
        val unit = size.height
        val core = unit * 0.14f * (1f + 0.05f * sin(time * 1.8f))
        drawCircle(
            Brush.radialGradient(listOf(main.copy(alpha = 0.28f), Color.Transparent), center, unit * 0.5f),
            unit * 0.5f,
        )

        // Waveform ribbons that fade toward the screen edges.
        for (layer in 0..2) {
            val path = Path()
            for (i in 0..96) {
                val p = i / 96f
                val envelope = sin(p * PI.toFloat())
                val y = center.y + sin(p * (9f + layer * 4f) + time * (2.2f + layer)) *
                    envelope * envelope * unit * (0.06f + 0.18f * energy) * (1f - layer * 0.22f)
                if (i == 0) path.moveTo(0f, y) else path.lineTo(p * size.width, y)
            }
            drawPath(
                path,
                Brush.horizontalGradient(listOf(Color.Transparent, if (layer == 1) second else main, Color.Transparent)),
                alpha = 0.65f - layer * 0.17f,
                style = Stroke(width = 3f - layer * 0.6f),
            )
        }

        // Two tilted orbits with a light trail each, for depth.
        for (i in 0..1) {
            val rx = unit * (0.31f + i * 0.09f)
            val ry = rx * 0.42f
            val topLeft = center - Offset(rx, ry)
            val oval = Size(rx * 2, ry * 2)
            rotate(if (i == 0) -24f else 32f) {
                drawOval(main.copy(alpha = 0.18f), topLeft, oval, style = Stroke(1.5f))
                val sweep = (time * (50f + i * 25f)) % 360f
                drawArc(main, sweep, 46f, false, topLeft, oval, alpha = 0.9f, style = Stroke(3.5f))
            }
        }

        // Particles on slow, fixed paths.
        for (i in 0 until 26) {
            val seed = i * 2.399f
            val angle = seed + time * (0.12f + (i % 5) * 0.03f)
            val radius = unit * (0.22f + (i % 9) * 0.03f + energy * 0.04f)
            drawCircle(
                if (i % 3 == 0) second else main,
                1.5f + (i % 3),
                center + Offset(cos(angle) * radius * 1.25f, sin(angle) * radius * 0.9f),
                alpha = 0.25f + 0.5f * ((sin(time + seed) + 1f) / 2f),
            )
        }

        drawCircle(
            Brush.radialGradient(
                listOf(Color.White, main, second, Navy),
                center = center - Offset(core * 0.3f, core * 0.35f),
                radius = core * 1.7f,
            ),
            core,
        )
        drawCircle(main.copy(alpha = 0.55f), core * 1.22f, style = Stroke(2f))
        if (state == OrbState.THINKING) {
            val r = core * 1.45f
            drawArc(Color.White, time * 140f, 70f, false, center - Offset(r, r), Size(r * 2, r * 2), style = Stroke(4f))
        }
    }
}
