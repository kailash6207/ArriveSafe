package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationAndArrivalTest {
    @Test
    fun arrivalTextIncludesFullPinNameWithoutRepeatingDefault() {
        val name = "ACADEMIC BLOCK 1, VIT CHENNAI"
        val expected = "I've arrived at ACADEMIC BLOCK 1, VIT CHENNAI safely!"
        assertEquals(expected, SmsSender.arrivalText(name, "I've arrived safely!"))
        assertEquals(expected, SmsSender.arrivalText(name, expected))
        assertEquals(expected, SmsSender.arrivalText(name, "I've arrived at ACADEMIC BLOCK, Chengalpattu safely!"))
        val custom = "Meet me at the gate.\nDestination: $name"
        assertEquals(custom, SmsSender.arrivalText(name, "Meet me at the gate."))
        assertEquals(custom, SmsSender.arrivalText(name, custom))
        assertEquals("I've arrived safely!", SmsSender.arrivalText("", ""))
    }

    @Test
    fun vitBlockLabelUpdatesGeneratedSmsOnlyForMatchingBuilding() {
        val address = "R5V3+9GJ ACADEMIC BLOCK, VIT UNIVERSITY, Tamil Nadu 600127, India"
        val old = "ACADEMIC BLOCK, Chengalpattu"
        val label = LocationHelper.buildingLabel(12.843308, 80.153577, old, address)
        assertEquals("ACADEMIC BLOCK 1, VIT CHENNAI", label)
        assertEquals(label, LocationHelper.buildingLabel(12.843794, 80.153331, "ACADEMIC BLOCK, Melakottaiyur", address))
        assertEquals("I've arrived at ACADEMIC BLOCK 1, VIT CHENNAI safely!",
            SmsSender.messageAfterRename(SmsSender.defaultArrivalMessage(old), old, label))
        assertEquals(old, LocationHelper.buildingLabel(12.843868, 80.154859, old, address))
        assertEquals(old, LocationHelper.buildingLabel(12.843308, 80.153577, old, "Other University"))
        assertEquals("My lab", LocationHelper.buildingLabel(12.843308, 80.153577, "My lab", address))
    }

    @Test
    fun coordinatePlaceholdersNeedLookupButBuildingNamesDoNot() {
        assertTrue(LocationHelper.needsPinName("12.564891, 80.122962"))
        assertTrue(LocationHelper.needsPinName("Pinned Location (12.564891, 80.122962)"))
        assertTrue(LocationHelper.needsPinName("Pinned Location"))
        assertFalse(LocationHelper.needsPinName("VIT Chennai Academic Block 1"))
    }

    @Test
    fun directionsUseTheExactSavedPinAndLetMapsChooseTheOrigin() {
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&destination=12.564891%2C80.122962",
            LocationHelper.directionsUrl(12.564891, 80.122962)
        )
        assertNull(LocationHelper.directionsUrl(91.0, 80.0))
        assertNull(LocationHelper.directionsUrl(0.0, 0.0))
    }

    @Test
    fun directionsUseValidGpsOriginAndIgnoreInvalidOrigin() {
        val destination = "https://www.google.com/maps/dir/?api=1&destination=12.564891%2C80.122962"
        assertEquals(
            "$destination&origin=12.600000%2C80.130000",
            LocationHelper.directionsUrl(12.564891, 80.122962, 12.6, 80.13)
        )
        assertEquals(destination, LocationHelper.directionsUrl(12.564891, 80.122962, 0.0, 0.0))
    }

    @Test
    fun renamingPinUpdatesGeneratedSmsAndKeepsCustomWording() {
        val oldName = "Acadamic Block, Chengalpattu"
        val correctedName = "VIT Chennai Academic Block 1"
        assertEquals(
            "I've arrived at VIT Chennai Academic Block 1 safely!",
            SmsSender.messageAfterRename(SmsSender.defaultArrivalMessage(oldName), oldName, correctedName)
        )
        assertEquals("Meet me at the entrance.", SmsSender.messageAfterRename("Meet me at the entrance.", oldName, correctedName))
    }

    @Test
    fun parseDirectCoordinates_valid() {
        val result = LocationHelper.parseCoordinatesOrMapsLink("12.564891, 80.122962", resolveShortLinks = false)
        assertNotNull(result)
        assertEquals(12.564891, result!!.latitude, 0.000001)
        assertEquals(80.122962, result.longitude, 0.000001)
    }

    @Test
    fun parseGoogleMapsUrl_prefersExactDataPinOverViewport() {
        val url = "https://www.google.com/maps/place/Kumudam+Block/@12.5550,80.1240,15z/data=!3m1!4b1!4m6!3m5!1s0x0:0x0!8m2!3d12.564891!4d80.122962"
        assertTrue(LocationHelper.isCoordinateOrMapsInput(url))
        val result = LocationHelper.parseCoordinatesOrMapsLink(url, resolveShortLinks = false)
        assertNotNull(result)
        assertEquals("Kumudam Block", result!!.name)
        assertEquals(12.564891, result.latitude, 0.000001)
        assertEquals(80.122962, result.longitude, 0.000001)
    }

    @Test
    fun parseGoogleMapsQueryAndGeoUri() {
        val qUrl = LocationHelper.parseCoordinatesOrMapsLink("https://maps.google.com/?q=12.564891,80.122962", resolveShortLinks = false)
        assertNotNull(qUrl)
        assertEquals(12.564891, qUrl!!.latitude, 0.000001)

        val geo = LocationHelper.parseCoordinatesOrMapsLink("geo:9.914362,78.116270?q=9.914362,78.116270", resolveShortLinks = false)
        assertNotNull(geo)
        assertEquals(9.914362, geo!!.latitude, 0.000001)

        val invalid = LocationHelper.parseCoordinatesOrMapsLink("0.0, 0.0", resolveShortLinks = false)
        assertNull(invalid)

        val encoded = LocationHelper.parseCoordinatesOrMapsLink("https://maps.google.com/?q=12.564891%2C+80.122962", resolveShortLinks = false)
        assertNotNull(encoded)
        assertEquals(12.564891, encoded!!.latitude, 0.000001)
        assertEquals(80.122962, encoded.longitude, 0.000001)
    }

    @Test
    fun arrivalEvaluator_rejectsCoarseFixAcrossLargerRadii_andUnverifiedAccuracy() {
        val coarseAt350 = ArrivalEvaluator.evaluate(
            distanceMeters = 100f,
            locationAccuracyMeters = 350f,
            targetRadius = 350f,
            previousWasOutside = true,
            notifyIfAlreadyThere = false
        )
        assertFalse(coarseAt350.isAccuracySufficient)
        assertFalse(coarseAt350.shouldTrigger)

        val coarseAt1000 = ArrivalEvaluator.evaluate(
            distanceMeters = 200f,
            locationAccuracyMeters = 450f,
            targetRadius = 1000f,
            previousWasOutside = true,
            notifyIfAlreadyThere = false
        )
        assertFalse(coarseAt1000.isAccuracySufficient)
        assertFalse(coarseAt1000.shouldTrigger)

        val missingAccuracy = ArrivalEvaluator.evaluate(
            distanceMeters = 50f,
            locationAccuracyMeters = null,
            targetRadius = 150f,
            previousWasOutside = true,
            notifyIfAlreadyThere = false
        )
        assertFalse(missingAccuracy.isAccuracySufficient)
        assertFalse(missingAccuracy.shouldTrigger)

        val zeroAccuracy = ArrivalEvaluator.evaluate(
            distanceMeters = 50f,
            locationAccuracyMeters = 0f,
            targetRadius = 150f,
            previousWasOutside = true,
            notifyIfAlreadyThere = false
        )
        assertFalse(zeroAccuracy.isAccuracySufficient)
        assertFalse(zeroAccuracy.shouldTrigger)
    }

    @Test
    fun arrivalEvaluator_doesNotInflateRadiusBeyondEffectiveRadius() {
        val justOutside = ArrivalEvaluator.evaluate(
            distanceMeters = 175f,
            locationAccuracyMeters = 60f,
            targetRadius = 150f,
            previousWasOutside = true,
            notifyIfAlreadyThere = false
        )
        assertFalse(justOutside.isWithinArrivalZone)
        assertFalse(justOutside.shouldTrigger)
    }

    @Test
    fun confirmationTracker_requiresTwoFixesForModerateAccuracy_andResetsOutside() {
        val tracker = ArrivalConfirmationTracker(requiredConsecutiveFixes = 2)

        val firstInside = ArrivalEvaluator.evaluate(
            distanceMeters = 130f,
            locationAccuracyMeters = 45f,
            targetRadius = 150f,
            previousWasOutside = true,
            notifyIfAlreadyThere = false
        )
        assertFalse(tracker.recordAndShouldTrigger(firstInside, 45f))

        // Noise clears and device is actually outside: counter must reset
        val outside = ArrivalEvaluator.evaluate(
            distanceMeters = 320f,
            locationAccuracyMeters = 15f,
            targetRadius = 150f,
            previousWasOutside = true,
            notifyIfAlreadyThere = false
        )
        assertFalse(tracker.recordAndShouldTrigger(outside, 15f))

        // Needs 2 consecutive inside fixes again
        assertFalse(tracker.recordAndShouldTrigger(firstInside, 45f))
        assertTrue(tracker.recordAndShouldTrigger(firstInside, 30f))
    }

    @Test
    fun confirmationTracker_triggersImmediatelyOnUltraTightDeepFix() {
        val tracker = ArrivalConfirmationTracker(requiredConsecutiveFixes = 2)
        val deepInside = ArrivalEvaluator.evaluate(
            distanceMeters = 80f,
            locationAccuracyMeters = 12f,
            targetRadius = 150f,
            previousWasOutside = true,
            notifyIfAlreadyThere = false
        )
        assertTrue(tracker.recordAndShouldTrigger(deepInside, 12f))
    }

    @Test
    fun locationAccuracyFilter_rejectsImplausibleJumps_andPrefersTighterFixes() {
        assertTrue(
            LocationAccuracyFilter.isImplausibleJump(
                distanceMeters = 3000f,
                elapsedMillis = 2000L,
                candidateAccuracyMeters = 180f,
                previousAccuracyMeters = 15f
            )
        )
        assertFalse(
            LocationAccuracyFilter.isImplausibleJump(
                distanceMeters = 3000f,
                elapsedMillis = 2000L,
                candidateAccuracyMeters = 12f,
                previousAccuracyMeters = 180f
            )
        )
        assertTrue(LocationAccuracyFilter.isBetterFix(120f, 1000L, 18f, 2000L))
        assertFalse(LocationAccuracyFilter.isBetterFix(15f, 1000L, 80f, 2000L))
    }

    @Test
    fun arrivalEvaluator_requiresIndoorDoorstepFixToFitInsideZone() {
        val coarse = ArrivalEvaluator.evaluate(
            distanceMeters = 50f,
            locationAccuracyMeters = 800f,
            targetRadius = 150f,
            previousWasOutside = true,
            notifyIfAlreadyThere = false
        )
        assertFalse(coarse.isAccuracySufficient)
        assertFalse(coarse.shouldTrigger)

        val uncertainIndoor = ArrivalEvaluator.evaluate(
            distanceMeters = 100f,
            locationAccuracyMeters = 160f,
            targetRadius = 150f,
            previousWasOutside = true,
            notifyIfAlreadyThere = false
        )
        assertFalse(uncertainIndoor.shouldTrigger)

        val deepInside = ArrivalEvaluator.evaluate(40f, 85f, 150f, true, false)
        assertTrue(deepInside.shouldTrigger)
        assertFalse(ArrivalEvaluator.canConfirmWithSingleFix(deepInside, 85f))

        val overlappingOutside = ArrivalEvaluator.evaluate(175f, 85f, 150f, false, false)
        assertFalse(overlappingOutside.wasOutside)
        val outside = ArrivalEvaluator.evaluate(260f, 85f, 150f, false, false)
        assertTrue(outside.wasOutside)
        assertTrue(ArrivalEvaluator.evaluate(145f, 15f, 150f, true, false).shouldTrigger)
        assertTrue(ArrivalEvaluator.evaluate(300f, 160f, 350f, true, false).shouldTrigger)
    }

    @Test
    fun placeSearch_normalizesKumudhamSpellingAndBlackTypo() {
        assertEquals("Anupuram Kumudam Block", LocationHelper.normalizePlaceSearch("Anupuram kumudham black"))
        assertEquals("Kumudam Block, Anupuram", LocationHelper.normalizePlaceSearch("Kumudham Block, Anupuram"))
        assertEquals("Black Rock", LocationHelper.normalizePlaceSearch("Black Rock"))
    }

    @Test
    fun arrivalEvaluator_armsOutsideAndTriggersOnEntry() {
        val outside = ArrivalEvaluator.evaluate(
            distanceMeters = 500f,
            locationAccuracyMeters = 15f,
            targetRadius = 150f,
            previousWasOutside = false,
            notifyIfAlreadyThere = false
        )
        assertTrue(outside.isAccuracySufficient)
        assertTrue(outside.wasOutside)
        assertFalse(outside.shouldTrigger)

        val arrived = ArrivalEvaluator.evaluate(
            distanceMeters = 120f,
            locationAccuracyMeters = 15f,
            targetRadius = 150f,
            previousWasOutside = outside.wasOutside,
            notifyIfAlreadyThere = false
        )
        assertTrue(arrived.isWithinArrivalZone)
        assertTrue(arrived.shouldTrigger)
    }

    @Test
    fun arrivalEvaluator_respectsNotifyIfAlreadyThere() {
        val waiting = ArrivalEvaluator.evaluate(
            distanceMeters = 80f,
            locationAccuracyMeters = 12f,
            targetRadius = 150f,
            previousWasOutside = false,
            notifyIfAlreadyThere = false
        )
        assertTrue(waiting.isWithinArrivalZone)
        assertFalse(waiting.shouldTrigger)

        val immediate = ArrivalEvaluator.evaluate(
            distanceMeters = 80f,
            locationAccuracyMeters = 12f,
            targetRadius = 150f,
            previousWasOutside = false,
            notifyIfAlreadyThere = true
        )
        assertTrue(immediate.shouldTrigger)
    }

    @Test
    fun townPreset_confirmsArrivalAfterAnOutsideFixOrWhenAlreadyInsideIsEnabled() {
        val outside = ArrivalEvaluator.evaluate(1_080f, 35f, 1_000f, false, false)
        val waitingInside = ArrivalEvaluator.evaluate(680f, 100f, 1_000f, false, false)
        val returnedInside = ArrivalEvaluator.evaluate(680f, 100f, 1_000f, outside.wasOutside, false)
        val notifyFromInside = ArrivalEvaluator.evaluate(680f, 100f, 1_000f, false, true)

        assertTrue(outside.wasOutside)
        assertFalse(outside.isWithinArrivalZone)
        assertTrue(waitingInside.isWithinArrivalZone)
        assertFalse(waitingInside.shouldTrigger)
        assertTrue(notifyFromInside.shouldTrigger)

        val tracker = ArrivalConfirmationTracker()
        assertFalse(tracker.recordAndShouldTrigger(returnedInside, 100f))
        assertTrue(tracker.recordAndShouldTrigger(returnedInside, 100f))
    }
}
