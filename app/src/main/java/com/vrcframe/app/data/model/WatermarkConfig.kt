package com.vrcframe.app.data.model

import java.util.Locale

enum class AppLanguage(val languageTag: String) {
    FOLLOW_SYSTEM(""),
    ZH_CN("zh-Hans-CN"),
    ZH_TW("zh-Hant-TW"),
    EN("en");

    companion object {
        fun fromName(name: String?): AppLanguage =
            entries.firstOrNull { it.name == name } ?: FOLLOW_SYSTEM
    }
}

enum class WatermarkLanguage {
    FOLLOW_APP,
    EN,
    ZH_CN,
    ZH_TW;

    companion object {
        fun fromName(name: String?): WatermarkLanguage =
            entries.firstOrNull { it.name == name } ?: FOLLOW_APP
    }
}

enum class ResolvedWatermarkLanguage(
    val photographerPrefix: String,
    val locale: Locale,
    val bigDataCloudLang: String,
) {
    ZH_CN("拍摄者", Locale.SIMPLIFIED_CHINESE, "zh"),
    ZH_TW("拍攝者", Locale.TRADITIONAL_CHINESE, "zh-Hant"),
    EN("Taken by", Locale.ENGLISH, "en");

    companion object {
        fun resolve(
            watermarkLanguage: WatermarkLanguage,
            appLanguage: AppLanguage = AppLanguage.FOLLOW_SYSTEM,
            systemLocale: Locale = Locale.getDefault(),
        ): ResolvedWatermarkLanguage {
            return when (watermarkLanguage) {
                WatermarkLanguage.EN -> EN
                WatermarkLanguage.ZH_CN -> ZH_CN
                WatermarkLanguage.ZH_TW -> ZH_TW
                WatermarkLanguage.FOLLOW_APP -> when (appLanguage) {
                    AppLanguage.EN -> EN
                    AppLanguage.ZH_CN -> ZH_CN
                    AppLanguage.ZH_TW -> ZH_TW
                    AppLanguage.FOLLOW_SYSTEM -> fromLocale(systemLocale)
                }
            }
        }

        fun fromLocale(locale: Locale): ResolvedWatermarkLanguage {
            if (!locale.language.equals("zh", ignoreCase = true)) {
                return EN
            }
            val script = locale.script
            val country = locale.country
            val isTraditional = script.equals("Hant", ignoreCase = true) ||
                country.equals("TW", ignoreCase = true) ||
                country.equals("HK", ignoreCase = true) ||
                country.equals("MO", ignoreCase = true)
            return if (isTraditional) ZH_TW else ZH_CN
        }
    }
}

enum class DateFormatStyle(val pattern: String, val label: String) {
    MM_DD_YYYY("MM/dd/yyyy", "MM/dd/yyyy（VRChat 默认）"),
    YYYY_MM_DD("yyyy/MM/dd", "yyyy/MM/dd（中式日期）");

    companion object {
        fun fromName(name: String?): DateFormatStyle =
            entries.firstOrNull { it.name == name } ?: MM_DD_YYYY
    }
}

enum class LocationGranularity(val label: String) {
    CITY("城市"),
    CITY_DISTRICT("城市 · 区县"),
    DETAILED("详细地点");

    companion object {
        fun fromName(name: String?): LocationGranularity =
            entries.firstOrNull { it.name == name } ?: CITY_DISTRICT
    }
}

enum class LiveUpdatesMode(val label: String) {
    AUTO("自动（推荐）"),
    FORCE_ENABLE("强制开启（实验性）"),
    CLASSIC_ONLY("经典通知");

    companion object {
        fun fromName(name: String?): LiveUpdatesMode =
            entries.firstOrNull { it.name == name } ?: AUTO
    }
}

data class WatermarkSettings(
    val authorName: String = "VRCPhotographer",
    val dateFormat: DateFormatStyle = DateFormatStyle.MM_DD_YYYY,
    val locationGranularity: LocationGranularity = LocationGranularity.CITY_DISTRICT,
    val fallbackLocation: String = "",
    val jpegQuality: Int = 95,
    val preserveLivePhoto: Boolean = true,
    val autoWatermarkEnabled: Boolean = false,
    val allowOnlineGeocoding: Boolean = false,
    val overlayBubbleEnabled: Boolean = true,
    val liveUpdatesMode: LiveUpdatesMode = LiveUpdatesMode.AUTO,
    val hasShownNativeUnverifiedDialog: Boolean = false,
    val hasCompletedOnboardingPermissions: Boolean = false,
    val appLanguage: AppLanguage = AppLanguage.FOLLOW_SYSTEM,
    val watermarkLanguage: WatermarkLanguage = WatermarkLanguage.FOLLOW_APP,
)

data class WatermarkRenderParams(
    val authorName: String,
    val dateText: String,
    val locationText: String,
    val noteText: String = "",
    val photographerLabel: String = ResolvedWatermarkLanguage.ZH_CN.photographerPrefix,
)
