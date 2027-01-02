package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MapPinLogicTest {
    // Synthetic pin away from known buildings for fallback-geocoder tests.
    private val initialLat = 12.573059
    private val initialLon = 80.128652
    private val initialAddress = "Anupuram, Tamil Nadu 603127, India"

    private fun resolve(
        lat: Double = initialLat,
        lon: Double = initialLon,
        initialName: String = "NESCO Office, Anupuram",
        enteredName: String? = null,
        searchPin: PlaceResult? = null,
        offlineSearchPin: Boolean = false,
        savedPlace: PlaceResult? = null,
        nearbyPin: PlaceResult? = null
    ) = MapPinLogic.resolve(
        selectedLat = lat,
        selectedLon = lon,
        initialLat = initialLat,
        initialLon = initialLon,
        initialName = initialName,
        initialAddress = initialAddress,
        enteredName = enteredName,
        searchPin = searchPin,
        offlineSearchPin = offlineSearchPin,
        savedPlace = savedPlace,
        nearbyPin = nearbyPin,
        distanceMeters = ::haversineMeters
    )

    private fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val earthRadius = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = kotlin.math.sin(dLat / 2) * kotlin.math.sin(dLat / 2) +
            kotlin.math.cos(Math.toRadians(lat1)) * kotlin.math.cos(Math.toRadians(lat2)) *
            kotlin.math.sin(dLon / 2) * kotlin.math.sin(dLon / 2)
        return (earthRadius * 2 * kotlin.math.atan2(kotlin.math.sqrt(a), kotlin.math.sqrt(1 - a))).toFloat()
    }

    @Test
    fun vaigaiBlockOverridesGenericAddressButNotAnEditedName() {
        val lat = 12.562118
        val lon = 80.123425
        val generic = "Kanchipuram 20, Anupuram, India"
        val address = "Kanchipuram 20, H47F+296, Anupuram, India"
        val pin = MapPinLogic.resolve(
            lat, lon, lat, lon, generic, address, null, null, false, null,
            PlaceResult(generic, address, lat, lon), ::haversineMeters
        )
        assertEquals("Vaigai Block, Anupuram", pin.name)
        assertEquals(TownshipPlaces.search("Vaigai").single(), pin.preferredPlace)
        assertTrue(pin.preferredPlace in TownshipPlaces.mapLabels)
        assertEquals(pin.name, resolve(lat + 0.00008, lon).name)
        assertEquals("Home", resolve(lat, lon, enteredName = "Home").name)
        assertNull(resolve(lat + 0.00025, lon).preferredPlace)
    }

    @Test
    fun initialPinShowsSavedDestinationNameAndAddress() {
        val pin = resolve()
        assertEquals("NESCO Office, Anupuram", pin.name)
        assertEquals(initialAddress, pin.address)
        assertTrue(pin.atInitialPin)
        assertNull(pin.preferredPlace)
    }

    @Test
    fun placeholderInitialNameIsReplacedByNearbyReverseGeocodeAtExactPin() {
        val nearby = PlaceResult("Anupuram Bus Stand", "Anupuram, Tamil Nadu 603127", initialLat, initialLon)
        val pin = resolve(initialName = "Pinned Location", nearbyPin = nearby)
        assertEquals("Anupuram Bus Stand", pin.name)
        assertEquals(initialAddress, pin.address)
        assertTrue(pin.atInitialPin)
    }

    @Test
    fun coordinateInitialNameIsHiddenWhenNearbyLookupHasNoUsefulName() {
        val nearby = PlaceResult("Pinned Location", "Anupuram, Tamil Nadu 603127", initialLat, initialLon)
        val pin = resolve(initialName = "12.563059, 80.128652", nearbyPin = nearby)
        assertEquals("", pin.name)
        assertEquals(initialAddress, pin.address)
    }

    @Test
    fun nearbyReverseGeocodeOnlyAppliesAtItsExactCoordinates() {
        val nearby = PlaceResult("Stale result", "Old address", initialLat, initialLon)
        val pin = resolve(lat = initialLat + 0.0002, nearbyPin = nearby)
        assertEquals("", pin.name)
        assertEquals("", pin.address)
        assertNull(pin.preferredPlace)
        assertFalse(pin.atInitialPin)
    }

    @Test
    fun searchedPlaceWinsAtItsExactPinEvenOverSavedPlace() {
        val search = PlaceResult(
            "Pudupattinam Bus Stop, Pudupattinam",
            "Pudupattinam, Tamil Nadu 603102, India",
            12.50365, 80.15098
        )
        val saved = PlaceResult("My stop", "Saved address", 12.50365, 80.15098, isSavedPlace = true)
        val pin = resolve(
            lat = search.latitude,
            lon = search.longitude,
            searchPin = search,
            savedPlace = saved
        )
        assertEquals(search.name, pin.name)
        assertEquals(search.address, pin.address)
        assertSame(search, pin.preferredPlace)
        assertFalse(pin.atInitialPin)
    }

    @Test
    fun movingThePinAwayFromSearchResultDropsSearchedName() {
        val search = PlaceResult("Pudupattinam Bus Stop, Pudupattinam", "Pudupattinam, Tamil Nadu", 12.50365, 80.15098)
        val movedLat = search.latitude + 0.00025 // beyond the local stop's 18 m label radius
        val nearby = PlaceResult("Pudupattinam", "Pudupattinam, Tamil Nadu 603102, India", movedLat, search.longitude)
        val pin = resolve(
            lat = movedLat,
            lon = search.longitude,
            searchPin = search,
            nearbyPin = nearby
        )
        assertEquals("Pudupattinam", pin.name)
        assertEquals(nearby.address, pin.address)
        assertNull(pin.preferredPlace)
    }

    @Test
    fun approximateAreaSearchResultIsNotUsedForNormalSearch() {
        val area = PlaceResult("Kalpakkam, India", "Tamil Nadu, India", 12.56375, 80.17364, isApproximateArea = true)
        val nearby = PlaceResult("Kalpakkam", "Kalpakkam, Tamil Nadu 603102, India", area.latitude, area.longitude)
        val normal = resolve(
            lat = area.latitude,
            lon = area.longitude,
            searchPin = area,
            offlineSearchPin = false,
            nearbyPin = nearby
        )
        assertEquals("Kalpakkam", normal.name)
        assertNull(normal.preferredPlace)

        val offline = resolve(
            lat = area.latitude,
            lon = area.longitude,
            searchPin = area,
            offlineSearchPin = true,
            nearbyPin = nearby
        )
        assertEquals("Kalpakkam, India", offline.name)
        assertEquals(area.address, offline.address)
        assertSame(area, offline.preferredPlace)
    }

    @Test
    fun savedPlaceIsUsedWhenPinMatchesWithinTolerance() {
        val saved = PlaceResult("My Home", "12 Main Street, Anupuram", initialLat, initialLon, isSavedPlace = true)
        val pin = resolve(savedPlace = saved)
        assertEquals("My Home", pin.name)
        assertEquals("12 Main Street, Anupuram", pin.address)
        assertSame(saved, pin.preferredPlace)
    }

    @Test
    fun typedNameOverridesPinNameAndKeepsKnownAddress() {
        val search = PlaceResult("Pudupattinam Bus Stop", "Pudupattinam, Tamil Nadu", 12.50365, 80.15098)
        val pin = resolve(
            lat = search.latitude,
            lon = search.longitude,
            enteredName = "Amma's house",
            searchPin = search
        )
        assertEquals("Amma's house", pin.name)
        assertEquals(search.address, pin.address)
    }

    @Test
    fun initialDestinationNameIsNotShownAfterMovingFarAway() {
        val pin = resolve(lat = initialLat + 0.0013, lon = initialLon)
        assertEquals("", pin.name)
        assertEquals("", pin.address)
        assertFalse(pin.atInitialPin)
    }
}
