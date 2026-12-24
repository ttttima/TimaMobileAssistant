package com.tima.mobileassistant

import android.animation.ValueAnimator
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RuntimeShader
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** Everything that moves about the star, advanced once per frame. Sizes are in star radii, angles in radians. */
class StarMotion(private val random: Random = Random.Default) {
    /** A tiny light beside the star. [age] runs from 0 to 1. */
    class Sparkle(val angle: Float, val distance: Float, val size: Float, val life: Float) {
        var age = 0f
    }

    var time = 0f
        private set
    /** 0 at rest, 1 while the microphone is open. */
    val attention = Eased()
    /** 0 in silence, up to 1 while someone speaks. */
    val voice = Eased()
    /** 1 when the eyes are open, near 0 when they are shut. */
    var eyes = 1f
        private set
    val sparkles = mutableListOf<Sparkle>()

    private var nextBlink = 1.8f
    private var nextSparkle = 0f

    val lift get() = -0.045f * wave(4.6f)
    val scaleX get() = 1 + 0.010f * wave(5.4f) + 0.020f * attention.value + 0.035f * voice.value
    val scaleY get() = 1 + 0.014f * wave(5.4f) + 0.045f * attention.value + 0.065f * voice.value
    val tilt get() = 0.012f * wave(7f) + attention.value * (0.085f + 0.02f * wave(6.2f))
    val gaze get() = 0.022f * attention.value

    fun advance(seconds: Float, level: Float, listening: Boolean) {
        time += seconds
        attention.toward(if (listening) 1f else 0f, seconds, 0.22f)
        // Room noise stays below the threshold. Slow to let go, so that the pause between words isn't a twitch.
        val speaking = ((level - QUIET) / (1 - QUIET)).coerceIn(0f, 1f)
        voice.toward(speaking, seconds, if (speaking > voice.value) 0.10f else 0.45f)
        blink()
        sparkle(seconds, speaking)
    }

    private fun wave(period: Float) = sin(time * 2 * PI.toFloat() / period)

    private fun blink() {
        val since = time - nextBlink
        eyes = when {
            since < 0 -> 1f
            since < CLOSING -> 1 - smooth(since / CLOSING)
            since < CLOSING + OPENING -> smooth((since - CLOSING) / OPENING)
            else -> {
                nextBlink = time + 2.6f + 3.4f * random.nextFloat()
                1f
            }
        }
    }

    private fun sparkle(seconds: Float, speaking: Float) {
        sparkles.forEach { it.age += seconds / it.life }
        sparkles.removeAll { it.age >= 1 }
        nextSparkle -= seconds
        if (speaking <= 0 || nextSparkle > 0 || sparkles.size >= MOST_SPARKLES) return
        nextSparkle = 0.10f + 0.12f * random.nextFloat()
        sparkles += Sparkle(
            angle = 2 * PI.toFloat() * random.nextFloat(),
            distance = 1.10f + 0.30f * random.nextFloat(),
            size = 0.035f + 0.045f * random.nextFloat(),
            life = 0.8f + 0.6f * random.nextFloat(),
        )
    }

    /** Follows a target through two filters, so it starts and stops softly and never overshoots. */
    class Eased {
        private var lead = 0f
        var value = 0f
            private set

        fun toward(target: Float, seconds: Float, settle: Float) {
            val step = 1 - exp(-seconds / settle)
            lead += (target - lead) * step
            value += (lead - value) * step
        }
    }

    companion object {
        const val QUIET = 0.3f
        const val MOST_SPARKLES = 10
        private const val CLOSING = 0.09f
        private const val OPENING = 0.17f
        private fun smooth(x: Float) = x * x * (3 - 2 * x)
    }
}

/**
 * The pearl star. [level] is the voice level, 0..1, and [floor] the height in pixels that it stays above.
 * Both are read every frame.
 */
