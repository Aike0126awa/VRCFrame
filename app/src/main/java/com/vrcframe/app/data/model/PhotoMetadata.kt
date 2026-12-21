package com.vrcframe.app.data.model

import androidx.exifinterface.media.ExifInterface

enum class LocationResolveStatus {
    RESOLVED,
    NO_GPS,
    GPS_GEOCODE_FAILED,
}

data class PhotoMetadata(
    val takenTimeMillis: Long,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val orientation: Int = ExifInterface.ORIENTATION_NORMAL,
    val resolvedLocation: String = "",
    val locationStatus: LocationResolveStatus = LocationResolveStatus.NO_GPS,
    val isLivePhoto: Boolean = false,
    val displayName: String = "",
)
