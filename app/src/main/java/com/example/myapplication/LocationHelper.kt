package com.example.myapplication

import android.location.Location
import android.os.SystemClock
import android.util.Log
import okhttp3.ConnectionSpec
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.math.cos

/**
 * Shared location parsing, distance, and online geocoding (Nominatim) utilities,
 * plus unified arrival evaluation logic used by service, watchdog, and geofence receiver.
 */
object LocationHelper {
    private const val TAG = "LocationHelper"
    private const val MAX_FIX_AGE_NANOS = 30_000_000_000L // 30 seconds
    private val mapHttp = OkHttpClient.Builder()
        .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
        .callTimeout(4, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /**
     * Computes straight-line distance in meters between two WGS84 coordinates.
     */
    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val results = FloatArray(1)
        Location.distanceBetween(lat1, lon1, lat2, lon2, results)
        return results[0]
    }

    fun formatDistance(meters: Float): String = if (meters < 1000f) {
        "${meters.toInt()} m"
    } else {
        String.format(java.util.Locale.US, "%.1f km", meters / 1000f)
    }

    fun fixElapsedMillis(location: Location): Long =
        if (location.elapsedRealtimeNanos > 0L) location.elapsedRealtimeNanos / 1_000_000L
        else SystemClock.elapsedRealtime() - (System.currentTimeMillis() - location.time)

    /**
     * Checks whether a location fix is recent enough for live arrival evaluation.
     */
    fun isLocationFresh(location: Location, maxAgeMillis: Long = 30_000L): Boolean {
        val ageNanos = SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos
        // elapsedRealtimeNanos can be 0 on synthetic/mock locations in tests; fall back to wall time if so
        if (location.elapsedRealtimeNanos == 0L) {
            val wallAge = System.currentTimeMillis() - location.time
            return wallAge in -5_000L..maxAgeMillis
        }
        return ageNanos in -5_000_000_000L..(maxAgeMillis * 1_000_000L)
    }

    /**
     * Checks whether a location reports a valid positive horizontal accuracy within [maxAccuracyMeters].
     */
    fun hasValidAccuracy(location: Location, maxAccuracyMeters: Float): Boolean {
        return location.hasAccuracy() && location.accuracy > 0f && location.accuracy <= maxAccuracyMeters
    }

    /**
     * Checks both freshness and horizontal accuracy bounds for a location fix.
     */
    fun isLocationUsable(
        location: Location,
        maxAgeMillis: Long = 30_000L,
        maxAccuracyMeters: Float = 250f
    ): Boolean {
        return isLocationFresh(location, maxAgeMillis) && hasValidAccuracy(location, maxAccuracyMeters)
    }

    /**
     * Parses direct coordinates (`12.56489, 80.12295`), `geo:lat,lon`, or Google Maps URLs
     * (including shortened `maps.app.goo.gl` / `goo.gl/maps` links when run off the main thread).
     */
    fun parseCoordinatesOrMapsLink(rawInput: String, resolveShortLinks: Boolean = true): PlaceResult? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null

        // 1. Direct "lat, lon" or "lat lon"
        extractDirectLatLon(trimmed)?.let { (lat, lon) ->
            return PlaceResult(
                name = "Pinned Location (${formatCoord(lat)}, ${formatCoord(lon)})",
                address = "Exact GPS Coordinates: ${formatCoord(lat)}, ${formatCoord(lon)}",
                latitude = lat,
                longitude = lon
            )
        }

        // 2. If it's a shortened Google Maps URL, follow redirects first
        var urlToParse = trimmed
        if (resolveShortLinks &&
            (trimmed.contains("maps.app.goo.gl", ignoreCase = true) ||
             trimmed.contains("goo.gl/maps", ignoreCase = true))
        ) {
            resolveRedirectUrl(trimmed)?.let { resolved ->
                urlToParse = resolved
            }
        }