@Composable
fun Star(level: () -> Float, listening: () -> Boolean, floor: () -> Float, modifier: Modifier = Modifier) {
    val currentLevel by rememberUpdatedState(level)
    val currentListening by rememberUpdatedState(listening)
    val currentFloor by rememberUpdatedState(floor)
    val motion = remember { StarMotion() }
    // Changes every frame, so it is only read while drawing.
    var frame by remember { mutableLongStateOf(0L) }

    LaunchedEffect(Unit) {
        // Animations turned off in the phone's settings leave a still star.
        if (!ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                // A long stall must not turn into a jump.
                motion.advance(((now - last) / 1e9f).coerceIn(0f, 0.05f), currentLevel(), currentListening())
                last = now
                frame = now
            }
        }
    }

    Spacer(
        modifier.drawWithCache {
            val shader = RuntimeShader(STAR_SHADER)
            val body = Paint().apply { this.shader = shader }
            val light = Paint(Paint.ANTI_ALIAS_FLAG)
            val largest = min(size.minDimension * 0.28f, 132.dp.toPx())
            onDrawBehind {
                frame
                // Centred on the screen, unless a tall card needs the room.
                val bottom = currentFloor().takeIf { it > 0 } ?: size.height
                val radius = min(largest, bottom / (2 * ROOM))
                if (radius < 1) return@onDrawBehind
                val x = size.width / 2
                val y = min(size.height / 2, bottom - ROOM * radius) + motion.lift * radius

                shader.setFloatUniform("center", x, y)
                shader.setFloatUniform("radius", radius)
                shader.setFloatUniform("stretch", motion.scaleX, motion.scaleY)
                shader.setFloatUniform("tilt", motion.tilt)
                shader.setFloatUniform("open", 0.05f + 0.95f * motion.eyes)
                shader.setFloatUniform("gaze", motion.gaze, -motion.gaze)
                shader.setFloatUniform("voice", motion.voice.value)
                drawIntoCanvas { canvas ->
                    val native = canvas.nativeCanvas
                    val reach = 1.8f * radius
                    native.drawRect(x - reach, y - reach, x + reach, y + reach, body)
                    motion.sparkles.forEach {
                        val shine = sin(it.age * PI.toFloat())
                        val away = (it.distance + 0.10f * it.age) * radius
                        light.color = if (it.size > 0.055f) 0xFFFFFFFF.toInt() else 0xFFD5DAE1.toInt()
                        light.alpha = (230 * shine).toInt()
                        native.save()
                        native.translate(x + cos(it.angle) * away, y + sin(it.angle) * away)
                        val scale = it.size * radius * (0.5f + 0.5f * shine)
                        native.scale(scale, scale)
                        native.drawPath(TWINKLE, light)
                        native.restore()
                    }
                }
            }
        }
    )
}

/** Space the star needs above and below its middle, in radii. */
private const val ROOM = 1.35f

/** A four-pointed star of radius 1. */
private val TWINKLE = Path().apply {
    val waist = 0.12f
    moveTo(0f, -1f)
    quadTo(waist, -waist, 1f, 0f)
    quadTo(waist, waist, 0f, 1f)
    quadTo(-waist, waist, -1f, 0f)
    quadTo(-waist, -waist, 0f, -1f)
    close()
}

