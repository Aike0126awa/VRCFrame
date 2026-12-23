package com.vrcframe.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class BackMotionTest {
    @Test
    fun mirroredDragsTrackBothEdgesWithStalledProgress() {
        val left = BackMotion(1000f)
        val right = BackMotion(1000f)
        for (distance in listOf(0f, 40f, 250f, 430f, 150f, 0f)) {
            assertEquals(distance / 1000f, left.offset(false, 20f + distance, 0f), 0.001f)
            assertEquals(-distance / 1000f, right.offset(true, 1020f - distance, 0f), 0.001f)
        }
    }

    @Test
    fun directionStaysLockedWhenEdgeChangesDuringDrag() {
        val motion = BackMotion(500f)
        motion.offset(true, 495f, 0f)
        assertEquals(-0.2f, motion.offset(false, 395f, 0f), 0.001f)
        assertEquals(-0.48f, motion.offset(false, 5f, 1f), 0.001f)
    }

    @Test
    fun progressWorksWithoutUsableCoordinates() {
        assertEquals(-0.24f, BackMotion(0f).offset(true, 0f, 0.5f), 0.001f)
        assertEquals(0.24f, BackMotion(1000f).offset(false, Float.NaN, 0.5f), 0.001f)
        assertEquals(0f, BackMotion(1000f).offset(false, Float.NaN, Float.NaN), 0.001f)
    }

    @Test
    fun platformProgressWinsOverSmallFrozenOrReversedTouchCoordinates() {
        for (right in listOf(false, true)) {
            val motion = BackMotion(1000f)
            val sign = if (right) -1f else 1f
            motion.offset(right, 500f, 0f)
            motion.offset(right, 500f + sign * 5f, 0f)
            for (progress in listOf(0.1f, 0.5f, 1f, 0.6f, 0f)) {
                assertEquals(sign * 0.48f * progress,
                    motion.offset(right, 500f + sign * 5f, progress), 0.001f)
            }
        }
    }

    @Test
    fun rightEdgeProgressDoesNotRequireTouchCoordinates() {
        val motion = BackMotion(1080f)
        assertEquals(-0.12f, motion.offset(true, Float.NaN, 0.25f), 0.001f)
        assertEquals(-0.36f, motion.offset(true, 0f, 0.75f), 0.001f)
        assertEquals(0f, motion.offset(true, 300f, 0f), 0.001f)
    }
}
