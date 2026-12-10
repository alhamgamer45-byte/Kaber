package com.kabir.app.presentation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.kabir.app.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Process-wide: the opening animation plays once per app launch, never on navigation or rotation. */
object SplashState {
    @Volatile var played = false
}

private val Midnight = Color(0xFF030712)
private val SCyan = Color(0xFF15DDF5)
private val SBlue = Color(0xFF176BFF)
private val SDeep = Color(0xFF102C68)
private val SWhite = Color(0xFFF4FAFF)

private const val RUN_MS = 3900
private const val RUN_S = 3.9f
private const val TWO_PI = (2 * PI).toFloat()

private fun ss(a: Float, b: Float, t: Float): Float {
    val x = ((t - a) / (b - a)).coerceIn(0f, 1f)
    return x * x * (3 - 2 * x)
}

private fun outCubic(x: Float): Float = 1 - (1 - x) * (1 - x) * (1 - x)

/** Time warp so rotation speed eases to ~20% over the last 0.7 s ("the orbit slows down"). */
private fun slowed(t: Float): Float {
    if (t <= 3.2f) return t
    val u = ((t - 3.2f) / 0.7f).coerceAtLeast(0f)
    val integral = if (u <= 1f) u * u * u - u * u * u * u / 2f else 0.5f + (u - 1f)
    return t - 0.8f * 0.7f * integral
}

private class Dust(val angle: Float, val r0: Float, val r1: Float, val size: Float, val dir: Float, val delay: Float)

private fun makeDust(): List<Dust> {
    var s = 20241209L
    fun next(): Float {
        s = (s * 1103515245L + 12345L) and 0x7fffffffL
        return (s % 10000L) / 10000f
    }
    return List(40) {
        Dust(next() * TWO_PI, 0.55f + next() * 0.4f, 0.2f + next() * 0.38f, 0.8f + next() * 1.6f, if (next() > 0.5f) 1f else -1f, next() * 0.35f)
    }
}

@Composable
fun KabirSplash(onFinished: () -> Unit) {
    val mascot = ImageBitmap.imageResource(R.drawable.splash_mascot)
    val word = ImageBitmap.imageResource(R.drawable.splash_word)
    val dust = remember { makeDust() }
    val clock = remember { Animatable(0f) }
    val exit = remember { Animatable(0f) }
    var skipped by remember { mutableStateOf(false) }

    LaunchedEffect(skipped) {
        // Tapping fast-forwards to the finished logo, then plays the normal exit.
        clock.animateTo(RUN_S, if (skipped) tween(220) else tween(RUN_MS, easing = LinearEasing))
        exit.animateTo(1f, tween(450, easing = FastOutSlowInEasing))
        onFinished()
    }
    BackHandler { skipped = true }

    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                val e = exit.value
                alpha = 1f - e
                scaleX = 1f + 0.06f * e
                scaleY = 1f + 0.06f * e
            }
            .background(Midnight)
            .pointerInput(Unit) { detectTapGestures { skipped = true } }
            .semantics { contentDescription = "KABIR" },
    ) {
        Canvas(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            drawSplash(clock.value, mascot, word, dust)
        }
    }
}

