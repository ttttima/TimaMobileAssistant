package com.tima.mobileassistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class StarMotionTest {
    private val motion = StarMotion(Random(1))

    private fun run(seconds: Float, level: Float, listening: Boolean = true, each: () -> Unit = {}) =
        repeat((seconds * 60).toInt()) {
            motion.advance(1 / 60f, level, listening)
            each()
        }

    @Test fun `a voice stretches the star and silence brings it back`() {
        var last = 0f
        run(2f, 0.9f) {
            assertTrue("never jumps", motion.voice.value - last < 0.1f)
            last = motion.voice.value
        }
        assertTrue(motion.voice.value > 0.8f)
        run(6f, 0f, listening = false)
        assertEquals(0f, motion.voice.value, 0.01f)
        assertEquals(0f, motion.attention.value, 0.01f)
    }

    @Test fun `sparkles only come with a voice`() {
        run(3f, StarMotion.QUIET)
        assertTrue(motion.sparkles.isEmpty())
        run(3f, 0.9f) { assertTrue(motion.sparkles.size <= StarMotion.MOST_SPARKLES) }
        assertTrue(motion.sparkles.isNotEmpty())
        run(2f, 0f)
        assertTrue(motion.sparkles.isEmpty())
    }

    @Test fun `blinks now and then`() {
        var shut = 0
        var before = 1f
        run(30f, 0f) {
            if (motion.eyes < 0.5f && before >= 0.5f) shut++
            before = motion.eyes
        }
        assertTrue("$shut blinks", shut in 4..11)
    }
}
