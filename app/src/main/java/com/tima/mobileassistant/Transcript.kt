package com.tima.mobileassistant

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** What is being said, appearing one letter at a time with a soft glow. */
@Composable
fun Transcript(text: String, hint: String, modifier: Modifier = Modifier) {
    // How many letters are on screen. Counts up toward the text at a steady pace.
    val shown = remember { Animatable(0f) }
    val scroll = rememberScrollState()
    // The text the letters on screen came from.
    val before = remember { arrayOf("") }

    LaunchedEffect(text) {
        // Speech often corrects earlier words: rewrite from the first letter that changed.
        val same = text.commonPrefixWith(before[0]).length
        before[0] = text
        if (shown.value > same) shown.snapTo(same.toFloat())
        if (!ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect shown.snapTo(text.length.toFloat())
        val left = text.length - shown.value
        shown.animateTo(text.length.toFloat(), tween((left * LETTER_MS).toInt().coerceAtMost(900), easing = LinearEasing))
    }
    LaunchedEffect(scroll.maxValue) { scroll.animateScrollTo(scroll.maxValue) }

    val letters = buildAnnotatedString {
        if (text.isEmpty()) {
            withStyle(letter(0.45f)) { append(hint) }
        } else {
            text.forEachIndexed { i, c ->
                // The newest few letters fade in, so the line grows smoothly instead of ticking.
                withStyle(letter(((shown.value - i) / FADE).coerceIn(0f, 1f))) { append(c) }
            }
        }
    }
    Text(
        letters,
        modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(scroll).padding(vertical = 8.dp)
            .clearAndSetSemantics { contentDescription = text.ifEmpty { hint } },
        style = STYLE,
    )
}

/** Hidden letters still take their place, so nothing moves as they appear. */
private fun letter(alpha: Float) = SpanStyle(
    color = Palette.WhiteSmoke.copy(alpha = alpha),
    shadow = Shadow(Palette.AccentHigh.copy(alpha = 0.9f * alpha), blurRadius = 28f),
)

private const val LETTER_MS = 28f
private const val FADE = 3f

private val STYLE = TextStyle(
    fontSize = 26.sp,
    lineHeight = 34.sp,
    fontWeight = FontWeight.SemiBold,
    textAlign = TextAlign.Center,
)
