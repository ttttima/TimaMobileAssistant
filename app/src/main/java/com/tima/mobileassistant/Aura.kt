package com.tima.mobileassistant

import android.animation.ValueAnimator
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.SweepGradient
import android.view.RoundedCorner
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

private const val LAYERS = 28

/** Glow around the screen edges. [level] is the voice level, 0..1, read while drawing. */
@Composable
fun Aura(level: () -> Float, modifier: Modifier = Modifier) {
    val currentLevel by rememberUpdatedState(level)
    val view = LocalView.current
    // Both change every frame, so they are only read while drawing.
    var smooth by remember { mutableFloatStateOf(0f) }
    var time by remember { mutableLongStateOf(0L) }

    LaunchedEffect(Unit) {
        // Animations turned off in the phone's settings leave a still glow.
        if (!ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect
        val start = withFrameNanos { it }
        var last = start
        while (true) {
            withFrameNanos { now ->
                val target = currentLevel()
                val settle = if (target > smooth) 0.05f else 0.4f
                smooth += (target - smooth) * (1 - exp(-(now - last) / 1e9f / settle))
                time = now - start
                last = now
            }
        }
    }

    Spacer(
        modifier.drawWithCache {
            val corner = view.rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: 0f
            val colors = with(Palette) { listOf(Accent, AccentHigh, WhiteSmoke, AccentHigh, Accent) }.map { it.toArgb() }.toIntArray()
            val sweep = SweepGradient(size.width / 2, size.height / 2, colors, null)
            val rotation = Matrix()
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                shader = sweep
            }
            onDrawBehind {
                val seconds = time / 1e9f
                val breath = 0.5f + 0.5f * sin(seconds * 2 * PI.toFloat() / 4f)
                val reach = (26 + 6 * breath + 40 * smooth).dp.toPx()
                val strength = (0.6f + 0.1f * breath + 0.3f * smooth).coerceAtMost(0.97f)
                rotation.setRotate(seconds * 24 % 360, size.width / 2, size.height / 2)
                sweep.setLocalMatrix(rotation)
                drawIntoCanvas { canvas ->
                    // Strokes centred on the edge, widest first, add up to a glow that fades smoothly inwards.
                    var drawn = 0f
                    for (layer in LAYERS downTo 1) {
                        val wanted = strength * (1 - (layer - 1f) / LAYERS).pow(2.2f)
                        paint.alpha = (255 * (1 - (1 - wanted) / (1 - drawn))).roundToInt()
                        paint.strokeWidth = 2 * reach * layer / LAYERS
                        canvas.nativeCanvas.drawRoundRect(0f, 0f, size.width, size.height, corner, corner, paint)
                        drawn = wanted
                    }
                }
            }
        }
    )
}
