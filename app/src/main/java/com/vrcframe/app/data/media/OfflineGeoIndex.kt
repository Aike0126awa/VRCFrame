package com.vrcframe.app.data.media

import android.content.Context
import com.vrcframe.app.data.model.ResolvedWatermarkLanguage
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Lightweight, 100% offline trilingual (Simplified Chinese / Traditional Chinese / English)
 * reverse-geocoding fallback index backed by `assets/offline_places_trilingual.tsv`.
 */
object OfflineGeoIndex {

    private const val ASSET_FILE = "offline_places_trilingual.tsv"
    private const val EARTH_RADIUS_KM = 6371.0

    data class PlaceEntry(
        val latitude: Double,
        val longitude: Double,
        val zhCn: String,
        val zhTw: String,
        val en: String,
        val maxRadiusKm: Double,
    ) {
        fun nameFor(language: ResolvedWatermarkLanguage): String = when (language) {
            ResolvedWatermarkLanguage.ZH_CN -> zhCn
            ResolvedWatermarkLanguage.ZH_TW -> zhTw
            ResolvedWatermarkLanguage.EN -> en
        }
    }

    @Volatile
    private var cachedEntries: List<PlaceEntry>? = null

    fun lookup(
        context: Context,
        latitude: Double,
        longitude: Double,
        language: ResolvedWatermarkLanguage,
    ): String {
        val entries = getOrLoadEntries(context)
        return lookupInEntries(entries, latitude, longitude, language)
    }

    internal fun lookupInEntries(
        entries: List<PlaceEntry>,
        latitude: Double,
        longitude: Double,
        language: ResolvedWatermarkLanguage,
    ): String {
        if (entries.isEmpty()) return ""
        var bestEntry: PlaceEntry? = null
        var bestDistanceKm = Double.MAX_VALUE

        for (entry in entries) {
            val dist = haversineKm(latitude, longitude, entry.latitude, entry.longitude)
            if (dist <= entry.maxRadiusKm && dist < bestDistanceKm) {
                bestDistanceKm = dist
                bestEntry = entry
            }
        }
        return bestEntry?.nameFor(language).orEmpty()
    }

    internal fun parseTsv(inputStream: InputStream): List<PlaceEntry> {
        val result = ArrayList<PlaceEntry>(256)
        BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8)).useLines { lines ->
            lines.forEach { raw ->
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) return@forEach
                val cols = line.split('\t')
                if (cols.size < 6) return@forEach
                val lat = cols[0].toDoubleOrNull() ?: return@forEach
                val lng = cols[1].toDoubleOrNull() ?: return@forEach
                val maxKm = cols[5].toDoubleOrNull() ?: return@forEach
                result.add(
                    PlaceEntry(
                        latitude = lat,
                        longitude = lng,
                        zhCn = cols[2],
                        zhTw = cols[3],
                        en = cols[4],
                        maxRadiusKm = maxKm,
                    )
                )
            }
        }
        return result
    }

    private fun getOrLoadEntries(context: Context): List<PlaceEntry> {
        cachedEntries?.let { return it }
        val loaded = runCatching {
            context.assets.open(ASSET_FILE).use { parseTsv(it) }
        }.getOrDefault(emptyList())
        cachedEntries = loaded
        return loaded
    }

    internal fun haversineKm(
        lat1: Double,
        lon1: Double,
        lat2: Double,
        lon2: Double,
    ): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)
        val a = sin(dLat / 2).pow(2) + cos(rLat1) * cos(rLat2) * sin(dLon / 2).pow(2)
        return 2.0 * EARTH_RADIUS_KM * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }
}
