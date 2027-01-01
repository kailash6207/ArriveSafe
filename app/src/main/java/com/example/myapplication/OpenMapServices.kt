package com.example.myapplication

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.Locale

internal enum class RouteMode(val label: String, val serverPath: String, val profile: String) {
    Drive("Drive", "routed-car", "driving"),
    Cycle("Cycle", "routed-bike", "cycling"),
    Walk("Walk", "routed-foot", "walking")
}

internal data class MapPoint(val latitude: Double, val longitude: Double)

internal data class MapRoute(val distanceMeters: Double, val durationSeconds: Double, val path: List<MapPoint>) {
    fun leafletPath(): String = JSONArray().apply {
        path.forEach { put(JSONArray().put(it.latitude).put(it.longitude)) }
    }.toString()
}

internal sealed interface RoutePreview {
    data class Found(val route: MapRoute) : RoutePreview
    data class Unavailable(val message: String) : RoutePreview
}

internal object OpenMapServices {
    private val areaTypes = setOf(
        "city", "town", "village", "hamlet", "district", "suburb", "neighbourhood",
        "locality", "county", "state", "country"
    )
    private const val ROUTE_REQUEST_INTERVAL_MS = 6_100L
    private val routeRequests = Mutex()
    private var lastRouteRequest = -ROUTE_REQUEST_INTERVAL_MS

    fun searchPhoton(query: String, biasLat: Double?, biasLon: Double?, limit: Int): List<PlaceResult> {
        val origin = BuildConfig.PHOTON_URL.ifEmpty { return emptyList() }
        val url = "$origin/api/".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("limit", limit.toString())
        if (biasLat != null && biasLon != null && LocationHelper.isValidLatLon(biasLat, biasLon)) {
            url.addQueryParameter("lat", String.format(Locale.US, "%.2f", biasLat))
                .addQueryParameter("lon", String.format(Locale.US, "%.2f", biasLon))
        }
        return try {
            LocationHelper.getMapJson(url.build().toString())?.let(::parsePhotonResults).orEmpty()
        } catch (_: IOException) {
            Log.w("OpenMapServices", "Photon search unavailable")
            emptyList()
        } catch (_: JSONException) {
            emptyList()
        }
    }

    private data class PhotonFeature(val data: JSONObject, val point: MapPoint) {
        val city = data.optString("city")
        val state = data.optString("state")
        val country = data.optString("country")
        val road = data.optString("street")
        val street = listOf(road, data.optString("housenumber")).filter { it.isNotBlank() }.joinToString(" ")
        val name = data.optString("name")
        val osmKey = data.optString("osm_key")
        val osmValue = data.optString("osm_value")
        val addressParts = listOf(street, data.optString("district"), city, state, data.optString("postcode"), country)
            .filter { it.isNotBlank() }
        val address = addressParts.distinctBy { it.lowercase() }.joinToString(", ")

        fun containsInExtent(location: MapPoint): Boolean {
            val bounds = data.optJSONArray("extent") ?: return false
            return location.longitude in bounds.optDouble(0)..bounds.optDouble(2) &&
                location.latitude in bounds.optDouble(3)..bounds.optDouble(1)
        }
    }

    private fun photonFeatures(json: String): List<PhotonFeature> {
        val features = JSONObject(json).optJSONArray("features") ?: return emptyList()
        return (0 until features.length()).mapNotNull { index ->
            val feature = features.optJSONObject(index) ?: return@mapNotNull null
            val geometry = feature.optJSONObject("geometry") ?: return@mapNotNull null
            if (geometry.optString("type") != "Point") return@mapNotNull null
            val point = geometry.optJSONArray("coordinates")?.toMapPoint() ?: return@mapNotNull null
            PhotonFeature(feature.optJSONObject("properties") ?: return@mapNotNull null, point)
        }
    }

    internal fun parsePhotonResults(json: String): List<PlaceResult> =
        photonFeatures(json).mapNotNull { feature ->
            val data = feature.data
            val name = feature.name.ifBlank { feature.street.ifBlank { feature.city } }
            if (name.isBlank()) return@mapNotNull null
            val type = data.optString("type")
            val extent = data.optJSONArray("extent")
            // Photon bounds are west, north, east, south; the shared radius logic expects south, north, west, east.
            val bbox = extent?.takeIf { it.length() >= 4 }?.let {
                JSONArray().put(it.get(3)).put(it.get(1)).put(it.get(0)).put(it.get(2))
            }
            PlaceResult(
                name = PlaceNames.label(name, feature.city, feature.state, feature.country),
                address = (listOf(name) + feature.addressParts).distinctBy { it.lowercase() }.joinToString(", "),
                latitude = feature.point.latitude,
                longitude = feature.point.longitude,
                isApproximateArea = type in areaTypes || (feature.osmKey == "place" && feature.osmValue in areaTypes),
                suggestedRadiusMeters = LocationHelper.computeSuggestedAreaRadius(bbox, feature.osmKey, feature.osmValue)
            )
        }

