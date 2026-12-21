package com.vrcframe.app.data.media

import com.vrcframe.app.data.model.DateFormatStyle
import com.vrcframe.app.data.model.LocationGranularity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ExifMetadataReaderTest {

    @Test
    fun parseStandardExifDateAndFormatBothStyles() {
        val millis = ExifMetadataReader.parseExifDateMillis("2026:11:09 14:30:00")
        assertNotNull(millis)
        assertEquals(
            "11/09/2026",
            ExifMetadataReader.formatDate(millis!!, DateFormatStyle.MM_DD_YYYY),
        )
        assertEquals(
            "2026/11/09",
            ExifMetadataReader.formatDate(millis, DateFormatStyle.YYYY_MM_DD),
        )
    }

    @Test
    fun parseBlankOrMalformedDateReturnsNull() {
        assertNull(ExifMetadataReader.parseExifDateMillis(""))
        assertNull(ExifMetadataReader.parseExifDateMillis(null))
        assertNull(ExifMetadataReader.parseExifDateMillis("not-a-date"))
    }

    @Test
    fun formatLocationPartsRespectsGranularityAndDeduplicates() {
        assertEquals(
            "哈尔滨市",
            ExifMetadataReader.formatLocationParts("哈尔滨市", "南岗区", "中山路", LocationGranularity.CITY),
        )
        assertEquals(
            "哈尔滨市 · 南岗区",
            ExifMetadataReader.formatLocationParts("哈尔滨市", "南岗区", "中山路", LocationGranularity.CITY_DISTRICT),
        )
        assertEquals(
            "哈尔滨市 · 南岗区 · 中山路",
            ExifMetadataReader.formatLocationParts("哈尔滨市", "南岗区", "中山路", LocationGranularity.DETAILED),
        )
        assertEquals(
            "北京市",
            ExifMetadataReader.formatLocationParts("北京市", "北京市", "", LocationGranularity.CITY_DISTRICT),
        )
    }
}
