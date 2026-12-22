package com.vrcframe.app.data.media

import android.content.Context
import com.vrcframe.app.data.model.LocationGranularity
import com.vrcframe.app.data.model.ResolvedWatermarkLanguage
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.DataInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Zero-hardcoding global two-layer trilingual offline reverse-geocoding engine:
 *  - Layer 1 (`assets/geo_borders.bin.gz`): Natural Earth 1:10m Admin-0 country/territory polygons
 *    with bounding-box pruning + integer ray-casting point-in-polygon.
 *  - Layer 2 (`assets/geo_places.tsv.gz`): GeoNames cities + admin1/2 two-level trilingual index
 *    with 1-degree spatial grid bucketing, strictly scoped to the Layer-1 ISO code.
 */
object OfflineGeoIndex {

    private const val BORDERS_ASSET = "geo_borders.bin.gz"
    private const val PLACES_ASSET = "geo_places.tsv.gz"
    private const val EARTH_RADIUS_KM = 6371.0
    private const val MAX_DOMESTIC_MATCH_KM = 150.0
    private const val MAX_OFFSHORE_MATCH_KM = 80.0

    data class BorderPolygon(
        val isoCode: String,
        val minLatE5: Int,
        val maxLatE5: Int,
        val minLonE5: Int,
        val maxLonE5: Int,
        val latE5: IntArray,
        val lonE5: IntArray,
    ) {
        val bboxArea: Long
            get() = (maxLatE5.toLong() - minLatE5.toLong()) * (maxLonE5.toLong() - minLonE5.toLong())
    }

    data class PlaceEntry(
        val isoCode: String,
        val latitude: Double,
        val longitude: Double,
        val cityCn: String,
        val cityTw: String,
        val cityEn: String,
        val districtCn: String,
        val districtTw: String,
        val districtEn: String,
    ) {
        fun cityFor(language: ResolvedWatermarkLanguage): String = when (language) {
            ResolvedWatermarkLanguage.ZH_CN -> cityCn
            ResolvedWatermarkLanguage.ZH_TW -> cityTw
            ResolvedWatermarkLanguage.EN -> cityEn
        }

        fun districtFor(language: ResolvedWatermarkLanguage): String = when (language) {
            ResolvedWatermarkLanguage.ZH_CN -> districtCn
            ResolvedWatermarkLanguage.ZH_TW -> districtTw
            ResolvedWatermarkLanguage.EN -> districtEn
        }
    }

