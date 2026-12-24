package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OsrmRoadDistanceTest {

    @Test
    fun osrmRouteUrlUsesLonLatPairs() {
        val url = LocationHelper.buildOsrmRouteUrl(
            originLat = 12.843308,
            originLon = 80.153577,
            destLat = 12.844000,
            destLon = 80.155000
        )
        assertEquals(
            "https://router.project-osrm.org/route/v1/driving/80.153577,12.843308;80.155000,12.844000?overview=false",
            url
        )
    }

    @Test
    fun osrmRouteUrlFormatsZeroCoordinates() {
        val url = LocationHelper.buildOsrmRouteUrl(0.0, 0.0, 0.0, 0.0)
        assertTrue(url.contains("0.000000,0.000000;0.000000,0.000000?overview=false"))
    }

    @Test
    fun parseOsrmRouteDistance_extractsFastestRouteDistance() {
        val body = """
            {
              "code": "Ok",
              "routes": [
                {
                  "legs": [],
                  "weight_name": "routability",
                  "weight": 16.8,
                  "duration": 16.8,
                  "distance": 116
                }
              ],
              "waypoints": []
            }
        """.trimIndent()
        assertEquals(116.0f, LocationHelper.parseOsrmRouteDistance(body))
    }

    @Test
    fun parseOsrmRouteDistance_rejectsErrorResponses() {
        val body = """{"code":"NoRoute","routes":[]}"""
        assertNull(LocationHelper.parseOsrmRouteDistance(body))
    }

    @Test
    fun parseOsrmRouteDistance_rejectsMalformedJson() {
        assertNull(LocationHelper.parseOsrmRouteDistance("not json"))
    }

    @Test
    fun roadDistanceMetersRequiresValidCoordinates() {
        // Invalid coordinates must be rejected before any network call.
        assertNull(LocationHelper.roadDistanceMeters(0.0, 0.0, 12.0, 80.0))
        assertNull(LocationHelper.roadDistanceMeters(12.0, 80.0, 91.0, 80.0))
    }
}
