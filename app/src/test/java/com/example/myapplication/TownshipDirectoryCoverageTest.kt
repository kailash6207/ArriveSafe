package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TownshipDirectoryCoverageTest {
    private val mapped = listOf(
        "A001" to listOf("NESCO Anupuram", "NESCO Office Anupuram", "NESCO Office, Anupuram"),
        "A002" to listOf("AECS Anupuram", "Atomic Energy Central School Anupuram", "Atomic Energy Central School, Anupuram"),
        "A003" to listOf("SRI Anupuram", "SRI Guest House Anupuram", "SRI Guest House, Anupuram"),
        "A004" to listOf("Convention Centre Anupuram", "Anupuram Convention Centre Anupuram", "Convention Centre, Anupuram"),
        "A005" to listOf("Dispensary Anupuram", "DAE Dispensary Anupuram", "DAE Dispensary, Anupuram"),
        "A006" to listOf("Apollo Pharmacy Anupuram", "Apollo Pharmacy DAE Dispensary Anupuram", "Apollo Pharmacy, Anupuram"),
        "A007" to listOf("Indian Bank Anupuram", "Indian Bank Anupuram Township Branch Anupuram", "Indian Bank, Anupuram"),
        "A008" to listOf("Shopping Complex Anupuram", "Main Shopping Complex Anupuram", "Shopping Complex, Anupuram"),
        "A009" to listOf("Science Park Anupuram", "Science Park Anupuram", "Science Park, Anupuram"),
        "A010" to listOf("Medicinal Garden Anupuram", "Medicinal Garden Anupuram", "Medicinal Garden, Anupuram"),
        "A011" to listOf("Children's Park Anupuram", "Children's Play Area Anupuram", "Children's Park, Anupuram"),
        "A012" to listOf("Creche Anupuram", "DAE Creche Anupuram", "Creche, Anupuram"),
        "A013" to listOf("AIC-FAST Anupuram", "AIC IGCAR FAST Foundation Anupuram", "AIC-FAST, Anupuram"),
        "A014" to listOf("DAE Township Anupuram", "Anupuram Township Anupuram", "DAE Township, Anupuram"),
        "K015" to listOf("NESCO Office Kalpakkam", "NESCO Office Kalpakkam", "NESCO Office, Kalpakkam"),
        "K016" to listOf("AECS 1 Kalpakkam", "Atomic Energy Central School No. 1 Kalpakkam", "AECS No. 1, Kalpakkam"),
        "S017" to listOf("AECS 2 Sadras", "Atomic Energy Central School No. 2 Sadras", "AECS No. 2, Sadras"),
        "K018" to listOf("KV 1 Kalpakkam", "Kendriya Vidyalaya No. 1 Kalpakkam", "Kendriya Vidyalaya No. 1, Kalpakkam"),
        "S019" to listOf("KV 2 Sadras", "Kendriya Vidyalaya No. 2 Sadras", "Kendriya Vidyalaya No. 2, Sadras"),
        "K020" to listOf("DAE Hospital Kalpakkam", "DAE Hospital Kalpakkam", "DAE Hospital, Kalpakkam"),
        "K021" to listOf("Apollo Pharmacy Kalpakkam", "Apollo Pharmacy DAE Hospital Kalpakkam", "Apollo Pharmacy, Kalpakkam"),
        "K022" to listOf("MPH Kalpakkam", "Multipurpose Hall Kalpakkam", "Multipurpose Hall, Kalpakkam"),
        "K023" to listOf("Swimming Pool Kalpakkam", "Township Swimming Pool Kalpakkam", "DAE Swimming Pool, Kalpakkam"),
        "K025" to listOf("Open Air Theatre Kalpakkam", "NESCO Open Air Theatre Kalpakkam", "NESCO Open Air Theatre, Kalpakkam"),
        "K026" to listOf("Tennis Court Kalpakkam", "NESCO Lawn Tennis Court Kalpakkam", "Tennis Court, Kalpakkam"),
        "K027" to listOf("Badminton Court Kalpakkam", "NESCO Badminton Court Kalpakkam", "NESCO Badminton Court, Kalpakkam"),
        "K028" to listOf("Basketball Court Kalpakkam", "NESCO Basketball Court Kalpakkam", "NESCO Basketball Court, Kalpakkam"),
        "K029" to listOf("Football Ground Kalpakkam", "NESCO Football Ground Kalpakkam", "NESCO Ground, Kalpakkam"),
        "K032" to listOf("Tsunami Park Kalpakkam", "Tsunami Memorial Park Kalpakkam", "Tsunami Memorial Park, Kalpakkam"),
        "K033" to listOf("Main Shopping Centre Kalpakkam", "Main Shopping Centre Kalpakkam", "Main Shopping Centre, Sadras"),
        "K034" to listOf("SBI Kalpakkam", "State Bank of India Kalpakkam", "State Bank of India, Kalpakkam"),
        "K035" to listOf("Post Office Kalpakkam", "Kalpakkam Post Office Kalpakkam", "Township Post Office, Kalpakkam"),
        "K036" to listOf("AEECCS Kalpakkam", "AEECCS Petrol Station Kalpakkam", "AEECCS IndianOil, Kalpakkam"),
        "K037" to listOf("NPCIL Guest House Kalpakkam", "NPCIL Guest House Kalpakkam", "NPCIL Guest House, Kalpakkam"),
        "K038" to listOf("Backwater Bridge Kalpakkam", "Sadras Pudupattinam Backwater Bridge Kalpakkam", "Backwater Bridge, Kalpakkam"),
        "S039" to listOf("Sadras Bus Stop Sadras", "Sadras DAE Township Gate Bus Stop Sadras", "Sadras Bus Stop, Sadras"),
        "P040" to listOf("Pudupattinam Bus Stand Pudupattinam", "Pudupattinam Bus Stand Pudupattinam", "Pudupattinam Bus Stand, Pudupattinam"),
        "P041" to listOf("Pudupattinam Bus Stop Pudupattinam", "Pudupattinam Kalpakkam Bus Stop Pudupattinam", "Pudupattinam Bus Stop, Pudupattinam"),
        "S042" to listOf("Sadras Fort Sadras", "Sadras Dutch Fort Sadras", "Sadras Fort, Sadras"),
        "S043" to listOf("Sadras Beach Sadras", "Sadras Beach Sadras", "Sadras Beach, Sadras"),
        "K044" to listOf("Kalpakkam Beach", "Kalpakkam Beach Kalpakkam", "Kalpakkam Beach, Kalpakkam"),
        "P045" to listOf("St. Mary's Hospital Pudupattinam", "St. Mary's Hospital Pudupattinam", "St. Mary's Hospital, Pudupattinam"),
        "P046" to listOf("Pudupattinam Mosque Pudupattinam", "Pudupattinam Mosque Pudupattinam", "Pudupattinam Mosque, Pudupattinam"),
        "S047" to listOf("Ekambareswarar Temple Sadras", "Ekambareswarar Temple Sadras", "Ekambareswarar Temple, Sadras"),
        "S048" to listOf("Malai Mandala Perumal Temple Sadras", "Malai Mandala Perumal Temple Sadras", "Malai Mandala Perumal Temple, Sadras")
    )

    // These township records have no verified public pin in the CSV or OSM.
    private val awaitingPin = setOf("K024", "K030", "K031")

    @Test
    fun csvPlacesWithVerifiedPinsSearchOnTheirOwnPins() {
        assertEquals(48, mapped.size + awaitingPin.size)
        assertEquals(48, (mapped.map { it.first } + awaitingPin).toSet().size)
        for ((id, values) in mapped) {
            val (nameQuery, fullNameQuery, label) = values
            val byName = TownshipPlaces.search(nameQuery)
            val byFullName = TownshipPlaces.search(fullNameQuery)
            assertTrue("$id: '$nameQuery' returned nothing", byName.isNotEmpty())
            assertTrue("$id: '$fullNameQuery' returned nothing", byFullName.isNotEmpty())
            assertEquals("$id: name query did not rank the expected pin first", label, byName.first().name)
            assertEquals("$id: full-name query did not rank the expected pin first", label, byFullName.first().name)
            val pin = byName.first()
            assertTrue("$id: invalid coordinates", LocationHelper.isValidLatLon(pin.latitude, pin.longitude))
        }
    }

    @Test
    fun previouslyMissingPlacesAndAliasesResolve() {
        assertEquals("Indian Bank, Anupuram", TownshipPlaces.search("Indian Bank Anupuram").single().name)
        assertEquals("Pudupattinam Bus Stop, Pudupattinam", TownshipPlaces.search("Pudupattinam Bus Stop").single().name)
        assertEquals("Pudupattinam Bus Stand, Pudupattinam", TownshipPlaces.search("Pudupattinam Bus Stand").single().name)
        assertEquals("Creche, Anupuram", TownshipPlaces.search("DAE Creche").single().name)
        assertEquals("NESCO Ground, Kalpakkam", TownshipPlaces.search("NESCO Football Ground").single().name)
        assertEquals("Backwater Bridge, Kalpakkam", TownshipPlaces.search("Sadras Pudupattinam Backwater Bridge").single().name)
        assertTrue(TownshipPlaces.search("NESCO Sports Complex").isEmpty())
        assertTrue(TownshipPlaces.search("NESCO Gymnasium").isEmpty())
        assertTrue(TownshipPlaces.search("NESCO Reading Room").isEmpty())
        // A country qualifier must not pull township names such as "State Bank of India" into offline GeoNames searches.
        assertTrue(TownshipPlaces.search("Kalpakkam, India").isEmpty())
        assertTrue(TownshipPlaces.search("Paris, India").isEmpty())
    }

    @Test
    fun newPinsStayAtTheirVerifiedCoordinates() {
        val bank = TownshipPlaces.search("Indian Bank Anupuram").single()
        assertEquals(12.562469, bank.latitude, 0.0)
        assertEquals(80.128901, bank.longitude, 0.0)
        val stop = TownshipPlaces.search("Pudupattinam Kalpakkam Bus Stop").single()
        assertEquals(12.50365, stop.latitude, 0.0)
        assertEquals(80.15098, stop.longitude, 0.0)
    }
}
