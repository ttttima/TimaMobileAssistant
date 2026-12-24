package com.tima.mobileassistant

import android.view.Window
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import java.util.function.Consumer
import kotlin.math.roundToInt

/** Turns whatever is behind this see-through [window] into frosted glass while [on]. */
@Composable
fun Frost(window: Window, on: Boolean, modifier: Modifier = Modifier) {
    val amount = remember { Animatable(0f) }
    val radius = with(LocalDensity.current) { BLUR.toPx() }
    val manager = LocalContext.current.getSystemService(WindowManager::class.java)
    // The phone turns blur off by itself, for example to save battery.
    var canBlur by remember { mutableStateOf(manager.isCrossWindowBlurEnabled) }

    DisposableEffect(manager) {
        val listener = Consumer<Boolean> { canBlur = it }
        manager.addCrossWindowBlurEnabledListener(listener)
        onDispose { manager.removeCrossWindowBlurEnabledListener(listener) }
    }
    LaunchedEffect(on) {
        amount.animateTo(if (on) 1f else 0f, tween(if (on) 320 else 220)) {
            window.setBackgroundBlurRadius((radius * value).roundToInt())
        }
    }
    Spacer(
        modifier.drawBehind {
            // Without blur a denser tint keeps the screen behind from competing with the star.
            val density = if (canBlur) 1f else 1.7f
            drawRect(
                Brush.verticalGradient(
                    0f to Tint.copy(alpha = 0.34f * density),
                    0.45f to Tint.copy(alpha = 0.42f * density),
                    1f to Tint.copy(alpha = 0.54f * density),
                ),
                alpha = amount.value,
            )
        }
    )
}

private val BLUR = 32.dp
private val Tint = Color(0xFF1C222A)