    fun reversePhoton(lat: Double, lon: Double): PinLabel? {
        val origin = BuildConfig.PHOTON_URL.ifEmpty { return null }
        val url = "$origin/reverse".toHttpUrl().newBuilder()
            .addQueryParameter("lat", LocationHelper.formatCoord(lat))
            .addQueryParameter("lon", LocationHelper.formatCoord(lon))
            .addQueryParameter("radius", "0.12")
            .addQueryParameter("limit", "10")
            .build()
        return try {
            val json = LocationHelper.getMapJson(url.toString()) ?: return null
            parsePhotonReverseLabel(json, MapPoint(lat, lon)) { point ->
                LocationHelper.distanceMeters(lat, lon, point.latitude, point.longitude)
            }
        } catch (_: IOException) {
            null
        } catch (_: JSONException) {
            null
        }
    }

    internal fun parsePhotonReverseLabel(
        json: String,
        pin: MapPoint,
        distanceToPin: (MapPoint) -> Float
    ): PinLabel? {
        val candidates = photonFeatures(json).mapNotNull { feature ->
            val distance = distanceToPin(feature.point)
            if (!distance.isFinite() || distance > 75f) return@mapNotNull null
            val namedSite = PlaceNames.isNamedOsmSite(feature.osmKey, feature.osmValue, feature.name, feature.road)
            val name = if (namedSite || feature.osmKey == "highway") feature.name else feature.road
            if (name.isBlank()) return@mapNotNull null
            feature to PinLabel(
                name = PlaceNames.label(name, feature.city, feature.state, feature.country),
                address = feature.address,
                kind = if (namedSite) PinLabelKind.Landmark else PinLabelKind.Address,
                featureId = PlaceNames.osmFeatureId(feature.data.optString("osm_type"), feature.data.optLong("osm_id")),
                distanceMeters = distance
            )
        }.sortedWith(compareBy<Pair<PhotonFeature, PinLabel>> { it.second.distanceMeters }
            .thenByDescending { it.second.kind })

        val (nearest, label) = candidates.firstOrNull() ?: return null
        // A dropped pin inside a named building cannot identify a tenant's floor.
        if (nearest.osmKey == "office" && nearest.data.optString("osm_type") == "N") {
            val building = candidates.firstOrNull { (feature, candidate) ->
                feature.osmKey == "building" && candidate.kind == PinLabelKind.Landmark &&
                    candidate.distanceMeters <= 25f && feature.containsInExtent(pin) && feature.containsInExtent(nearest.point)
            }
            if (building != null) return building.second
        }
        return label
    }

    suspend fun previewRoute(origin: MapPoint, destination: MapPoint, mode: RouteMode): RoutePreview =
        routeRequests.withLock {
            val routingOrigin = BuildConfig.ROUTING_URL.ifEmpty {
                return@withLock RoutePreview.Unavailable("Route previews aren’t configured for this build.")
            }
            // Space out user requests to the debug routing service.
            val remaining = lastRouteRequest + ROUTE_REQUEST_INTERVAL_MS - SystemClock.elapsedRealtime()
            if (remaining > 0) delay(remaining)
            lastRouteRequest = SystemClock.elapsedRealtime()
            withContext(Dispatchers.IO) {
                val points = listOf(origin, destination).joinToString(";") {
                    "${LocationHelper.formatCoord(it.longitude)},${LocationHelper.formatCoord(it.latitude)}"
                }
                val url = "$routingOrigin/${mode.serverPath}/route/v1/${mode.profile}/$points" +
                    "?overview=simplified&geometries=geojson&steps=false"
                try {
                    val json = LocationHelper.getMapJson(url, includeBadRequest = true)
                    val route = json?.let(::parseRoute)
                    when {
                        route != null -> RoutePreview.Found(route)
                        json != null -> RoutePreview.Unavailable("No route found for this pin and travel mode.")
                        else -> RoutePreview.Unavailable("Routing is unavailable. Try again in a moment.")
                    }
                } catch (_: IOException) {
                    RoutePreview.Unavailable("Could not reach the routing service. Check your connection and try again.")
                } catch (_: JSONException) {
                    RoutePreview.Unavailable("The routing service returned an unreadable response.")
                }
            }
        }

    internal fun parseRoute(json: String): MapRoute? {
        val response = JSONObject(json)
        if (response.optString("code") != "Ok") return null
        val route = response.optJSONArray("routes")?.optJSONObject(0) ?: return null
        val distance = route.optDouble("distance")
        val duration = route.optDouble("duration")
        if (!distance.isFinite() || distance < 0 || !duration.isFinite() || duration < 0) return null
        val geometry = route.optJSONObject("geometry") ?: return null
        if (geometry.optString("type") != "LineString") return null
        val coordinates = geometry.optJSONArray("coordinates") ?: return null
        if (coordinates.length() < 2) return null
        val path = (0 until coordinates.length()).map { index ->
            coordinates.optJSONArray(index)?.toMapPoint() ?: return null
        }
        return MapRoute(distance, duration, path)
    }

    private fun JSONArray.toMapPoint(): MapPoint? {
        val lon = optDouble(0)
        val lat = optDouble(1)
        return if (LocationHelper.isValidLatLon(lat, lon)) MapPoint(lat, lon) else null
    }
}
