package com.example.myapplication

import org.json.JSONArray
import org.json.JSONObject

internal enum class PinLabelKind { Area, Address, Landmark }

internal data class PinLabel(
    val name: String,
    val address: String,
    val kind: PinLabelKind,
    val featureId: String? = null,
    val distanceMeters: Float = Float.POSITIVE_INFINITY
)

internal object PlaceNames {
    fun label(name: String, city: String?, region: String?, country: String?, campus: String? = null): String {
        val parts = name.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
        fun add(value: String?) {
            val part = value?.trim()?.takeIf { it.isNotEmpty() } ?: return
            if (parts.none { it.equals(part, true) }) parts.add(part)
        }
        if (name.equals(country, true)) return name
        add(campus)
        add(city)
        if (parts.size < 2) add(region)
        if (parts.size < 3) add(country)
        return parts.joinToString(", ")
    }

    fun fromOsm(obj: JSONObject, fallback: String): String {
        val building = LocationHelper.buildingLabel(obj.optDouble("lat"), obj.optDouble("lon"), fallback, obj.optString("display_name"))
        if (building != fallback) return building
        val address = obj.optJSONObject("address") ?: return fallback
        fun field(vararg keys: String) = keys.firstNotNullOfOrNull {
            address.optString(it).takeIf { value -> value.isNotBlank() && value != "null" }
        }
        val kind = obj.optString("addresstype")
        if (kind == "country") return fallback
        val locality = if (kind in setOf("village", "town", "city", "municipality", "state")) null
            else field("village", "town", "city", "municipality")
        return label(fallback, locality,
            if (kind == "state") null else field("state", "province", "county"),
            field("country"), field("university", "college"))
    }

    private val namedSiteCategories = setOf(
        "amenity", "building", "tourism", "leisure", "historic", "shop", "office",
        "healthcare", "railway", "public_transport", "craft", "man_made", "information"
    )

    fun isNamedOsmSite(category: String, type: String, name: String, road: String): Boolean =
        name.isNotBlank() && !name.equals(road, true) &&
            (category in namedSiteCategories || (category == "highway" && type == "bus_stop"))

    fun osmFeatureId(type: String, id: Long): String? =
        type.firstOrNull()?.uppercaseChar()?.takeIf { it in "NWR" && id > 0 }?.let { "$it$id" }

    fun reverseOsmLabel(obj: JSONObject, distanceMeters: Float): PinLabel? {
        if (!distanceMeters.isFinite()) return null
        val fullAddress = obj.optString("display_name")
        val name = obj.optString("name")
        val category = obj.optString("category")
        val address = obj.optJSONObject("address")
        val road = address?.optString("road").orEmpty()
        val isNamedSite = isNamedOsmSite(category, obj.optString("type"), name, road)
        val featureId = osmFeatureId(obj.optString("osm_type"), obj.optLong("osm_id"))
        if (isNamedSite && distanceMeters <= 75f) {
            val shortName = obj.optJSONObject("namedetails")?.optString("short_name").orEmpty()
            return PinLabel(
                fromOsm(obj, shortName.ifBlank { name }), fullAddress.removePrefix("$name, "),
                PinLabelKind.Landmark, featureId, distanceMeters
            )
        }

        if (obj.optInt("place_rank") >= 26) {
            if (distanceMeters > 250f) return null
            // An address can identify the street, but never borrow the name of a more distant venue.
            val streetLabel = road.ifBlank {
                if (category == "highway") name else fullAddress.substringBefore(',').takeUnless { isNamedSite }.orEmpty()
            }
            if (streetLabel.isBlank()) return null
            return PinLabel(fromOsm(obj, streetLabel), fullAddress, PinLabelKind.Address, featureId, distanceMeters)
        }

        val area = name.ifBlank { fullAddress.substringBefore(',') }.trim()
        return area.takeIf { it.isNotEmpty() && !isNamedSite }
            ?.let { PinLabel(fromOsm(obj, it), fullAddress, PinLabelKind.Area, featureId, distanceMeters) }
    }

    fun words(text: String) = LocationHelper.normalizePlaceSearch(text).lowercase()
        .split(Regex("""[^\p{L}\p{M}\p{N}]+""")).filter { it.isNotEmpty() }

    fun matchesName(query: String, place: PlaceResult): Boolean {
        val terms = words(query)
        val name = words(place.name)
        return terms.isNotEmpty() && terms.all { term ->
            name.any { if (term.all(Char::isDigit)) it == term else it.startsWith(term) }
        }
    }

    fun mapMatches(
        query: String, places: List<PlaceResult>, center: MapPoint?,
        distance: (Double, Double, Double, Double) -> Float = LocationHelper::distanceMeters
    ): List<PlaceResult> {
        val unique = places.filter { LocationHelper.isValidLatLon(it.latitude, it.longitude) }
            .distinctBy { it.latitude to it.longitude }
        // Stable ranking uses distance to break ties between equally relevant names.
        val ordered = if (center == null) unique else unique.sortedBy {
            distance(center.latitude, center.longitude, it.latitude, it.longitude)
        }
        return rank(query, ordered).take(20)
    }

    fun rank(query: String, places: List<PlaceResult>): List<PlaceResult> {
        val terms = words(query)
        val areas = mutableSetOf<String>()
        return places.sortedWith(compareByDescending<PlaceResult> {
            words(it.name) == terms || words(it.name.substringBefore(',')) == terms
        }.thenByDescending { matchesName(query, it) }
            .thenByDescending { it.isSavedPlace }
            .thenByDescending { place ->
                val text = words("${place.name} ${place.address}")
                terms.count { it in text }
            }).filter {
                it.isSavedPlace || !it.isApproximateArea || areas.add(it.name.lowercase())
            }
    }
}

internal object PlaceMemory {
    private const val LIMIT = 100

    fun remember(previous: List<PlaceResult>, place: PlaceResult): List<PlaceResult> {
        if (!LocationHelper.isValidLatLon(place.latitude, place.longitude) ||
            LocationHelper.needsPinName(place.name) || place.name.startsWith("Current Location (")) return previous
        return (listOf(place) + previous).distinctBy { it.latitude to it.longitude }.take(LIMIT)
    }

    fun encode(places: List<PlaceResult>): String = JSONArray().apply {
        for (p in places) put(JSONObject().put("name", p.name).put("address", p.address)
            .put("lat", p.latitude).put("lon", p.longitude).put("area", p.isApproximateArea)
            .put("radius", p.suggestedRadiusMeters))
    }.toString()

    fun decode(raw: String?): List<PlaceResult> {
        val array = runCatching { JSONArray(raw ?: "[]") }.getOrNull() ?: return emptyList()
        return (0 until minOf(array.length(), LIMIT)).mapNotNull { i ->
            val obj = array.optJSONObject(i) ?: return@mapNotNull null
            val lat = obj.optDouble("lat")
            val lon = obj.optDouble("lon")
            val name = obj.optString("name")
            if (name.isBlank() || !LocationHelper.isValidLatLon(lat, lon)) return@mapNotNull null
            PlaceResult(name, obj.optString("address"), lat, lon, isApproximateArea = obj.optBoolean("area"),
                suggestedRadiusMeters = obj.optInt("radius").takeIf { it > 0 })
        }
    }
}