        // 3. Extract coordinates from Google Maps / geo: URLs
        extractCoordinatesFromUrl(urlToParse)?.let { (lat, lon) ->
            val label = extractLabelFromMapsUrl(urlToParse)
                ?: "Maps Pin (${formatCoord(lat)}, ${formatCoord(lon)})"
            return PlaceResult(
                name = label,
                address = "From Map Pin: ${formatCoord(lat)}, ${formatCoord(lon)}",
                latitude = lat,
                longitude = lon
            )
        }

        return null
    }

    internal fun extractDirectLatLon(input: String): Pair<Double, Double>? {
        val match = Regex("""^\s*(-?\d{1,2}(?:\.\d+)?)\s*[,;\s]\s*(-?\d{1,3}(?:\.\d+)?)\s*$""")
            .find(input) ?: return null
        val lat = match.groupValues[1].toDoubleOrNull() ?: return null
        val lon = match.groupValues[2].toDoubleOrNull() ?: return null
        return if (isValidLatLon(lat, lon)) lat to lon else null
    }

    internal fun extractCoordinatesFromUrl(url: String): Pair<Double, Double>? {
        // Google Maps exact pin format: !3d<lat>!4d<lon> (prefer over @viewport center)
        val dataPinRegex = Regex("""!3d(-?\d{1,2}\.\d+)!4d(-?\d{1,3}\.\d+)""")
        dataPinRegex.findAll(url).lastOrNull()?.let { match ->
            val lat = match.groupValues[1].toDoubleOrNull()
            val lon = match.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null && isValidLatLon(lat, lon)) {
                return lat to lon
            }
        }

        // Query parameters: ?q=lat,lon or query=lat,lon or ll=lat,lon or center=lat,lon or geo:lat,lon
        val paramRegex = Regex("""(?:[?&](?:q|query|ll|center|destination)=|geo:)(?:loc:)?(-?\d{1,2}\.\d+)(?:%2[Cc]|[,+\s])+(-?\d{1,3}\.\d+)""")
        paramRegex.find(url)?.let { match ->
            val lat = match.groupValues[1].toDoubleOrNull()
            val lon = match.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null && isValidLatLon(lat, lon)) {
                return lat to lon
            }
        }

        // Google Maps viewport center format: @lat,lon
        val atRegex = Regex("""@(-?\d{1,2}\.\d+),(-?\d{1,3}\.\d+)""")
        atRegex.find(url)?.let { match ->
            val lat = match.groupValues[1].toDoubleOrNull()
            val lon = match.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null && isValidLatLon(lat, lon)) {
                return lat to lon
            }
        }

        return null
    }

    private fun extractLabelFromMapsUrl(url: String): String? {
        val placeMatch = Regex("""/maps/place/([^/@?]+)""").find(url)
        val raw = placeMatch?.groupValues?.getOrNull(1) ?: return null
        return try {
            java.net.URLDecoder.decode(raw.replace('+', ' '), "UTF-8")
                .trim()
                .takeIf { it.isNotEmpty() && extractDirectLatLon(it) == null }
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveRedirectUrl(shortUrl: String): String? {
        var current = (if (shortUrl.contains("://")) shortUrl else "https://$shortUrl").toHttpUrlOrNull() ?: return null
        return try {
            repeat(5) {
                if (!isTrustedMapsUrl(current)) return null
                val next = mapHttp.newCall(Request.Builder().url(current).build()).execute().use { response ->
                    if (!response.isRedirect) null else response.header("Location")
                }
                current = current.resolve(next ?: return current.toString()) ?: return null
                if (!isTrustedMapsUrl(current)) return null
                if (extractCoordinatesFromUrl(current.toString()) != null) return current.toString()
            }
            null
        } catch (_: java.io.IOException) {
            Log.w(TAG, "Failed to resolve short Maps URL")
            null
        }
    }

    private fun isTrustedMapsUrl(url: okhttp3.HttpUrl): Boolean {
        if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()) return false
        return when (url.host) {
            "maps.app.goo.gl" -> true
            "goo.gl", "www.google.com", "www.google.co.in" ->
                url.encodedPath == "/maps" || url.encodedPath.startsWith("/maps/")
            "maps.google.com", "maps.google.co.in" -> true
            else -> false
        }
    }

    private fun getNominatimJson(url: String): String? {
        val request = Request.Builder().url(url)
            .header("User-Agent", "ArriveSafe-Android/1.0")
            .header("Accept-Language", "en")
            .build()
        return mapHttp.newCall(request).execute().use { response ->
            if (response.isSuccessful) response.body?.string() else null
        }
    }

    fun isValidLatLon(lat: Double, lon: Double): Boolean {
        return lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)
    }

    fun formatCoord(value: Double): String = String.format(java.util.Locale.US, "%.6f", value)

    internal fun needsPinName(label: String): Boolean {
        val name = label.trim()
        if (name.isEmpty() || name.equals("Pinned Location", ignoreCase = true)) return true
        val unwrapped = Regex("""^(?:Pinned Location|Maps Pin)\s*\((.+)\)$""", RegexOption.IGNORE_CASE)
            .matchEntire(name)?.groupValues?.get(1) ?: name
        return extractDirectLatLon(unwrapped) != null
    }

    fun directionsUrl(lat: Double, lon: Double, originLat: Double? = null, originLon: Double? = null): String? {
        if (!isValidLatLon(lat, lon)) return null
        val origin = if (originLat != null && originLon != null && isValidLatLon(originLat, originLon)) {
            "&origin=${formatCoord(originLat)}%2C${formatCoord(originLon)}"
        } else ""
        return "https://www.google.com/maps/dir/?api=1&destination=${formatCoord(lat)}%2C${formatCoord(lon)}$origin"
    }

    /**
     * Builds an OSRM demo-server route query between two WGS84 points.
     * OSRM expects `{longitude},{latitude}` pairs separated by `;`.
     */
    internal fun buildOsrmRouteUrl(originLat: Double, originLon: Double, destLat: Double, destLon: Double): String {
        val origin = "${formatCoord(originLon)},${formatCoord(originLat)}"
        val dest = "${formatCoord(destLon)},${formatCoord(destLat)}"
        return "https://router.project-osrm.org/route/v1/driving/$origin;$dest?overview=false"
    }

    /**
     * Parses the fastest route's total distance (meters) from an OSRM JSON response.
     */
    internal fun parseOsrmRouteDistance(body: String): Float? {
        return try {
            val json = JSONObject(body)
            if (json.optString("code") != "Ok") return null
            val routes = json.optJSONArray("routes") ?: return null
            if (routes.length() <= 0) return null
            val distance = routes.getJSONObject(0).optDouble("distance", -1.0)
            if (distance < 0) null else distance.toFloat()
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Fetches the driving distance (meters) between two WGS84 points via the
     * public OSRM demo server. Returns null on any failure.
     */
    fun roadDistanceMeters(originLat: Double, originLon: Double, destLat: Double, destLon: Double): Float? {
        if (!isValidLatLon(originLat, originLon) || !isValidLatLon(destLat, destLon)) return null
        val url = buildOsrmRouteUrl(originLat, originLon, destLat, destLon)
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "ArriveSafe-Android/1.0")
            .build()
        return try {
            val body = mapHttp.newCall(request).execute().use { response ->
                if (!response.isSuccessful) null else response.body?.string()
            } ?: return null
            parseOsrmRouteDistance(body)
        } catch (_: Exception) {
            null
        }
    }

    private val kumudamBlock = Regex("""\b(kumudh?am)\s+(?:block|black)\b""", RegexOption.IGNORE_CASE)

    internal fun normalizePlaceSearch(text: String): String = kumudamBlock.replace(text, "Kumudam Block")

    // OSM building way 303615097. Require matching address evidence too:
    // the campus contains several different academic blocks.
    internal fun buildingLabel(lat: Double, lon: Double, name: String, address: String): String {
        if (lat !in 12.8430964..12.8442566 || lon !in 80.1529352..80.1540912) return name
        if (!Regex("""(?i)(?:VIT )?ACADEMIC BLOCK(?: 1)?(?:, (?:Chengalpattu|Melakottaiyur))?""")
                .matches(name.trim())) return name
        if (!Regex("""(?i)\b(?:VIT|Vellore Institute of Technology)\b""").containsMatchIn(address)) return name
        return "ACADEMIC BLOCK 1, VIT CHENNAI"
    }

    internal fun isNamedBlock(text: String): Boolean =
        Regex("""\bblock\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)

    /**
     * Queries OpenStreetMap Nominatim for accurate POI / building / street coordinates.
     * Biases results toward [biasLat]/[biasLon] when provided, computes suggested radius
     * from area bounding boxes, and falls back by stripping trailing generic words if empty.
     */
    fun searchNominatim(
        query: String,
        biasLat: Double? = null,
        biasLon: Double? = null,
        limit: Int = 5
    ): List<PlaceResult> {
        val primary = queryNominatimOnce(query, biasLat, biasLon, limit)
        if (primary.isNotEmpty()) return primary

        val stripped = query.trim().replace(
            Regex("""\s+(?:college|university|campus|institute|school|office|building|tower|area)$""", RegexOption.IGNORE_CASE),
            ""
        ).trim()
        if (stripped.length >= 3 && !stripped.equals(query.trim(), ignoreCase = true)) {
            return queryNominatimOnce(stripped, biasLat, biasLon, limit)
        }
        return emptyList()
    }

    private fun queryNominatimOnce(
        query: String,
        biasLat: Double?,
        biasLon: Double?,
        limit: Int
    ): List<PlaceResult> {
        return try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val viewboxParam = if (biasLat != null && biasLon != null) {
                val deltaLon = (0.35 / cos(Math.toRadians(biasLat)).coerceAtLeast(0.2))
                val deltaLat = 0.35
                val left = biasLon - deltaLon
                val right = biasLon + deltaLon
                val top = biasLat + deltaLat
                val bottom = biasLat - deltaLat
                "&viewbox=$left,$top,$right,$bottom"
            } else {
                ""
            }
            val urlStr = "https://nominatim.openstreetmap.org/search?format=jsonv2&addressdetails=1&limit=$limit&q=$encoded$viewboxParam"
            val body = getNominatimJson(urlStr) ?: return emptyList()

            val jsonArray = JSONArray(body)
            val results = mutableListOf<PlaceResult>()
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                val lat = obj.optString("lat").toDoubleOrNull() ?: continue
                val lon = obj.optString("lon").toDoubleOrNull() ?: continue
                val displayName = obj.optString("display_name")
                val shortName = obj.optString("name").ifEmpty {
                    displayName.split(",").take(2).joinToString(",").trim()
                }.ifEmpty { "Destination" }
                val type = obj.optString("type").lowercase(java.util.Locale.US)
                val category = obj.optString("category").lowercase(java.util.Locale.US)
                val suggestedRad = computeSuggestedAreaRadius(obj.optJSONArray("boundingbox"), category, type)

                results.add(
                    PlaceResult(
                        name = PlaceNames.fromOsm(obj, shortName),
                        address = displayName,
                        latitude = lat,
                        longitude = lon,
                        isApproximateArea = obj.optString("addresstype") in setOf(
                            "country", "state", "province", "county", "city", "town", "village",
                            "municipality", "suburb", "neighbourhood", "district", "region"
                        ),
                        suggestedRadiusMeters = suggestedRad
                    )
                )
            }
            results
        } catch (e: Exception) {
            Log.w(TAG, "Nominatim search failed")
            emptyList()
        }
    }

    private fun computeSuggestedAreaRadius(bbox: JSONArray?, category: String, type: String): Int? {
        val isAreaOrCampus = category == "place" ||
            type in setOf("university", "college", "school", "campus", "quarter", "suburb", "neighbourhood", "village", "town", "city", "industrial", "park")
        if (!isAreaOrCampus || bbox == null || bbox.length() < 4) return null

        val south = bbox.optString(0).toDoubleOrNull() ?: return null
        val north = bbox.optString(1).toDoubleOrNull() ?: return null
        val west = bbox.optString(2).toDoubleOrNull() ?: return null
        val east = bbox.optString(3).toDoubleOrNull() ?: return null

        val heightMeters = distanceMeters(south, (west + east) / 2.0, north, (west + east) / 2.0)
        val widthMeters = distanceMeters((south + north) / 2.0, west, (south + north) / 2.0, east)
        val halfSpan = (maxOf(heightMeters, widthMeters) / 2f).toInt()
        return if (halfSpan >= 250) halfSpan.coerceIn(350, 1500) else null
    }

    /**
     * Reverse-geocodes exact coordinates via Nominatim as a fallback when Android Geocoder fails.
     */
    fun reverseGeocodeNominatim(
        lat: Double,
        lon: Double,
        requireStreetOrBuilding: Boolean = false
    ): Pair<String, String>? {
        return try {
            val urlStr = "https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=$lat&lon=$lon&zoom=18&addressdetails=1"
            val body = getNominatimJson(urlStr) ?: return null

            val obj = JSONObject(body)
            // Reverse lookup returns the nearest indexed feature, which may just be an area.
            if (requireStreetOrBuilding && obj.optInt("place_rank") < 26) return null
            val displayName = obj.optString("display_name")
            val name = obj.optString("name").ifEmpty {
                displayName.split(",").take(2).joinToString(",").trim()
            }
            if (name.isNotEmpty()) PlaceNames.fromOsm(obj, name) to displayName else null
        } catch (e: Exception) {
            Log.w(TAG, "Nominatim reverse lookup failed")
            null
        }
    }
}

/**
 * Pure-Kotlin filtering helpers for rejecting coarse cell-tower jumps and implausible location spikes.
 */
object LocationAccuracyFilter {
    const val MAX_LIVE_TRACKING_ACCURACY_METERS = 250f
    const val MAX_QUICK_LOCK_ACCURACY_METERS = 150f
    const val TARGET_HIGH_PRECISION_METERS = 25f
    private const val MAX_PLAUSIBLE_SPEED_MPS = 120f // ~432 km/h

    /**
     * Detects transient cell/Wi-Fi teleport spikes by checking implied speed between consecutive fixes.
     * High-precision GPS fixes (<= 25m) are trusted even after a coarse recovery jump.
     */
    fun isImplausibleJump(
        distanceMeters: Float,
        elapsedMillis: Long,
        candidateAccuracyMeters: Float?,
        previousAccuracyMeters: Float?
    ): Boolean {
        if (elapsedMillis !in 500L..30_000L) return false
        val speedMps = distanceMeters / (elapsedMillis / 1000f)
        if (speedMps <= MAX_PLAUSIBLE_SPEED_MPS) return false
        val candAcc = candidateAccuracyMeters ?: Float.MAX_VALUE
        if (candAcc <= TARGET_HIGH_PRECISION_METERS) return false
        val prevAcc = previousAccuracyMeters ?: Float.MAX_VALUE
        return candAcc > 35f || candAcc > prevAcc * 1.5f
    }

    /**
     * Returns true if [candidateAccuracy] is strictly better (or comparably accurate and newer)
     * than [currentBestAccuracy].
     */
    fun isBetterFix(
        currentBestAccuracy: Float?,
        currentBestTimeMs: Long,
        candidateAccuracy: Float?,
        candidateTimeMs: Long
    ): Boolean {
        if (candidateAccuracy == null || candidateAccuracy <= 0f) return false
        if (currentBestAccuracy == null || currentBestAccuracy <= 0f) return true
        if (candidateAccuracy < currentBestAccuracy) return true
        val isSimilarAccuracy = candidateAccuracy <= currentBestAccuracy * 1.15f
        val isMuchNewer = candidateTimeMs - currentBestTimeMs >= 2_000L
        return isSimilarAccuracy && isMuchNewer
    }
}

/**
 * Requires consecutive accurate fixes inside the arrival zone so a single noisy GPS/Wi-Fi bounce
 * never triggers a false arrival SMS, while still allowing immediate trigger for ultra-tight GPS locks.
 */
class ArrivalConfirmationTracker(private val requiredConsecutiveFixes: Int = 2) {
    private var consecutiveInsideCount = 0

    fun reset() {
        consecutiveInsideCount = 0
    }

    fun recordAndShouldTrigger(
        eval: ArrivalEvaluator.EvaluationResult,
        locationAccuracyMeters: Float?
    ): Boolean {
        if (!eval.isAccuracySufficient) {
            return false
        }
        if (!eval.isWithinArrivalZone) {
            consecutiveInsideCount = 0
            return false
        }
        if (!eval.shouldTrigger) {
            consecutiveInsideCount = 0
            return false
        }

        consecutiveInsideCount++
        return ArrivalEvaluator.canConfirmWithSingleFix(eval, locationAccuracyMeters) ||
            consecutiveInsideCount >= requiredConsecutiveFixes
    }
}

/**
 * Unified arrival evaluation shared across ArrivalService, ArrivalWatchdogReceiver,
 * and GeofenceBroadcastReceiver so all components enforce identical precision and arming rules.
 */
object ArrivalEvaluator {

    data class EvaluationResult(
        val distanceMeters: Float,
        val effectiveRadius: Float,
        val isAccuracySufficient: Boolean,
        val wasOutside: Boolean,
        val isWithinArrivalZone: Boolean,
        val shouldTrigger: Boolean
    )

    fun canConfirmWithSingleFix(eval: EvaluationResult, accuracyMeters: Float?): Boolean =
        eval.shouldTrigger && accuracyMeters != null && accuracyMeters in 0.1f..20f &&
            eval.distanceMeters <= eval.effectiveRadius * 0.75f

    fun evaluate(
        distanceMeters: Float,
        locationAccuracyMeters: Float?,
        targetRadius: Float,
        previousWasOutside: Boolean,
        notifyIfAlreadyThere: Boolean
    ): EvaluationResult {
        val effectiveRadius = maxOf(targetRadius, 150f)
        val isDoorstep = effectiveRadius == 150f
        val maxAllowedAccuracy = effectiveRadius.coerceIn(200f, 250f)
        val isAccuracySufficient = locationAccuracyMeters != null &&
                locationAccuracyMeters > 0f &&
                locationAccuracyMeters <= maxAllowedAccuracy

        // Broad fixes can still confirm Doorstep if their estimated error stays inside the zone.
        val accuracyMargin = if (isDoorstep && locationAccuracyMeters != null && locationAccuracyMeters > 50f) {
            locationAccuracyMeters
        } else 0f
        val updatedWasOutside = if (isAccuracySufficient && distanceMeters - accuracyMargin > effectiveRadius) {
            true
        } else {
            previousWasOutside
        }

        val isWithinArrivalZone = isAccuracySufficient && distanceMeters + accuracyMargin <= effectiveRadius
        val shouldTrigger = isWithinArrivalZone && (updatedWasOutside || notifyIfAlreadyThere)

        return EvaluationResult(
            distanceMeters = distanceMeters,
            effectiveRadius = effectiveRadius,
            isAccuracySufficient = isAccuracySufficient,
            wasOutside = updatedWasOutside,
            isWithinArrivalZone = isWithinArrivalZone,
            shouldTrigger = shouldTrigger
        )
    }
}