/** Lengths are in star radii, y points down. A distance is negative inside the shape. */
private const val STAR_SHADER = """
uniform float2 center;
uniform float radius;
uniform float2 stretch;
uniform float tilt;
uniform float open;
uniform float2 gaze;
uniform float voice;

const float ROUND = 0.274;

float2 turn(float2 p, float a) {
    float s = sin(a);
    float c = cos(a);
    return float2(c * p.x - s * p.y, s * p.x + c * p.y);
}

// Distance to one side of the star. [a] is the angle from the nearest tip.
float edge(float size, float a) {
    float2 side = float2(0.259, -0.369);
    float2 v = size * float2(sin(a), cos(a)) - float2(0.0, 0.726);
    float along = clamp(dot(v, side) / dot(side, side), 0.0, 1.0);
    float away = length(v - side * along);
    return side.x * v.y - side.y * v.x < 0.0 ? -away : away;
}

// A five-pointed star with straight sides, grown by ROUND into soft tips.
float star(float2 p) {
    float a = atan(p.x, -p.y + 0.00001);
    a = abs(mod(a + 0.6283185, 1.2566371) - 0.6283185);
    // Blending with the side across the inner corner keeps that corner free of creases.
    float d = edge(length(p), a);
    float other = edge(length(p), 1.2566371 - a);
    float h = max(0.06 - abs(d - other), 0.0) / 0.06;
    return min(d, other) - h * h * 0.015 - ROUND;
}

float inside(float d, float soft) { return 1.0 - smoothstep(-soft, soft, d); }

float3 eye(float3 col, float2 p, float2 at, float soft) {
    float2 q = turn(p - at, 0.15);
    // The lids close toward a soft downward curve.
    float2 lid = float2(q.x, (q.y + (1.0 - open) * 1.3 * q.x * q.x) / open);
    float d = length(float2(lid.x, lid.y - clamp(lid.y, -0.098, 0.098))) - 0.192;
    // Squeezing the shape squeezes its distances too, so the edge is softened to match.
    float blur = soft * mix(1.0, 1.0 / open, clamp(abs(lid.y) / 0.29, 0.0, 1.0));
    float shut = inside(d, blur);

    float ring = exp(-pow((d - 0.012) / 0.016, 2.0)) * open;
    col = mix(col, float3(0.62, 0.65, 0.69), ring * 0.45 * smoothstep(0.15, -0.25, q.y));
    col = mix(col, float3(1.0), ring * 0.85 * smoothstep(-0.10, 0.25, q.y));

    float3 dark = mix(float3(0.105, 0.115, 0.135), float3(0.34, 0.37, 0.42), smoothstep(-0.12, 0.34, q.y));
    dark += 0.10 * smoothstep(-0.07, 0.0, d);

    float2 g = turn(q - gaze - float2(-0.030, -0.105), -0.32);
    float2 k = pow(abs(g) / 0.112, float2(0.62));
    float glint = inside((pow(k.x + k.y, 1.0 / 0.62) - 1.0) * 0.045, soft);
    float dotted = inside(length(q - gaze - float2(0.062, 0.020)) - 0.033, soft);
    dark = mix(dark, float3(0.97, 0.98, 1.0), max(glint, dotted * 0.88) * smoothstep(0.3, 0.8, open));
    return mix(col, dark, shut);
}

half4 main(float2 xy) {
    float2 raw = (xy - center) / radius;
    float2 p = turn(raw, -tilt) / stretch;
    float soft = 0.75 / radius;
    float d = star(p);

    // Light and shadow the star casts on the frosted glass behind it.
    float fade = 1.0 - smoothstep(1.35, 1.75, length(raw));
    float shadow = 0.34 * exp(-7.0 * max(star(p - float2(0.0, 0.10)), 0.0)) * fade;
    float halo = (0.16 + 0.12 * voice) * exp(-6.0 * max(d, 0.0)) * fade;
    float4 back = float4(float3(0.90, 0.93, 0.97) * halo, halo + shadow * (1.0 - halo));

    float body = inside(d, soft);
    if (body <= 0.0) return half4(back);

    // A pillow: steep at the edge, nearly flat in the middle.
    float2 e = float2(0.004, 0.0);
    float2 slope = float2(star(p + e.xy) - star(p - e.xy), star(p + e.yx) - star(p - e.yx)) / (2.0 * e.x);
    float depth = clamp(-d / ROUND, 0.0, 1.0);
    float curve = pow(1.0 - depth, 1.7);
    float2 lean = slope * curve * 0.86 + p * 0.22;
    float3 n = normalize(float3(lean, sqrt(max(1.0 - dot(lean, lean), 0.04))));
    n.xy = turn(n.xy, tilt);

    float3 sun = normalize(float3(-0.38, -0.72, 0.62));
    float lit = dot(n, sun) * 0.5 + 0.5;
    float3 col = mix(float3(0.52, 0.55, 0.60), float3(0.925, 0.935, 0.95), smoothstep(0.15, 0.92, lit));
    col *= mix(1.02, 0.88, smoothstep(-0.7, 0.85, p.y));

    // Glass: a soft sheen on the upper half, light gathered along the lower edge, one small highlight.
    float sheen = inside(d + 0.10, 0.035) * (1.0 - smoothstep(-0.80, -0.18, p.y - 0.25 * p.x * p.x));
    col = mix(col, float3(1.0), 0.62 * sheen);
    col += 0.24 * exp(-pow((d + 0.085) / 0.045, 2.0)) * max(n.y, 0.0);
    float shine = pow(max(dot(n, normalize(sun + float3(0.0, 0.0, 1.0))), 0.0), 46.0);
    col = mix(col, float3(1.0), 0.75 * shine);
    col = mix(col, float3(1.0), 0.70 * exp(-pow((d + 0.040) / 0.014, 2.0)) * smoothstep(0.5, -0.5, n.y));
    col = mix(col, float3(0.50, 0.53, 0.58), 0.80 * smoothstep(-0.026, -0.010, d));

    col = eye(col, p - gaze, float2(-0.272, 0.010), soft);
    col = eye(col, p - gaze, float2(0.306, -0.095), soft);

    col = clamp(col, 0.0, 1.0);
    return half4(float4(col, 1.0) * body + back * (1.0 - body));
}
"""
