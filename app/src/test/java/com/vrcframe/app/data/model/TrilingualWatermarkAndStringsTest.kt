package com.vrcframe.app.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

class TrilingualWatermarkAndStringsTest {

    @Test
    fun watermarkPhotographerPrefixes_matchVrchatPrintsConvention() {
        assertEquals("拍摄者", ResolvedWatermarkLanguage.ZH_CN.photographerPrefix)
        assertEquals("拍攝者", ResolvedWatermarkLanguage.ZH_TW.photographerPrefix)
        assertEquals("Taken by", ResolvedWatermarkLanguage.EN.photographerPrefix)
    }

    @Test
    fun watermarkLanguageOverride_worksIndependentlyFromAppLanguage() {
        // Chinese UI user choosing English "Taken by" watermark
        val overrideEn = ResolvedWatermarkLanguage.resolve(
            watermarkLanguage = WatermarkLanguage.EN,
            appLanguage = AppLanguage.ZH_CN,
            systemLocale = Locale.SIMPLIFIED_CHINESE,
        )
        assertEquals(ResolvedWatermarkLanguage.EN, overrideEn)
        assertEquals("Taken by", overrideEn.photographerPrefix)

        // Follow app language when app is set to Traditional Chinese
        val followTw = ResolvedWatermarkLanguage.resolve(
            watermarkLanguage = WatermarkLanguage.FOLLOW_APP,
            appLanguage = AppLanguage.ZH_TW,
            systemLocale = Locale.ENGLISH,
        )
        assertEquals(ResolvedWatermarkLanguage.ZH_TW, followTw)

        // Follow system: zh-HK resolves to Traditional Chinese
        val followHk = ResolvedWatermarkLanguage.resolve(
            watermarkLanguage = WatermarkLanguage.FOLLOW_APP,
            appLanguage = AppLanguage.FOLLOW_SYSTEM,
            systemLocale = Locale.forLanguageTag("zh-HK"),
        )
        assertEquals(ResolvedWatermarkLanguage.ZH_TW, followHk)

        // Follow system: en-US resolves to English
        val followEn = ResolvedWatermarkLanguage.resolve(
            watermarkLanguage = WatermarkLanguage.FOLLOW_APP,
            appLanguage = AppLanguage.FOLLOW_SYSTEM,
            systemLocale = Locale.US,
        )
        assertEquals(ResolvedWatermarkLanguage.EN, followEn)
    }

    @Test
    fun allTrilingualStringResources_haveCompleteKeyParity() {
        val resRoot = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        val enKeys = parseStringKeys(File(resRoot, "values/strings.xml"))
        val zhCnKeys = parseStringKeys(File(resRoot, "values-zh-rCN/strings.xml"))
        val zhTwKeys = parseStringKeys(File(resRoot, "values-zh-rTW/strings.xml"))
        val zhHkKeys = parseStringKeys(File(resRoot, "values-zh-rHK/strings.xml"))

        assertTrue("Expected > 80 localized string keys", enKeys.size > 80)
        assertEquals("zh-rCN missing/extra keys vs default EN", enKeys, zhCnKeys)
        assertEquals("zh-rTW missing/extra keys vs default EN", enKeys, zhTwKeys)
        assertEquals("zh-rHK missing/extra keys vs default EN", enKeys, zhHkKeys)
    }

    private fun parseStringKeys(xmlFile: File): Set<String> {
        assertTrue("Missing strings file: ${xmlFile.path}", xmlFile.exists())
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xmlFile)
        val nodes = doc.getElementsByTagName("string")
        val keys = LinkedHashSet<String>()
        for (i in 0 until nodes.length) {
            val name = nodes.item(i).attributes?.getNamedItem("name")?.nodeValue
            if (!name.isNullOrBlank()) keys.add(name)
        }
        return keys
    }
}
