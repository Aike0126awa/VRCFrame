package com.vrcframe.app.service

import com.vrcframe.app.data.prefs.SettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoWatermarkPolicyTest {

    @Test
    fun eligibleCameraPathAcceptsDcimCameraAndRejectsOutputFolder() {
        assertTrue(AutoWatermarkWorker.isEligibleCameraPath("DCIM/Camera/"))
        assertTrue(AutoWatermarkWorker.isEligibleCameraPath("/storage/emulated/0/DCIM/Camera/IMG_001.jpg"))
        assertFalse(AutoWatermarkWorker.isEligibleCameraPath("Pictures/VRCFrame/"))
        assertFalse(AutoWatermarkWorker.isEligibleCameraPath("/storage/emulated/0/Pictures/VRCFrame/VRCFrame_1.jpg"))
        assertFalse(AutoWatermarkWorker.isEligibleCameraPath("Pictures/Screenshots/"))
        assertFalse(AutoWatermarkWorker.isEligibleCameraPath("DCIM/Camera/VRCFrame/test.jpg"))
    }

    @Test
    fun boundedProcessedMediaIdStoreEvictsOldestBeyondCapacity() {
        var csv: String? = null
        for (id in 1L..505L) {
            csv = SettingsRepository.appendBoundedMediaId(csv, id, maxEntries = 500)
        }
        val stored = SettingsRepository.parseIdSet(csv)
        assertEquals(500, stored.size)
        // Oldest 1..5 must be evicted; 6..505 retained
        assertFalse(stored.contains(1L))
        assertFalse(stored.contains(5L))
        assertTrue(stored.contains(6L))
        assertTrue(stored.contains(505L))
    }

    @Test
    fun boundedProcessedMediaIdStoreDeduplicatesAndRefreshesOrder() {
        var csv = SettingsRepository.appendBoundedMediaId(null, 10L, maxEntries = 3)
        csv = SettingsRepository.appendBoundedMediaId(csv, 20L, maxEntries = 3)
        csv = SettingsRepository.appendBoundedMediaId(csv, 30L, maxEntries = 3)
        // Re-touch 10 so 20 becomes oldest
        csv = SettingsRepository.appendBoundedMediaId(csv, 10L, maxEntries = 3)
        csv = SettingsRepository.appendBoundedMediaId(csv, 40L, maxEntries = 3)

        val stored = SettingsRepository.parseIdSet(csv)
        assertEquals(setOf(30L, 10L, 40L), stored)
    }
}
