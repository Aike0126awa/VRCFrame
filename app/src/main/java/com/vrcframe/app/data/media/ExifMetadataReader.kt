package com.vrcframe.app.data.media

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import com.vrcframe.app.data.model.DateFormatStyle
import com.vrcframe.app.data.model.LocationGranularity
import com.vrcframe.app.data.model.LocationResolveStatus
import com.vrcframe.app.data.model.PhotoMetadata
import com.vrcframe.app.data.model.ResolvedWatermarkLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

object ExifMetadataReader {

    private const val TAG = "VRCFrameGeo"
    private const val GEOCODER_TIMEOUT_MS = 4500L
    private const val ONLINE_GEOCODER_TIMEOUT_MS = 5000

    /**
     * Opens an InputStream that attempts to retain original GPS EXIF via
     * MediaStore.setRequireOriginal(uri) on API 29+. Safely falls back to opening
     * the raw URI directly if the URI is from a third-party/Gallery FileProvider
     * or if ACCESS_MEDIA_LOCATION is not granted.
     */
    fun openOriginalInputStream(context: Context, uri: Uri): InputStream? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isMediaStoreUri(uri)) {
            try {
                val originalUri = MediaStore.setRequireOriginal(uri)
                context.contentResolver.openInputStream(originalUri)?.let { return it }
            } catch (_: Throwable) {
                // Fallback below: SecurityException / UnsupportedOperationException / IllegalArgumentException
            }
        }
        return runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
    }

    private fun isMediaStoreUri(uri: Uri): Boolean {
        return uri.scheme == "content" && uri.authority == MediaStore.AUTHORITY
    }

    suspend fun readMetadata(
        context: Context,
        uri: Uri,
        granularity: LocationGranularity,
        fallbackLocation: String = "",
        allowOnlineGeocoding: Boolean = false,
        resolvedLanguage: ResolvedWatermarkLanguage =
            ResolvedWatermarkLanguage.fromLocale(Locale.getDefault()),
    ): PhotoMetadata = withContext(Dispatchers.IO) {
        var takenMillis: Long? = null
        var lat: Double? = null
        var lng: Double? = null
        var orientation = ExifInterface.ORIENTATION_NORMAL

        openOriginalInputStream(context, uri)?.use { stream ->
            runCatching {
                val exif = ExifInterface(stream)
                orientation = exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
                takenMillis = parseExifDateMillis(
                    exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                        ?: exif.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED)
                        ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
                )
                val latLong = exif.latLong
                if (latLong != null && latLong.size == 2 &&
                    (latLong[0] != 0.0 || latLong[1] != 0.0)
                ) {
                    lat = latLong[0]
                    lng = latLong[1]
                }
            }
        }

        val (displayName, mediaTimeMillis) = queryBasicUriInfo(context, uri)
        val finalTimeMillis = takenMillis ?: mediaTimeMillis ?: System.currentTimeMillis()

        val resolvedLocation: String
        val locationStatus: LocationResolveStatus

        if (lat != null && lng != null) {
            var geocoded = reverseGeocodeSystem(context, lat, lng, granularity, resolvedLanguage.locale)
            if (geocoded.isBlank() && allowOnlineGeocoding) {
                geocoded = reverseGeocodeOnline(lat, lng, granularity, resolvedLanguage)
            }
            if (geocoded.isBlank()) {
                geocoded = OfflineGeoIndex.lookup(context, lat, lng, resolvedLanguage)
                if (geocoded.isNotBlank()) {
                    Log.d(TAG, "Resolved ($lat, $lng) via OfflineGeoIndex -> $geocoded")
                }
            }
            if (geocoded.isNotBlank()) {
                resolvedLocation = geocoded
                locationStatus = LocationResolveStatus.RESOLVED
            } else {
                Log.w(TAG, "All geocoding tiers returned empty for ($lat, $lng)")
                resolvedLocation = fallbackLocation.trim()
                locationStatus = LocationResolveStatus.GPS_GEOCODE_FAILED
            }
        } else {
            resolvedLocation = fallbackLocation.trim()
            locationStatus = LocationResolveStatus.NO_GPS
        }

        PhotoMetadata(
            takenTimeMillis = finalTimeMillis,
            latitude = lat,
            longitude = lng,
            orientation = orientation,
            resolvedLocation = resolvedLocation,
            locationStatus = locationStatus,
            displayName = displayName,
        )
    }

    fun formatDate(epochMillis: Long, style: DateFormatStyle): String {
        val sdf = SimpleDateFormat(style.pattern, Locale.US)
        return sdf.format(Date(epochMillis))
    }

    internal fun parseExifDateMillis(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        val normalized = raw.trim()
        val formats = arrayOf(
            "yyyy:MM:dd HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy:MM:dd",
        )
        for (pattern in formats) {
            runCatching {
                val sdf = SimpleDateFormat(pattern, Locale.US)
                sdf.isLenient = false
                sdf.parse(normalized)?.time
            }.getOrNull()?.let { return it }
        }
        return null
    }

    private fun queryBasicUriInfo(context: Context, uri: Uri): Pair<String, Long?> {
        var displayName = ""
        var fileTimeMillis: Long? = null
        val projection = arrayOf(
            OpenableColumns.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_MODIFIED,
        )
        runCatching {
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0) {
                        displayName = cursor.getString(nameIdx).orEmpty()
                    }
                    val takenIdx = cursor.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
                    if (takenIdx >= 0 && !cursor.isNull(takenIdx)) {
                        val v = cursor.getLong(takenIdx)
                        if (v > 0L) fileTimeMillis = v
                    }
                    if (fileTimeMillis == null) {
                        val modIdx = cursor.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED)
                        if (modIdx >= 0 && !cursor.isNull(modIdx)) {
                            val sec = cursor.getLong(modIdx)
                            if (sec > 0L) fileTimeMillis = sec * 1000L
                        }
                    }
                }
            }
        }
        if (displayName.isBlank()) {
            displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "photo.jpg"
        }
        return displayName to fileTimeMillis
    }

    private suspend fun reverseGeocodeSystem(
        context: Context,
        latitude: Double,
        longitude: Double,
        granularity: LocationGranularity,
        locale: Locale,
    ): String {
        if (!Geocoder.isPresent()) {
            Log.d(TAG, "System Geocoder not present on device")
            return ""
        }
        val address = withTimeoutOrNull(GEOCODER_TIMEOUT_MS) {
            fetchFirstAddress(context, latitude, longitude, locale)
        }
        if (address == null) {
            Log.d(TAG, "System Geocoder returned null/timeout for ($latitude, $longitude) locale=$locale")
            return ""
        }
        return formatAddress(address, granularity)
    }

    private suspend fun fetchFirstAddress(
        context: Context,
        latitude: Double,
        longitude: Double,
        locale: Locale,
    ): Address? {
        val geocoder = Geocoder(context, locale)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            suspendCancellableCoroutine { cont ->
                try {
                    geocoder.getFromLocation(
                        latitude,
                        longitude,
                        1,
                        object : Geocoder.GeocodeListener {
                            override fun onGeocode(addresses: MutableList<Address>) {
                                if (cont.isActive) cont.resume(addresses.firstOrNull())
                            }

                            override fun onError(errorMessage: String?) {
                                Log.w(TAG, "Geocoder.onError: $errorMessage")
                                if (cont.isActive) cont.resume(null)
                            }
                        }
                    )
                } catch (t: Throwable) {
                    Log.w(TAG, "Geocoder.getFromLocation threw: ${t.message}")
                    if (cont.isActive) cont.resume(null)
                }
            }
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    @Suppress("DEPRECATION")
                    geocoder.getFromLocation(latitude, longitude, 1)?.firstOrNull()
                }.onFailure {
                    Log.w(TAG, "Legacy Geocoder failed: ${it.message}")
                }.getOrNull()
            }
        }
    }

    /**
     * Optional privacy-conscious online reverse geocoding fallback (BigDataCloud free client API,
     * no API key required, 5s timeout). Only called when the user explicitly opts in via Settings
     * and Android's built-in Geocoder fails or returns empty.
     */
    private suspend fun reverseGeocodeOnline(
        latitude: Double,
        longitude: Double,
        granularity: LocationGranularity,
        resolvedLanguage: ResolvedWatermarkLanguage,
    ): String = withContext(Dispatchers.IO) {
        val urlStr = String.format(
            Locale.US,
            "https://api.bigdatacloud.net/data/reverse-geocode-client?latitude=%.6f&longitude=%.6f&localityLanguage=%s",
            latitude,
            longitude,
            resolvedLanguage.bigDataCloudLang,
        )
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = ONLINE_GEOCODER_TIMEOUT_MS
                readTimeout = ONLINE_GEOCODER_TIMEOUT_MS
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return@withContext ""
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            parseBigDataCloudResponse(body, granularity)
        } catch (_: Throwable) {
            ""
        } finally {
            conn?.disconnect()
        }
    }

    internal fun parseBigDataCloudResponse(
        jsonText: String,
        granularity: LocationGranularity,
    ): String {
        val json = runCatching { JSONObject(jsonText) }.getOrNull() ?: return ""
        val principalSub = json.optString("principalSubdivision", "").trim()
        val city = json.optString("city", "").trim()
        val locality = json.optString("locality", "").trim()

        val primaryCity = city.ifBlank { principalSub }
        return formatLocationParts(
            primaryCity = primaryCity,
            district = if (locality != primaryCity) locality else "",
            detail = "",
            granularity = granularity,
        )
    }

    internal fun formatAddress(address: Address, granularity: LocationGranularity): String {
        val admin = address.adminArea?.trim().orEmpty()
        val subAdmin = address.subAdminArea?.trim().orEmpty()
        val city = address.locality?.trim().orEmpty()
        val district = address.subLocality?.trim().orEmpty()
        val street = address.thoroughfare?.trim().orEmpty()
        val feature = address.featureName?.trim().orEmpty()

        val primaryCity = city.ifBlank { subAdmin }.ifBlank { admin }
        val resolvedDistrict = district.ifBlank {
            if (city.isNotBlank() && subAdmin.isNotBlank() && subAdmin != city) subAdmin else ""
        }
        val detail = when {
            street.isNotBlank() && !street.equals(resolvedDistrict, ignoreCase = true) -> street
            feature.isNotBlank() &&
                feature != primaryCity &&
                feature != resolvedDistrict &&
                !feature.all { it.isDigit() } -> feature
            else -> ""
        }

        return formatLocationParts(
            primaryCity = primaryCity,
            district = resolvedDistrict,
            detail = detail,
            granularity = granularity,
        )
    }

    internal fun formatLocationParts(
        primaryCity: String,
        district: String,
        detail: String,
        granularity: LocationGranularity,
    ): String {
        return when (granularity) {
            LocationGranularity.CITY -> primaryCity
            LocationGranularity.CITY_DISTRICT -> {
                val parts = LinkedHashSet<String>()
                if (primaryCity.isNotBlank()) parts.add(primaryCity)
                if (district.isNotBlank() && district != primaryCity) parts.add(district)
                parts.joinToString(" · ")
            }
            LocationGranularity.DETAILED -> {
                val parts = LinkedHashSet<String>()
                if (primaryCity.isNotBlank()) parts.add(primaryCity)
                if (district.isNotBlank() && district != primaryCity) parts.add(district)
                if (detail.isNotBlank() && detail != primaryCity && detail != district) parts.add(detail)
                parts.joinToString(" · ")
            }
        }
    }
}