    class GeoDatabase(
        val borders: List<BorderPolygon>,
        val places: List<PlaceEntry>,
    ) {
        private val byIsoAndGrid: Map<String, Map<Long, List<PlaceEntry>>>
        private val byIsoAll: Map<String, List<PlaceEntry>>
        private val globalGrid: Map<Long, List<PlaceEntry>>

        init {
            val isoAll = HashMap<String, MutableList<PlaceEntry>>(256)
            val isoGrid = HashMap<String, HashMap<Long, MutableList<PlaceEntry>>>(256)
            val gGrid = HashMap<Long, MutableList<PlaceEntry>>(4096)

            for (entry in places) {
                isoAll.getOrPut(entry.isoCode) { ArrayList() }.add(entry)
                val cellKey = gridKey(entry.latitude, entry.longitude)
                isoGrid.getOrPut(entry.isoCode) { HashMap() }
                    .getOrPut(cellKey) { ArrayList() }
                    .add(entry)
                gGrid.getOrPut(cellKey) { ArrayList() }.add(entry)
            }
            byIsoAll = isoAll
            byIsoAndGrid = isoGrid
            globalGrid = gGrid
        }

        /**
         * Layer 1: BBox-pruned ray-casting Point-in-Polygon.
         * If multiple polygons match (e.g. small SAR / enclave), prefers the smallest bbox area.
         */
        fun resolveIsoCode(latitude: Double, longitude: Double): String? {
            val latE5 = (latitude * 1e5).roundToInt()
            val lonE5 = (longitude * 1e5).roundToInt()

            var bestIso: String? = null
            var bestArea = Long.MAX_VALUE

            for (poly in borders) {
                if (latE5 < poly.minLatE5 || latE5 > poly.maxLatE5 ||
                    lonE5 < poly.minLonE5 || lonE5 > poly.maxLonE5
                ) {
                    continue
                }
                if (isPointInPolygon(latE5, lonE5, poly.latE5, poly.lonE5)) {
                    val area = poly.bboxArea
                    if (area < bestArea) {
                        bestArea = area
                        bestIso = poly.isoCode
                    }
                }
            }
            return bestIso
        }

        /**
         * Layer 2: Strictly scoped nearest-neighbor lookup within the Layer-1 ISO domain,
         * accelerated by 1-degree spatial grid bucketing (< 5ms).
         */
        fun lookup(
            latitude: Double,
            longitude: Double,
            granularity: LocationGranularity,
            language: ResolvedWatermarkLanguage,
        ): String {
            if (places.isEmpty()) return ""
            val iso = resolveIsoCode(latitude, longitude)
            val best = if (iso != null) {
                findNearestInIso(iso, latitude, longitude)
            } else {
                findNearestInGrid(globalGrid, latitude, longitude, radiusCells = 1, maxKm = MAX_OFFSHORE_MATCH_KM)
            } ?: return ""

            return formatPlace(best, granularity, language)
        }

        private fun findNearestInIso(iso: String, lat: Double, lon: Double): PlaceEntry? {
            val grid = byIsoAndGrid[iso] ?: return null
            // Fast path: 3x3 neighboring 1-degree cells (~110km radius)
            findNearestInGrid(grid, lat, lon, radiusCells = 1, maxKm = MAX_DOMESTIC_MATCH_KM)?.let { return it }
            // Expanded path: 5x5 cells for sparse areas
            findNearestInGrid(grid, lat, lon, radiusCells = 2, maxKm = MAX_DOMESTIC_MATCH_KM)?.let { return it }
            // Final fallback within same ISO (for tiny islands / sparse regions)
            val allInIso = byIsoAll[iso] ?: return null
            var best: PlaceEntry? = null
            var bestDist = Double.MAX_VALUE
            for (entry in allInIso) {
                val d = haversineKm(lat, lon, entry.latitude, entry.longitude)
                if (d < bestDist && d <= MAX_DOMESTIC_MATCH_KM) {
                    bestDist = d
                    best = entry
                }
            }
            return best
        }

        private fun findNearestInGrid(
            grid: Map<Long, List<PlaceEntry>>,
            lat: Double,
            lon: Double,
            radiusCells: Int,
            maxKm: Double,
        ): PlaceEntry? {
            val baseLat = floor(lat).toInt()
            val baseLon = floor(lon).toInt()
            var best: PlaceEntry? = null
            var bestDist = Double.MAX_VALUE

            for (dLat in -radiusCells..radiusCells) {
                for (dLon in -radiusCells..radiusCells) {
                    val bucket = grid[packGridKey(baseLat + dLat, baseLon + dLon)] ?: continue
                    for (entry in bucket) {
                        val d = haversineKm(lat, lon, entry.latitude, entry.longitude)
                        if (d < bestDist && d <= maxKm) {
                            bestDist = d
                            best = entry
                        }
                    }
                }
            }
            return best
        }
    }

    @Volatile
    private var cachedDb: GeoDatabase? = null

    fun lookup(
        context: Context,
        latitude: Double,
        longitude: Double,
        granularity: LocationGranularity,
        language: ResolvedWatermarkLanguage,
    ): String {
        val db = getOrLoadDatabase(context) ?: return ""
        return db.lookup(latitude, longitude, granularity, language)
    }

    internal fun formatPlace(
        entry: PlaceEntry,
        granularity: LocationGranularity,
        language: ResolvedWatermarkLanguage,
    ): String {
        val city = entry.cityFor(language).trim()
        val district = entry.districtFor(language).trim()
        if (city.isBlank()) return district

        return when (granularity) {
            LocationGranularity.CITY -> city
            LocationGranularity.CITY_DISTRICT,
            LocationGranularity.DETAILED -> {
                val dropUntranslatedDistrict = language != ResolvedWatermarkLanguage.EN &&
                    containsCjk(city) &&
                    !containsCjk(district)
                if (district.isBlank() ||
                    district.equals(city, ignoreCase = true) ||
                    dropUntranslatedDistrict
                ) {
                    city
                } else if (language == ResolvedWatermarkLanguage.EN) {
                    "$district, $city"
                } else {
                    "$city · $district"
                }
            }
        }
    }

    internal fun containsCjk(text: String): Boolean {
        return text.any { ch ->
            ch in '\u4E00'..'\u9FFF' || ch in '\u3400'..'\u4DBF'
        }
    }

    internal fun loadDatabase(
        bordersGzStream: InputStream,
        placesGzStream: InputStream,
    ): GeoDatabase {
        val borders = parseBordersGz(bordersGzStream)
        val places = parsePlacesGz(placesGzStream)
        return GeoDatabase(borders = borders, places = places)
    }

    private fun getOrLoadDatabase(context: Context): GeoDatabase? {
        cachedDb?.let { return it }
        synchronized(this) {
            cachedDb?.let { return it }
            val loaded = runCatching {
                context.assets.open(BORDERS_ASSET).use { bStream ->
                    context.assets.open(PLACES_ASSET).use { pStream ->
                        loadDatabase(bStream, pStream)
                    }
                }
            }.getOrNull()
            cachedDb = loaded
            return loaded
        }
    }

