package com.vrcframe.app.data.media

import com.vrcframe.app.data.model.ResolvedWatermarkLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OfflineGeoIndexTest {

    private fun loadBundledEntries(): List<OfflineGeoIndex.PlaceEntry> {
        val assetFile = listOf(
            File("src/main/assets/offline_places_trilingual.tsv"),
            File("app/src/main/assets/offline_places_trilingual.tsv"),
        ).first { it.exists() }
        return assetFile.inputStream().use { OfflineGeoIndex.parseTsv(it) }
    }

    @Test
    fun lookupMacauCoordinates_returnsExactTrilingualNames() {
        val entries = loadBundledEntries()
        assertTrue("Offline geo index should contain >= 150 places", entries.size >= 150)

        // Exact Samsung One UI test coordinates: (22.1995, 113.5465) -> Macau
        assertEquals(
            "澳门",
            OfflineGeoIndex.lookupInEntries(entries, 22.1995, 113.5465, ResolvedWatermarkLanguage.ZH_CN),
        )
        assertEquals(
            "澳門",
            OfflineGeoIndex.lookupInEntries(entries, 22.1995, 113.5465, ResolvedWatermarkLanguage.ZH_TW),
        )
        assertEquals(
            "Macau",
            OfflineGeoIndex.lookupInEntries(entries, 22.1995, 113.5465, ResolvedWatermarkLanguage.EN),
        )
    }

    @Test
    fun lookupMajorCitiesAndOcean_behavesAccurately() {
        val entries = loadBundledEntries()

        assertEquals(
            "哈尔滨市",
            OfflineGeoIndex.lookupInEntries(entries, 45.7732, 126.6200, ResolvedWatermarkLanguage.ZH_CN),
        )
        assertEquals(
            "Tokyo",
            OfflineGeoIndex.lookupInEntries(entries, 35.6895, 139.6917, ResolvedWatermarkLanguage.EN),
        )
        assertEquals(
            "臺北",
            OfflineGeoIndex.lookupInEntries(entries, 25.0478, 121.5170, ResolvedWatermarkLanguage.ZH_TW),
        )
        // Middle of Pacific Ocean -> must return empty string (no false match)
        assertEquals(
            "",
            OfflineGeoIndex.lookupInEntries(entries, 0.0, -160.0, ResolvedWatermarkLanguage.EN),
        )
    }
}
