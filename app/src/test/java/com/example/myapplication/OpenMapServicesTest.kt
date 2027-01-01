package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenMapServicesTest {
    @Test
    fun photonSeparatesLandmarksFromAreaCentersAndKeepsCoordinateOrder() {
        val results = OpenMapServices.parsePhotonResults(
            """
            {"features":[
              {"geometry":{"type":"Point","coordinates":[76.6552,12.3052]},
               "properties":{"name":"Mysore Palace","city":"Mysuru","country":"India","osm_key":"tourism","osm_value":"attraction"}},
              {"geometry":{"type":"Point","coordinates":[76.6394,12.2958]},
               "properties":{"name":"Mysuru","type":"city","osm_key":"place","osm_value":"city"}},
              {"geometry":{"type":"Point","coordinates":[300,12]},"properties":{"name":"Invalid"}}
            ]}
            """.trimIndent()
        )
        assertEquals(2, results.size)
        assertTrue(results.first().name.startsWith("Mysore Palace"))
        assertEquals(12.3052, results.first().latitude, 0.000001)
        assertEquals(76.6552, results.first().longitude, 0.000001)
        assertFalse(results.first().isApproximateArea)
        assertTrue(results.last().isApproximateArea)
    }

    @Test
    fun reversePhotonPicksTheClosestMappedFeatureInsteadOfANearbyStopOrTenant() {
        val chicago = """
            {"features":[
              {"geometry":{"type":"Point","coordinates":[-87.622125,41.884577]},
               "properties":{"name":"Randolph & Stetson","osm_key":"highway","osm_value":"bus_stop"}},
              {"geometry":{"type":"Point","coordinates":[-87.622074,41.884299]},
               "properties":{"name":"East Randolph Street","osm_key":"highway","osm_value":"tertiary"}},
              {"geometry":{"type":"Point","coordinates":[-87.621510,41.885300]},
               "properties":{"name":"Thoughtworks","osm_key":"office","osm_value":"consulting"}},
              {"geometry":{"type":"Point","coordinates":[-87.621548,41.885282]},
               "properties":{"name":"Aon Center","osm_key":"building","osm_value":"office"}}
            ]}
        """.trimIndent()
        val streetPin = MapPoint(41.884299, -87.622074)
        val street = OpenMapServices.parsePhotonReverseLabel(chicago, streetPin) { point ->
            if (point.latitude == 41.884299) 0.2f else 32f
        }
        assertEquals("East Randolph Street", street?.name)
        assertEquals(PinLabelKind.Address, street?.kind)
        val tower = OpenMapServices.parsePhotonReverseLabel(chicago, MapPoint(41.885282, -87.621548)) { point ->
            if (point.latitude == 41.885282) 0.4f else 8f
        }
        assertEquals("Aon Center", tower?.name)
        assertEquals(PinLabelKind.Landmark, tower?.kind)
        assertNull(OpenMapServices.parsePhotonReverseLabel(chicago, streetPin) { 80f })
    }

    @Test
    fun droppedPinInsideNamedTowerKeepsTheBuildingNameInsteadOfAnOffice() {
        val chicago = """
            {"features":[
              {"geometry":{"type":"Point","coordinates":[-87.6199046,41.8848683]},
               "properties":{"name":"McKinsey & Company","osm_type":"N","osm_key":"office","osm_value":"consulting"}},
              {"geometry":{"type":"Point","coordinates":[-87.619911,41.8848115]},
               "properties":{"name":"Blue Cross-Blue Shield Tower","osm_type":"W","osm_key":"building","osm_value":"office",
                 "extent":[-87.6204697,41.8851062,-87.6193513,41.8846501]}}
            ]}
        """.trimIndent()
        val distance: (MapPoint) -> Float = { if (it.latitude == 41.8848683) 1.2f else 7.4f }
        assertEquals(
            "Blue Cross-Blue Shield Tower",
            OpenMapServices.parsePhotonReverseLabel(chicago, MapPoint(41.884878, -87.619911), distance)?.name
        )
        assertEquals(
            "McKinsey & Company",
            OpenMapServices.parsePhotonReverseLabel(chicago, MapPoint(41.884878, -87.6206), distance)?.name
        )
    }

    @Test
    fun routePreviewParsesDistanceTimeAndLeafletLatLonPath() {
        val route = OpenMapServices.parseRoute(
            """
            {"code":"Ok","routes":[{"distance":3788.7,"duration":290,
              "geometry":{"type":"LineString","coordinates":[[76.655761,12.303245],[76.681068,12.311614]]}}]}
            """.trimIndent()
        )
        assertNotNull(route)
        requireNotNull(route)
        assertEquals(3788.7, route.distanceMeters, 0.001)
        assertEquals(290.0, route.durationSeconds, 0.001)
        assertEquals(listOf(MapPoint(12.303245, 76.655761), MapPoint(12.311614, 76.681068)), route.path)
        assertEquals("[[12.303245,76.655761],[12.311614,76.681068]]", route.leafletPath())
        assertNull(OpenMapServices.parseRoute("""{"code":"NoRoute"}"""))
    }
}
