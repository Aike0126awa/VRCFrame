package com.vrcframe.app.data.model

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
)

data class WatermarkRenderParams(
    val authorName: String,
    val dateText: String,
    val locationText: String,
    val noteText: String = "",
)
