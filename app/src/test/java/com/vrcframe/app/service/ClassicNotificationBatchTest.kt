package com.vrcframe.app.service

import org.junit.Assert.*
import org.junit.Test

class ClassicNotificationBatchTest {
    @Test fun alertConfigurationAndTagStayStableThroughCompletion() {
        val batch = ClassicNotificationBatch()
        val first = batch.next(false)
        assertFalse(first.silentFromStart)
        // Render, wait for MP4, encode, save, and complete.
        for (completed in listOf(false, false, false, false, true)) {
            val update = batch.next(completed)
            assertEquals(first.tag, update.tag)
            assertEquals(first.silentFromStart, update.silentFromStart)
        }
        assertNull(batch.cancel())
        val next = batch.next(false)
        assertNotEquals(first.tag, next.tag)
        assertFalse(next.silentFromStart)
    }

    @Test fun cancellationAllowsNewAlertAndStandaloneCompletionIsSilent() {
        val batch = ClassicNotificationBatch()
        assertEquals(batch.next(false).tag, batch.cancel())
        assertFalse(batch.next(false).silentFromStart)
        batch.cancel()
        assertTrue(batch.next(true).silentFromStart)
        assertNull(batch.activeTag)
    }
}