private fun DrawScope.drawSplash(t: Float, mascot: ImageBitmap, word: ImageBitmap, dust: List<Dust>) {
    val w = size.width
    val h = size.height
    // The logo is laid out as a square so the mascot and wordmark are never cropped.
    val len = min(w * 0.94f, h * 0.74f)
    val k = len / 1254f
    val left = (w - len) / 2f
    val top = (h - len) / 2f
    fun px(x: Float) = left + x * k
    fun py(y: Float) = top + y * k
    val core = Offset(px(630f), py(410f))
    val tw = slowed(t)

    // Ambient light, grows with the core.
    val ambient = ss(0.45f, 1.3f, t) * (1f - 0.35f * ss(1.6f, 2.4f, t))
    if (ambient > 0f) {
        drawCircle(
            Brush.radialGradient(listOf(SDeep.copy(alpha = 0.75f * ambient), SBlue.copy(alpha = 0.10f * ambient), Color.Transparent), core, len * 0.85f),
            len * 0.85f, core,
        )
    }

    // Scene 1: converging particles, later a slow drift that fades out.
    val dustFade = ss(0.12f, 0.6f, t) * (1f - ss(2.6f, 3.8f, t))
    if (dustFade > 0f) {
        for (d in dust) {
            val p = outCubic(ss(d.delay, 1.3f, t))
            val r = (d.r0 + (d.r1 - d.r0) * p) * len * 0.62f
            val a = d.angle + d.dir * 0.12f * tw + (1f - p) * 0.6f
            val c = Offset(core.x + cos(a) * r, core.y + sin(a) * r * 0.82f)
            val twinkle = 0.65f + 0.35f * sin(tw * 3f + d.angle * 5f)
            drawCircle(SCyan.copy(alpha = 0.55f * dustFade * twinkle), d.size * k * 2.2f, c)
        }
    }

    // Scene 1 -> 2: the seed point of light, then the core.
    val seed = ss(0f, 0.45f, t)
    val grow = outCubic(ss(0.5f, 1.2f, t))
    val bump = (1f - abs(t - 3.5f) / 0.35f).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
    val coreA = seed * (1f - 0.55f * ss(1.4f, 2.0f, t))
    val coreR = len * (0.010f + 0.052f * grow) * (1f + 0.35f * bump)
    if (coreA > 0f) {
        val glowR = coreR * 3.4f
        drawCircle(
            Brush.radialGradient(
                0f to SWhite.copy(alpha = coreA),
                0.18f to SCyan.copy(alpha = 0.95f * coreA),
                0.5f to SBlue.copy(alpha = 0.45f * coreA),
                1f to Color.Transparent,
                center = core, radius = glowR,
            ),
            glowR, core,
        )
    }

    // Scenes 1-2: orbital rings with different speeds and directions, each with a fading energy trail.
    val ringFade = (1f - 0.7f * ss(1.2f, 2.0f, t)) * (1f - ss(2.0f, 2.8f, t))
    val radii = floatArrayOf(0.12f, 0.18f, 0.25f)
    val speeds = floatArrayOf(75f, -50f, 34f)
    for (i in 0..2) {
        val p = ss(0.10f + 0.12f * i, 0.85f + 0.12f * i, t)
        val a = p * ringFade
        if (a <= 0.01f) continue
        val r = len * radii[i] * (0.45f + 0.55f * outCubic(p))
        val deg = speeds[i] * tw + i * 70f
        drawCircle(SCyan.copy(alpha = 0.14f * a), r, core, style = Stroke(1f * k * 2f))
        rotate(deg, core) {
            val trail = Brush.sweepGradient(
                0f to Color.Transparent, 0.62f to Color.Transparent, 0.9f to SBlue.copy(alpha = 0.7f * a), 1f to SCyan.copy(alpha = a),
                center = core,
            )
            drawArc(trail, 0f, 360f, false, Offset(core.x - r, core.y - r), Size(r * 2, r * 2), style = Stroke(2.2f * k * 2f, cap = StrokeCap.Round))
            drawCircle(SWhite.copy(alpha = a), 2.4f * k * 2f, Offset(core.x + r, core.y))
        }
    }

    // Scene 3: the mascot emerges from the central energy.
    val mA = ss(1.2f, 1.85f, t)
    if (mA > 0f) {
        val s = 0.78f + 0.22f * outCubic(ss(1.2f, 2.0f, t))
        scale(s, s, core) {
            drawImage(
                mascot,
                srcOffset = IntOffset.Zero, srcSize = IntSize(mascot.width, mascot.height),
                dstOffset = IntOffset(px(60f).toInt(), py(60f).toInt()),
                dstSize = IntSize((1134f * k).toInt(), (740f * k).toInt()),
                alpha = mA, blendMode = BlendMode.Screen,
            )
        }
        // Soft light sweep across the helmet.
        val sweep = ss(1.5f, 2.05f, t)
        if (sweep in 0.01f..0.99f) {
            val helmet = Path().apply {
                addOval(androidx.compose.ui.geometry.Rect(px(385f), py(195f), px(870f), py(545f)))
            }
            val bx = px(330f + 600f * sweep)
            clipPath(helmet) {
                rotate(18f, Offset(px(627f), py(370f))) {
                    drawRect(
                        Brush.horizontalGradient(
                            listOf(Color.Transparent, SWhite.copy(alpha = 0.28f), Color.Transparent),
                            startX = bx - 110f * k, endX = bx + 110f * k,
                        ),
                        Offset(bx - 110f * k, py(100f)), Size(220f * k, 560f * k), blendMode = BlendMode.Plus,
                    )
                }
            }
        }
        // Eyes pulse, then the chest K glows once.
        val eyes = ss(1.55f, 1.85f, t) * (1f - ss(2.3f, 2.7f, t)) * (0.55f + 0.45f * sin((t - 1.6f) * TWO_PI / 0.75f))
        if (eyes > 0f) for (e in listOf(Offset(px(600f), py(378f)), Offset(px(765f), py(408f)))) {
            val rr = 52f * k
            drawCircle(Brush.radialGradient(listOf(SCyan.copy(alpha = 0.55f * eyes), Color.Transparent), e, rr), rr, e, blendMode = BlendMode.Plus)
        }
        val kGlow = sin(PI.toFloat() * ss(1.95f, 2.6f, t))
        if (kGlow > 0f) {
            val kc = Offset(px(645f), py(662f))
            val rr = 62f * k
            drawCircle(Brush.radialGradient(listOf(SCyan.copy(alpha = 0.6f * kGlow), Color.Transparent), kc, rr), rr, kc, blendMode = BlendMode.Plus)
        }
    }

    // Scene 4: elliptical orbit with a comet head, sparks and a tilted depth cue.
    val oIn = ss(1.9f, 2.4f, t)
    if (oIn > 0f) {
        val center = Offset(px(630f), py(590f))
        val ra = 540f * k
        val rb = 150f * k
        val tilt = -17f
        val sweepP = ss(1.9f, 3.9f, t).let { 1f - (1f - it) * (1f - it) }
        val head = -2.4f + 5.6f * sweepP
        fun at(theta: Float): Pair<Offset, Float> {
            val x = ra * cos(theta)
            val y = rb * sin(theta)
            val c = cos(tilt * PI.toFloat() / 180f)
            val s = sin(tilt * PI.toFloat() / 180f)
            return Offset(center.x + x * c - y * s, center.y + x * s + y * c) to sin(theta)
        }
        rotate(tilt, center) {
            drawOval(SCyan.copy(alpha = 0.10f * oIn), Offset(center.x - ra, center.y - rb), Size(ra * 2, rb * 2), style = Stroke(1.2f * k * 2f))
        }
        val steps = 34
        var prev = at(head)
        for (i in 1..steps) {
            val f = i / steps.toFloat()
            val cur = at(head - f * 1.35f)
            val depth = 0.45f + 0.55f * (0.5f + 0.5f * prev.second) // back of the orbit is dimmer and thinner
            val a = (1f - f) * (1f - f) * oIn * depth
            drawLine(
                Brush.linearGradient(listOf(SCyan.copy(alpha = a), SBlue.copy(alpha = a)), prev.first, cur.first),
                prev.first, cur.first, strokeWidth = (1f + 5f * (1f - f) * depth) * k * 2f, cap = StrokeCap.Round,
            )
            prev = cur
        }
        val (hp, hs) = at(head)
        val hd = 0.5f + 0.5f * (0.5f + 0.5f * hs)
        drawCircle(Brush.radialGradient(listOf(SWhite.copy(alpha = oIn * hd), SCyan.copy(alpha = 0.5f * oIn * hd), Color.Transparent), hp, 26f * k), 26f * k, hp, blendMode = BlendMode.Plus)
        for (j in 1..6) {
            val (sp, ss2) = at(head - j * 0.17f)
            val jitter = sin(tw * 9f + j * 2.1f) * 7f * k
            val a = oIn * (1f - j / 7f) * (0.45f + 0.55f * (0.5f + 0.5f * ss2))
            drawCircle(SWhite.copy(alpha = a), 2.2f * k * 2f, Offset(sp.x + jitter, sp.y - jitter))
        }
    }

    // Scene 4: a small voice waveform pulse between mascot and wordmark.
    val env = ss(2.15f, 2.6f, t) * (1f - ss(3.0f, 3.4f, t))
    if (env > 0f) {
        val n = 31
        val span = len * 0.34f
        val cx = px(627f)
        val cy = py(800f)
        for (i in 0 until n) {
            val bell = sin(PI.toFloat() * i / (n - 1))
            val bar = len * 0.03f * env * bell * (0.25f + 0.75f * abs(sin(t * 7f + i * 0.6f)))
            val x = cx - span / 2 + span * i / (n - 1)
            drawLine(SCyan.copy(alpha = 0.85f * env), Offset(x, cy - bar), Offset(x, cy + bar), 2.2f * k * 2f, StrokeCap.Round)
        }
    }

    // Scene 5: wordmark wipes in with a cyan light sweep and the tagline line.
    val wP = ss(2.7f, 3.3f, t)
    if (wP > 0f) {
        val wl = px(60f)
        val wt = py(790f)
        val ww = 1134f * k
        val wh = 340f * k
        val wipe = outCubic(ss(2.7f, 3.25f, t))
        val rise = (1f - wP) * len * 0.018f
        val src = IntSize(word.width, word.height)
        val dst = IntSize(ww.toInt(), wh.toInt())
        translate(0f, rise) {
            clipRect(wl, wt, wl + ww * wipe, wt + wh) {
                drawImage(word, IntOffset.Zero, src, IntOffset(wl.toInt(), wt.toInt()), dst, alpha = wP, blendMode = BlendMode.Screen)
            }
            val bandP = ss(3.0f, 3.65f, t)
            if (bandP in 0.01f..0.99f) {
                val bx = wl + ww * (-0.1f + 1.2f * bandP)
                val sw = ww * 0.03f
                val alphas = floatArrayOf(0.2f, 0.55f, 1f, 0.55f, 0.2f)
                for (i in alphas.indices) {
                    val x0 = bx + (i - 2.5f) * sw
                    val cl = x0.coerceIn(wl, wl + ww * wipe)
                    val cr = (x0 + sw).coerceIn(wl, wl + ww * wipe)
                    if (cr <= cl) continue
                    clipRect(cl, wt, cr, wt + wh) {
                        drawImage(word, IntOffset.Zero, src, IntOffset(wl.toInt(), wt.toInt()), dst, alpha = 0.9f * alphas[i], colorFilter = ColorFilter.tint(SCyan, BlendMode.Modulate), blendMode = BlendMode.Plus)
                    }
                }
            }
        }
        val line = ss(3.1f, 3.6f, t)
        if (line > 0f) {
            val y = py(1124f)
            val half = len * 0.26f * line
            val cx = px(627f)
            drawLine(
                Brush.horizontalGradient(listOf(Color.Transparent, SCyan.copy(alpha = 0.9f), SBlue.copy(alpha = 0.9f), Color.Transparent), cx - half, cx + half),
                Offset(cx - half, y), Offset(cx + half, y), 2.2f * k * 2f, StrokeCap.Round,
            )
        }
    }
}
