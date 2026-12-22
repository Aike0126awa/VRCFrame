package com.vrcframe.app.data.media

import com.vrcframe.app.data.model.LocationGranularity
import com.vrcframe.app.data.model.ResolvedWatermarkLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class OfflineGeoIndexTest {

    private fun loadBundledDatabase(): OfflineGeoIndex.GeoDatabase {
        val bordersFile = listOf(
            File("src/main/assets/geo_borders.bin.gz"),
            File("app/src/main/assets/geo_borders.bin.gz"),
        ).first { it.exists() }
        val placesFile = listOf(
            File("src/main/assets/geo_places.tsv.gz"),
            File("app/src/main/assets/geo_places.tsv.gz"),
        ).first { it.exists() }

        return bordersFile.inputStream().use { b ->
            placesFile.inputStream().use { p ->
                OfflineGeoIndex.loadDatabase(b, p)
            }
        }
    }

    @Test
    fun globalBorders_isolateCrossBorderTerritoriesAccurately() {
        val db = loadBundledDatabase()
        assertTrue("Expected > 200 border polygons", db.borders.size > 200)
        assertTrue("Expected > 20000 global places", db.places.size > 20_000)

        // Zhuhai Gongbei vs Macau Peninsula
        assertEquals("CN", db.resolveIsoCode(22.2304, 113.5473))
        assertEquals("MO", db.resolveIsoCode(22.1995, 113.5465))

        // Shenzhen Luohu vs Hong Kong
        assertEquals("CN", db.resolveIsoCode(22.5333, 114.1130))
        assertEquals("HK", db.resolveIsoCode(22.3193, 114.1694))

        // Singapore vs Johor Bahru (Malaysia)
        assertEquals("SG", db.resolveIsoCode(1.3521, 103.8198))
        assertEquals("MY", db.resolveIsoCode(1.4655, 103.7578))

        // Detroit (US) vs Windsor (Canada)
        assertEquals("US", db.resolveIsoCode(42.3314, -83.0458))
        assertEquals("CA", db.resolveIsoCode(42.3149, -83.0364))

        // Tokyo Shibuya (Japan)
        assertEquals("JP", db.resolveIsoCode(35.6595, 139.7004))
    }

    @Test
    fun crossBorderReverseGeocode_zhuhaiMacauShenzhenGlobal_allThreeLanguagesAndGranularities() {
        val db = loadBundledDatabase()

        // 1. Zhuhai Gongbei (22.2304, 113.5473) -> MUST be Zhuhai (CN), NEVER Macau
        val zhuhaiCnCity = db.lookup(22.2304, 113.5473, LocationGranularity.CITY, ResolvedWatermarkLanguage.ZH_CN)
        val zhuhaiEnCity = db.lookup(22.2304, 113.5473, LocationGranularity.CITY, ResolvedWatermarkLanguage.EN)
        val zhuhaiCnDist = db.lookup(22.2304, 113.5473, LocationGranularity.CITY_DISTRICT, ResolvedWatermarkLanguage.ZH_CN)
        assertTrue("Expected Zhuhai CN, got: $zhuhaiCnCity", zhuhaiCnCity.contains("珠海"))
        assertTrue("Expected Zhuhai EN, got: $zhuhaiEnCity", zhuhaiEnCity.contains("Zhuhai", ignoreCase = true))
        assertFalse("Zhuhai must NOT be Macau", zhuhaiCnCity.contains("澳门") || zhuhaiCnCity.contains("澳門"))
        assertTrue("Zhuhai CITY_DISTRICT should contain 珠海: $zhuhaiCnDist", zhuhaiCnDist.contains("珠海"))

        // 2. Macau Peninsula (22.1995, 113.5465) -> MO: 澳门 / 澳門 / Macau, no duplicate "澳门 · 澳门"
        val macauCn = db.lookup(22.1995, 113.5465, LocationGranularity.CITY_DISTRICT, ResolvedWatermarkLanguage.ZH_CN)
        val macauTw = db.lookup(22.1995, 113.5465, LocationGranularity.CITY_DISTRICT, ResolvedWatermarkLanguage.ZH_TW)
        val macauEn = db.lookup(22.1995, 113.5465, LocationGranularity.CITY_DISTRICT, ResolvedWatermarkLanguage.EN)
        assertTrue("Expected Macau CN, got: $macauCn", macauCn.contains("澳门"))
        assertTrue("Expected Macau TW, got: $macauTw", macauTw.contains("澳門"))
        assertTrue("Expected Macau EN, got: $macauEn", macauEn.contains("Macau", ignoreCase = true) || macauEn.contains("Macao", ignoreCase = true))
        assertFalse("Macau must NOT duplicate city name: $macauCn", macauCn.contains("·"))

        // 3. Shenzhen Luohu (22.5333, 114.1130) -> CN: 深圳 / Shenzhen, NEVER Hong Kong, NEVER mixed CJK+English
        val szCn = db.lookup(22.5333, 114.1130, LocationGranularity.CITY_DISTRICT, ResolvedWatermarkLanguage.ZH_CN)
        val szEn = db.lookup(22.5333, 114.1130, LocationGranularity.CITY_DISTRICT, ResolvedWatermarkLanguage.EN)
        assertEquals("深圳", szCn)
        assertTrue("Expected Shenzhen EN, got: $szEn", szEn.contains("Shenzhen", ignoreCase = true))
        assertFalse("Shenzhen must NOT be Hong Kong", szCn.contains("香港"))
        assertFalse("Chinese output must NOT mix English district: $szCn", szCn.any { it in 'A'..'Z' || it in 'a'..'z' })

        // 4. Singapore vs Johor Bahru (Malaysia)
        val sgEn = db.lookup(1.3521, 103.8198, LocationGranularity.CITY, ResolvedWatermarkLanguage.EN)
        val jbEn = db.lookup(1.4655, 103.7578, LocationGranularity.CITY, ResolvedWatermarkLanguage.EN)
        assertTrue("Expected Singapore, got: $sgEn", sgEn.contains("Singapore", ignoreCase = true))
        assertTrue("Expected Johor Bahru, got: $jbEn", jbEn.contains("Johor", ignoreCase = true))

        // 5. Detroit (US) vs Windsor (CA)
        val detroitEn = db.lookup(42.3314, -83.0458, LocationGranularity.CITY, ResolvedWatermarkLanguage.EN)
        val windsorEn = db.lookup(42.3149, -83.0364, LocationGranularity.CITY, ResolvedWatermarkLanguage.EN)
        assertTrue("Expected Detroit, got: $detroitEn", detroitEn.contains("Detroit", ignoreCase = true))
        assertTrue("Expected Windsor, got: $windsorEn", windsorEn.contains("Windsor", ignoreCase = true))

        // 6. Tokyo Shibuya (35.6595, 139.7004) -> Tokyo + Shibuya
        val tokyoCnDist = db.lookup(35.6595, 139.7004, LocationGranularity.CITY_DISTRICT, ResolvedWatermarkLanguage.ZH_CN)
        val tokyoEnDist = db.lookup(35.6595, 139.7004, LocationGranularity.CITY_DISTRICT, ResolvedWatermarkLanguage.EN)
        assertTrue("Expected Tokyo in CN, got: $tokyoCnDist", tokyoCnDist.contains("东京") || tokyoCnDist.contains("東京"))
        assertTrue("Expected Tokyo in EN, got: $tokyoEnDist", tokyoEnDist.contains("Tokyo", ignoreCase = true))

        // 7. Middle of Pacific Ocean -> empty string
        assertEquals("", db.lookup(0.0, -160.0, LocationGranularity.CITY, ResolvedWatermarkLanguage.EN))
    }

    @Test
    fun parseIso6709_handlesStandardAltitudeAndNegativeCoordinates() {
        val c1 = ExifMetadataReader.parseIso6709("+22.2304+113.5473/")
        assertNotNull(c1)
        assertEquals(22.2304, c1!!.first, 1e-6)
        assertEquals(113.5473, c1.second, 1e-6)

        val c2 = ExifMetadataReader.parseIso6709("+22.2304+113.5473+012.500/")
        assertNotNull(c2)
        assertEquals(22.2304, c2!!.first, 1e-6)
        assertEquals(113.5473, c2.second, 1e-6)

        val c3 = ExifMetadataReader.parseIso6709("-33.8688+151.2093/")
        assertNotNull(c3)
        assertEquals(-33.8688, c3!!.first, 1e-6)
        assertEquals(151.2093, c3.second, 1e-6)

        val c4 = ExifMetadataReader.parseIso6709("+42.3314-083.0458/")
        assertNotNull(c4)
        assertEquals(42.3314, c4!!.first, 1e-6)
        assertEquals(-83.0458, c4.second, 1e-6)

        // Zeroed-out or out-of-range coordinates must be rejected
        assertNull(ExifMetadataReader.parseIso6709("+00.0000+000.0000/"))
        assertNull(ExifMetadataReader.parseIso6709("+95.0000+113.5473/"))
        assertFalse(ExifMetadataReader.isValidCoordinates(Double.NaN, 113.5))
        assertFalse(ExifMetadataReader.isValidCoordinates(0.0, 0.0))
    }

    @Test
    fun realOneUiSample_recoversMp4XyzCoordinates_andResolvesToZhuhaiOffline() {
        val sample = listOf(
            File("samples/OneUI 9 Live.jpg"),
            File("../samples/OneUI 9 Live.jpg"),
        ).firstOrNull { it.exists() }
        assumeTrue("Local samples/OneUI 9 Live.jpg not present (CI environment); skipping", sample != null)

        val bytes = sample!!.readBytes()
        val coords = ExifMetadataReader.extractMp4GpsFromBytes(bytes)
        assertNotNull("Failed to extract MP4 ©xyz GPS from OneUI 9 Live.jpg", coords)
        assertEquals(22.2304, coords!!.first, 1e-4)
        assertEquals(113.5473, coords.second, 1e-4)

        val db = loadBundledDatabase()
        val zhCn = db.lookup(coords.first, coords.second, LocationGranularity.CITY, ResolvedWatermarkLanguage.ZH_CN)
        val en = db.lookup(coords.first, coords.second, LocationGranularity.CITY, ResolvedWatermarkLanguage.EN)
        assertTrue("Expected Zhuhai CN for OneUI 9 sample, got: $zhCn", zhCn.contains("珠海"))
        assertTrue("Expected Zhuhai EN for OneUI 9 sample, got: $en", en.contains("Zhuhai", ignoreCase = true))
    }
}
