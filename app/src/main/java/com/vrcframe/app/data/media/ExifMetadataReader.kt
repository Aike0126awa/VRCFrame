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
import com.vrcframe.app.BuildConfig
import com.vrcframe.app.data.model.DateFormatStyle
import com.vrcframe.app.data.model.LocationGranularity
import com.vrcframe.app.data.model.LocationResolveStatus
import com.vrcframe.app.data.model.PhotoMetadata
import com.vrcframe.app.data.model.ResolvedWatermarkLanguage
import com.vrcframe.app.engine.livephoto.JpegSegmentParser
import com.vrcframe.app.engine.livephoto.LivePhotoProcessor
import com.vrcframe.app.engine.livephoto.LivePhotoXmpCodec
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
    private const val NOMINATIM_MIN_INTERVAL_MS = 1000L
    private val ISO6709_REGEX = Regex("([+-]\\d+(?:\\.\\d+)?)([+-]\\d+(?:\\.\\d+)?)(?:[+-]\\d+(?:\\.\\d+)?)?/?")
    private val XYZ_ATOM_MAGIC = byteArrayOf(0xA9.toByte(), 'x'.code.toByte(), 'y'.code.toByte(), 'z'.code.toByte())

    private val nominatimLock = Any()
    @Volatile
    private var lastNominatimRequestMs = 0L
    private val onlineGeoCache = LinkedHashMap<String, String>(64, 0.75f, true)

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
                if (latLong != null && latLong.size == 2 && isValidCoordinates(latLong[0], latLong[1])) {
                    lat = latLong[0]
                    lng = latLong[1]
                }
            }
        }

        // Fallback for Live Photos whose JPEG EXIF GPS was zeroed/stripped: read MP4 moov/udta/©xyz
        if (lat == null || lng == null) {
            val mp4Coords = runCatching {
                openOriginalInputStream(context, uri)?.use { stream ->
                    extractMp4GpsFromBytes(stream.readBytes())
                }
            }.getOrNull()
            if (mp4Coords != null) {
                lat = mp4Coords.first
                lng = mp4Coords.second
                Log.d(TAG, "Recovered GPS from embedded Live Photo MP4 ©xyz: ($lat, $lng)")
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
                geocoded = OfflineGeoIndex.lookup(context, lat, lng, granularity, resolvedLanguage)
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

    /**
     * Validates GPS coordinates, rejecting NaN, infinity, out-of-range values, and zeroed-out (0, 0).
     */
    internal fun isValidCoordinates(latitude: Double, longitude: Double): Boolean {
        if (!latitude.isFinite() || !longitude.isFinite()) return false
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return false
        if (latitude == 0.0 && longitude == 0.0) return false
        return true
    }

    /**
     * Parses an ISO-6709 coordinate string (e.g. `+22.2304+113.5473/`, `+22.2304+113.5473+012.500/`,
     * `-33.8688+151.2093/`, `+40.7128-074.0060/`).
     */
    internal fun parseIso6709(raw: String?): Pair<Double, Double>? {
        if (raw.isNullOrBlank()) return null
        val match = ISO6709_REGEX.find(raw.trim()) ?: return null
        val lat = match.groupValues[1].toDoubleOrNull() ?: return null
        val lon = match.groupValues[2].toDoubleOrNull() ?: return null
        return if (isValidCoordinates(lat, lon)) lat to lon else null
    }

    /**
     * Locates an embedded Live Photo MP4 inside [bytes] using [JpegSegmentParser] and scans for
     * ISO-6709 coordinates inside `moov/udta/©xyz` (or `moov/udta/meta/©xyz`).
     */
    internal fun extractMp4GpsFromBytes(bytes: ByteArray): Pair<Double, Double>? {
        val parsed = JpegSegmentParser.parse(bytes) ?: return null
        val mp4Start = parsed.mp4StartOffset ?: return null
        val xmpInfo = LivePhotoXmpCodec.parseXmp(parsed.standardXmpXml)
        val mp4End = LivePhotoProcessor.resolveCleanMp4End(
            totalBytes = bytes.size,
            mp4Start = mp4Start,
            mp4BoxEndOffset = parsed.mp4BoxEndOffset,
            xmpInfo = xmpInfo,
        )
        if (mp4End <= mp4Start + 32) return null
        return extractXyzAtomFromSlice(bytes, mp4Start, mp4End)
    }

    internal fun extractXyzAtomFromSlice(
        bytes: ByteArray,
        start: Int,
        end: Int,
    ): Pair<Double, Double>? {
        val safeEnd = end.coerceAtMost(bytes.size)
        var i = start.coerceAtLeast(0)
        val limit = safeEnd - 8
        while (i <= limit) {
            if (bytes[i] == XYZ_ATOM_MAGIC[0] &&
                bytes[i + 1] == XYZ_ATOM_MAGIC[1] &&
                bytes[i + 2] == XYZ_ATOM_MAGIC[2] &&
                bytes[i + 3] == XYZ_ATOM_MAGIC[3]
            ) {
                // QuickTime ©xyz payload: [2-byte strLen][2-byte langCode][UTF-8 ISO-6709 string]
                val payloadStart = i + 4
                val strLen = if (payloadStart + 4 <= safeEnd) {
                    ((bytes[payloadStart].toInt() and 0xFF) shl 8) or
                        (bytes[payloadStart + 1].toInt() and 0xFF)
                } else {
                    0
                }
                val candidate = if (strLen in 8..64 && payloadStart + 4 + strLen <= safeEnd) {
                    String(bytes, payloadStart + 4, strLen, Charsets.UTF_8)
                } else {
                    val scanLen = (safeEnd - payloadStart).coerceAtMost(64)
                    String(bytes, payloadStart, scanLen, Charsets.ISO_8859_1)
                }
                parseIso6709(candidate)?.let { return it }
            }
            i++
        }
        return null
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
     * Optional privacy-conscious online reverse geocoding fallback (only called when user explicitly
     * opts in via Settings and Android's built-in Geocoder fails or returns empty):
     * 1. OSM Nominatim (full CITY / CITY_DISTRICT / DETAILED street & POI support, >= 1s throttle, cached)
     * 2. BigDataCloud free client API fallback
     */
    private suspend fun reverseGeocodeOnline(
        latitude: Double,
        longitude: Double,
        granularity: LocationGranularity,
        resolvedLanguage: ResolvedWatermarkLanguage,
    ): String = withContext(Dispatchers.IO) {
        val cacheKey = String.format(
            Locale.US,
            "%.4f,%.4f,%s,%s",
            latitude,
            longitude,
            granularity.name,
            resolvedLanguage.name,
        )
        synchronized(onlineGeoCache) {
            onlineGeoCache[cacheKey]?.let { return@withContext it }
        }

        var result = reverseGeocodeNominatim(latitude, longitude, granularity, resolvedLanguage)
        if (result.isBlank()) {
            result = reverseGeocodeBigDataCloud(latitude, longitude, granularity, resolvedLanguage)
        }
        if (result.isNotBlank()) {
            synchronized(onlineGeoCache) {
                if (onlineGeoCache.size >= 64) {
                    val firstKey = onlineGeoCache.keys.firstOrNull()
                    if (firstKey != null) onlineGeoCache.remove(firstKey)
                }
                onlineGeoCache[cacheKey] = result
            }
        }
        result
    }

    private fun reverseGeocodeNominatim(
        latitude: Double,
        longitude: Double,
        granularity: LocationGranularity,
        resolvedLanguage: ResolvedWatermarkLanguage,
    ): String {
        // Respect Nominatim >= 1s request throttle
        synchronized(nominatimLock) {
            val elapsed = System.currentTimeMillis() - lastNominatimRequestMs
            if (elapsed in 0 until NOMINATIM_MIN_INTERVAL_MS) {
                runCatching { Thread.sleep(NOMINATIM_MIN_INTERVAL_MS - elapsed) }
            }
            lastNominatimRequestMs = System.currentTimeMillis()
        }

        val acceptLanguage = when (resolvedLanguage) {
            ResolvedWatermarkLanguage.ZH_CN -> "zh-CN,zh;q=0.9,en;q=0.5"
            ResolvedWatermarkLanguage.ZH_TW -> "zh-TW,zh-Hant;q=0.9,en;q=0.5"
            ResolvedWatermarkLanguage.EN -> "en-US,en;q=0.9"
        }
        val urlStr = String.format(
            Locale.US,
            "https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=%.6f&lon=%.6f&zoom=18&addressdetails=1",
            latitude,
            longitude,
        )
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = ONLINE_GEOCODER_TIMEOUT_MS
                readTimeout = ONLINE_GEOCODER_TIMEOUT_MS
                setRequestProperty(
                    "User-Agent",
                    "VRCFrame/${BuildConfig.VERSION_NAME} (https://github.com/Aike0126awa/VRCFrame)",
                )
                setRequestProperty("Accept-Language", acceptLanguage)
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return ""
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            parseNominatimResponse(body, granularity, resolvedLanguage)
        } catch (t: Throwable) {
            Log.w(TAG, "Nominatim reverse geocode failed: ${t.message}")
            ""
        } finally {
            conn?.disconnect()
        }
    }

    internal fun parseNominatimResponse(
        jsonText: String,
        granularity: LocationGranularity,
        resolvedLanguage: ResolvedWatermarkLanguage = ResolvedWatermarkLanguage.ZH_CN,
    ): String {
        val json = runCatching { JSONObject(jsonText) }.getOrNull() ?: return ""
        val addr = json.optJSONObject("address") ?: return ""

        val primaryCity = listOf("city", "municipality", "town", "county", "state")
            .firstNotNullOfOrNull { key -> addr.optString(key, "").trim().takeIf { it.isNotEmpty() } }
            .orEmpty()
        val district = listOf("city_district", "district", "borough", "suburb", "quarter", "neighbourhood")
            .firstNotNullOfOrNull { key ->
                addr.optString(key, "").trim().takeIf {
                    it.isNotEmpty() && !it.equals(primaryCity, ignoreCase = true)
                }
            }.orEmpty()
        val road = addr.optString("road", "").trim().ifBlank { addr.optString("pedestrian", "").trim() }
        val house = addr.optString("house_number", "").trim()
        val poi = json.optString("name", "").trim().takeIf {
            it.isNotEmpty() &&
                !it.equals(primaryCity, ignoreCase = true) &&
                !it.equals(district, ignoreCase = true)
        }.orEmpty()
        val detail = when {
            poi.isNotEmpty() -> poi
            road.isNotEmpty() && house.isNotEmpty() -> "$road $house"
            road.isNotEmpty() -> road
            else -> ""
        }

        return formatLocationParts(
            primaryCity = primaryCity,
            district = district,
            detail = detail,
            granularity = granularity,
            resolvedLanguage = resolvedLanguage,
        )
    }

    private fun reverseGeocodeBigDataCloud(
        latitude: Double,
        longitude: Double,
        granularity: LocationGranularity,
        resolvedLanguage: ResolvedWatermarkLanguage,
    ): String {
        val urlStr = String.format(
            Locale.US,
            "https://api.bigdatacloud.net/data/reverse-geocode-client?latitude=%.6f&longitude=%.6f&localityLanguage=%s",
            latitude,
            longitude,
            resolvedLanguage.bigDataCloudLang,
        )
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = ONLINE_GEOCODER_TIMEOUT_MS
                readTimeout = ONLINE_GEOCODER_TIMEOUT_MS
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return ""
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
        resolvedLanguage: ResolvedWatermarkLanguage = ResolvedWatermarkLanguage.ZH_CN,
    ): String {
        val sep = if (resolvedLanguage == ResolvedWatermarkLanguage.EN) ", " else " · "
        val effectiveDistrict = if (
            resolvedLanguage != ResolvedWatermarkLanguage.EN &&
            OfflineGeoIndex.containsCjk(primaryCity) &&
            district.isNotBlank() &&
            !OfflineGeoIndex.containsCjk(district)
        ) {
            ""
        } else {
            district
        }
        return when (granularity) {
            LocationGranularity.CITY -> primaryCity
            LocationGranularity.CITY_DISTRICT -> {
                val parts = LinkedHashSet<String>()
                if (resolvedLanguage == ResolvedWatermarkLanguage.EN) {
                    if (effectiveDistrict.isNotBlank() && !effectiveDistrict.equals(primaryCity, ignoreCase = true)) parts.add(effectiveDistrict)
                    if (primaryCity.isNotBlank()) parts.add(primaryCity)
                } else {
                    if (primaryCity.isNotBlank()) parts.add(primaryCity)
                    if (effectiveDistrict.isNotBlank() && !effectiveDistrict.equals(primaryCity, ignoreCase = true)) parts.add(effectiveDistrict)
                }
                parts.joinToString(sep)
            }
            LocationGranularity.DETAILED -> {
                val parts = LinkedHashSet<String>()
                if (resolvedLanguage == ResolvedWatermarkLanguage.EN) {
                    if (detail.isNotBlank() && !detail.equals(primaryCity, ignoreCase = true) && !detail.equals(effectiveDistrict, ignoreCase = true)) parts.add(detail)
                    if (effectiveDistrict.isNotBlank() && !effectiveDistrict.equals(primaryCity, ignoreCase = true)) parts.add(effectiveDistrict)
                    if (primaryCity.isNotBlank()) parts.add(primaryCity)
                } else {
                    if (primaryCity.isNotBlank()) parts.add(primaryCity)
                    if (effectiveDistrict.isNotBlank() && !effectiveDistrict.equals(primaryCity, ignoreCase = true)) parts.add(effectiveDistrict)
                    if (detail.isNotBlank() && !detail.equals(primaryCity, ignoreCase = true) && !detail.equals(effectiveDistrict, ignoreCase = true)) parts.add(detail)
                }
                parts.joinToString(sep)
            }
        }
    }
}
