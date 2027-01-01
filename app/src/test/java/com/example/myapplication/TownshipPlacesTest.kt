package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TownshipPlacesTest {
    @Test
    fun townshipNamesAndAliasesDisambiguateNearbyPlaces() {
        assertEquals("NESCO Office, Anupuram", TownshipPlaces.search("Anupuram NESCO").single().name)
        assertEquals("NESCO Office, Kalpakkam", TownshipPlaces.search("KRC Kalpakkam").single().name)
        assertEquals(2, TownshipPlaces.search("NESCO Office").size)
        assertEquals("AECS No. 2, Sadras", TownshipPlaces.search("aecs2 kalpakkam").single().name)
        assertEquals("Apollo Pharmacy, Anupuram", TownshipPlaces.search("apollo pharmacy anupuram").single().name)
        assertEquals("Apollo Pharmacy, Kalpakkam", TownshipPlaces.search("apollo pharmacy kalpakkam").single().name)
        assertTrue(TownshipPlaces.search("Millennium Park Chicago").isEmpty())
        assertTrue(TownshipPlaces.search("Anupuram").isEmpty())
    }

    @Test
    fun townshipPrefixesAreRecognizedAsLocalQueries() {
        assertTrue(TownshipPlaces.isTownshipQuery("anupura"))
        assertTrue(TownshipPlaces.isTownshipQuery("Anupuram NESCO"))
        assertTrue(TownshipPlaces.isTownshipQuery("kalpak"))
        assertTrue(TownshipPlaces.isTownshipQuery("pudupat bus"))
        assertTrue(TownshipPlaces.isTownshipQuery("nesco"))
        assertTrue(TownshipPlaces.isTownshipQuery("Anupura, Madhya Pradesh"))
        assertTrue(!TownshipPlaces.isTownshipQuery("ana"))
        assertTrue(!TownshipPlaces.isTownshipQuery("Paris"))
    }

    @Test
    fun sharedVenueAndAreaResultsKeepTheirOwnLabels() {
        val convention = TownshipPlaces.search("Convention Centre Anupuram").single()
        val aic = TownshipPlaces.search("AIC IGCAR FAST Foundation").single()
        assertEquals(convention.latitude to convention.longitude, aic.latitude to aic.longitude)
        assertEquals("AIC-FAST, Anupuram", aic.name)
        assertTrue(TownshipPlaces.search("DAE Township Anupuram").single().isApproximateArea)
    }
}