    internal fun parseBordersGz(rawGzStream: InputStream): List<BorderPolygon> {
        DataInputStream(BufferedInputStream(GZIPInputStream(rawGzStream))).use { dis ->
            val m0 = dis.readByte().toInt().toChar()
            val m1 = dis.readByte().toInt().toChar()
            val m2 = dis.readByte().toInt().toChar()
            val m3 = dis.readByte().toInt().toChar()
            if (m0 != 'V' || m1 != 'G' || m2 != 'E' || m3 != 'O') {
                return emptyList()
            }
            val version = dis.readUnsignedByte()
            if (version != 1) return emptyList()

            val count = dis.readUnsignedShort()
            val result = ArrayList<BorderPolygon>(count)
            val isoBuf = ByteArray(2)

            for (i in 0 until count) {
                dis.readFully(isoBuf)
                val iso = String(isoBuf, Charsets.US_ASCII)
                val minLat = dis.readInt()
                val maxLat = dis.readInt()
                val minLon = dis.readInt()
                val maxLon = dis.readInt()
                val numPts = dis.readUnsignedShort()

                val lats = IntArray(numPts)
                val lons = IntArray(numPts)
                var curLat = dis.readInt()
                var curLon = dis.readInt()
                lats[0] = curLat
                lons[0] = curLon

                for (p in 1 until numPts) {
                    curLat += readZigZagVarint(dis)
                    curLon += readZigZagVarint(dis)
                    lats[p] = curLat
                    lons[p] = curLon
                }

                result.add(
                    BorderPolygon(
                        isoCode = iso,
                        minLatE5 = minLat,
                        maxLatE5 = maxLat,
                        minLonE5 = minLon,
                        maxLonE5 = maxLon,
                        latE5 = lats,
                        lonE5 = lons,
                    )
                )
            }
            return result
        }
    }

    internal fun parsePlacesGz(rawGzStream: InputStream): List<PlaceEntry> {
        val result = ArrayList<PlaceEntry>(32768)
        BufferedReader(InputStreamReader(GZIPInputStream(rawGzStream), Charsets.UTF_8)).useLines { lines ->
            lines.forEach { raw ->
                if (raw.isEmpty()) return@forEach
                val cols = raw.split('\t')
                if (cols.size < 9) return@forEach
                val iso = cols[0]
                val lat = cols[1].toDoubleOrNull() ?: return@forEach
                val lon = cols[2].toDoubleOrNull() ?: return@forEach
                val cityEn = cols[3]
                val cityCn = cols[4].ifEmpty { cityEn }
                val cityTw = cols[5].ifEmpty { cityCn }
                val distEn = cols[6]
                val distCn = cols[7].ifEmpty { distEn }
                val distTw = cols[8].ifEmpty { distCn }
                result.add(
                    PlaceEntry(
                        isoCode = iso,
                        latitude = lat,
                        longitude = lon,
                        cityCn = cityCn,
                        cityTw = cityTw,
                        cityEn = cityEn,
                        districtCn = distCn,
                        districtTw = distTw,
                        districtEn = distEn,
                    )
                )
            }
        }
        return result
    }

    private fun readZigZagVarint(dis: DataInputStream): Int {
        var shift = 0
        var u = 0
        while (shift < 35) {
            val b = dis.readUnsignedByte()
            u = u or ((b and 0x7F) shl shift)
            if ((b and 0x80) == 0) break
            shift += 7
        }
        return (u ushr 1) xor -(u and 1)
    }

    private fun isPointInPolygon(
        latE5: Int,
        lonE5: Int,
        polyLatE5: IntArray,
        polyLonE5: IntArray,
    ): Boolean {
        var inside = false
        val n = polyLatE5.size
        var j = n - 1
        for (i in 0 until n) {
            val yi = polyLatE5[i]
            val xi = polyLonE5[i]
            val yj = polyLatE5[j]
            val xj = polyLonE5[j]
            val intersects = ((yi > latE5) != (yj > latE5)) &&
                (lonE5.toDouble() < (xj - xi).toDouble() * (latE5 - yi).toDouble() / (yj - yi).toDouble() + xi.toDouble())
            if (intersects) {
                inside = !inside
            }
            j = i
        }
        return inside
    }

    private fun gridKey(lat: Double, lon: Double): Long =
        packGridKey(floor(lat).toInt(), floor(lon).toInt())

    private fun packGridKey(latCell: Int, lonCell: Int): Long =
        (latCell.toLong() shl 32) or (lonCell.toLong() and 0xFFFFFFFFL)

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
