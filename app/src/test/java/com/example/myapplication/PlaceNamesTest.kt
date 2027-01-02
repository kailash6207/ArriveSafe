package com.example.myapplication

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PlaceNamesTest {
    @Test fun pickerKeepsDistinctNearbyBranchesAndPrefersTheMapCenter() {
        val near = PlaceResult("Cafe", "North", 12.01, 80.0)
        val far = near.copy(latitude = 13.0, address = "South")
        val saved = near.copy(name = "My Cafe", isSavedPlace = true, latitude = 12.02)
        val results = PlaceNames.mapMatches("Cafe", listOf(saved, far, near, near.copy(name = "Duplicate"),
            near.copy(latitude = Double.NaN)), MapPoint(12.0, 80.0)) { a, _, b, _ ->
            kotlin.math.abs(a - b).toFloat()
        }
        assertEquals(listOf(near, far, saved), results)
    }

    @Test fun directAreaWinsOverBookmarkAddressAndKeepsOtherRegions() {
        val bookmark = PlaceResult("vit chennai", "Anupuram, Tamil Nadu, India", 12.56, 80.12, isSavedPlace = true)
        val area = PlaceResult("Anupuram, Tamil Nadu, India", "", 12.56, 80.13, isApproximateArea = true)
        val other = area.copy(name = "Anupuram, Other state, India")
        assertFalse(PlaceNames.matchesName("Anupuram", bookmark))
        assertFalse(PlaceNames.matchesName("Block 1", bookmark.copy(name = "Block 10")))
        assertEquals(listOf(area, other, bookmark), PlaceNames.rank("Anupuram", listOf(bookmark, area, area.copy(latitude = 12.57), other)))
        assertEquals(area.name, PlaceNames.fromOsm(JSONObject("""{"addresstype":"village","address":{"city":"Chennai Metropolitan Area","state":"Tamil Nadu","country":"India"}}"""), "Anupuram"))
    }
    @Test fun globalLabelsUseProviderContext() {
        fun label(name: String, address: String) = PlaceNames.fromOsm(JSONObject("""{"address":$address}"""), name)
        assertEquals("Denmark", label("Denmark", """{"country":"Denmark"}"""))
        assertEquals("Chicago, Illinois, United States", label("Chicago", """{"city":"Chicago","state":"Illinois","country":"United States"}"""))
        assertEquals("Paris, Île-de-France, France", label("Paris", """{"city":"Paris","state":"Île-de-France","country":"France"}"""))
        assertEquals("Paris, Texas, United States", label("Paris", """{"city":"Paris","state":"Texas","country":"United States"}"""))
        assertEquals("Anupuram, Tamil Nadu, India", label("Anupuram", """{"village":"Anupuram","state":"Tamil Nadu","country":"India"}"""))
        assertEquals("Library, Example University, Tokyo", PlaceNames.label("Library", "Tokyo", null, "Japan", "Example University"))
        assertEquals(listOf("東京", "தமிழ்", "1"), PlaceNames.words("東京, தமிழ் 1"))
    }

    @Test fun reverseLookupNamesCloseVenueAndKeepsStreetAsAddress() {
        val theater = JSONObject(
            """
            {
              "category":"amenity","type":"theatre","place_rank":30,
              "name":"Joan W. and Irving B. Harris Theater for Music and Dance",
              "display_name":"Joan W. and Irving B. Harris Theater for Music and Dance, 205, East Randolph Street, Chicago, United States",
              "namedetails":{"short_name":"Harris Theater"},
              "address":{"road":"East Randolph Street","city":"Chicago","country":"United States"}
            }
            """.trimIndent()
        )
        val nearby = PlaceNames.reverseOsmLabel(theater, 3f)
        assertEquals(PinLabelKind.Landmark, nearby?.kind)
        assertEquals("Harris Theater, Chicago, United States", nearby?.name)
        assertTrue(nearby?.address?.startsWith("205, East Randolph Street") == true)

        val fartherAway = PlaceNames.reverseOsmLabel(theater, 95f)
        assertEquals(PinLabelKind.Address, fartherAway?.kind)
        assertEquals("East Randolph Street, Chicago, United States", fartherAway?.name)
        assertNull(PlaceNames.reverseOsmLabel(theater, 300f))
    }

    @Test fun memoryRetainsDistinctPlacesAndAreaWarnings() {
        val paris = PlaceResult("Paris", "France", 48.85, 2.35, isApproximateArea = true, suggestedRadiusMeters = 850)
        val other = PlaceResult("Paris", "Texas", 33.66, -95.55)
        val updated = PlaceMemory.remember(listOf(other, paris), paris.copy(name = "Paris, France"))
        assertEquals(listOf(paris.copy(name = "Paris, France"), other), PlaceMemory.decode(PlaceMemory.encode(updated)))
        assertTrue(PlaceMemory.decode("broken").isEmpty())
        assertEquals(updated, PlaceMemory.remember(updated, other.copy(name = "Pinned Location")))
        assertEquals(100, (0..110).fold(emptyList<PlaceResult>()) { acc, i ->
            PlaceMemory.remember(acc, paris.copy(longitude = i.toDouble()))
        }.size)
        assertEquals(AssistantCommand.RecentPlaces, AssistantCommandParser.parse("Show recent places"))
    }
}
