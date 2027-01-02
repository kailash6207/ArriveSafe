package com.example.myapplication

internal data class MapPinResolution(
    val name: String,
    val address: String,
    val atInitialPin: Boolean,
    val preferredPlace: PlaceResult?
)

/** Decides which destination name and address belong to the pin at the current map position. */
internal object MapPinLogic {
    fun resolve(
        selectedLat: Double,
        selectedLon: Double,
        initialLat: Double,
        initialLon: Double,
        initialName: String,
        initialAddress: String,
        enteredName: String?,
        searchPin: PlaceResult?,
        offlineSearchPin: Boolean,
        savedPlace: PlaceResult?,
        nearbyPin: PlaceResult?,
        distanceMeters: (Double, Double, Double, Double) -> Float = LocationHelper::distanceMeters
    ): MapPinResolution {
        val atInitialPin = distanceMeters(selectedLat, selectedLon, initialLat, initialLon) <= 1f
        val selectedPlace = searchPin?.takeIf {
            (offlineSearchPin || !it.isApproximateArea) &&
                distanceMeters(selectedLat, selectedLon, it.latitude, it.longitude) <= 1f
        }
        // Preserve custom labels, but replace geocoder-generated address labels at known venues.
        val customInitial = atInitialPin && !LocationHelper.needsPinName(initialName) &&
            !initialAddress.startsWith(initialName.substringBefore(',').trim(), ignoreCase = true)
        val preferredPlace = selectedPlace ?: savedPlace ?: if (customInitial) null
            else TownshipPlaces.nameAtPin(selectedLat, selectedLon, distanceMeters)
        val nearbyPlace = nearbyPin?.takeIf { it.latitude == selectedLat && it.longitude == selectedLon }
        val name = enteredName ?: when {
            preferredPlace != null -> preferredPlace.name
            atInitialPin && !LocationHelper.needsPinName(initialName) -> initialName
            else -> nearbyPlace?.name?.takeUnless(LocationHelper::needsPinName).orEmpty()
        }
        val address = when {
            preferredPlace != null && preferredPlace.address.isNotBlank() -> preferredPlace.address
            atInitialPin && initialAddress.isNotBlank() -> initialAddress
            else -> nearbyPlace?.address.orEmpty()
        }
        return MapPinResolution(name, address, atInitialPin, preferredPlace)
    }
}
