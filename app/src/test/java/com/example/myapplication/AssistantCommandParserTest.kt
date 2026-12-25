package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantCommandParserTest {

    @Test
    fun parseCompoundNotifyWhenReach() {
        val cmd = AssistantCommandParser.parse("Notify Kutral when I reach Chengalpattu within 500m")
        assertTrue(cmd is AssistantCommand.CompoundSetup)
        val setup = cmd as AssistantCommand.CompoundSetup
        assertEquals(listOf("Kutral"), setup.contactQueries)
        assertEquals("Chengalpattu", setup.destinationQuery)
        assertEquals(500, setup.radiusMeters)
        assertTrue(setup.startMonitoring)
    }

    @Test
    fun parseNaturalAndMultiContactCompoundCommands() {
        val multi = AssistantCommandParser.parse("Send SMS to Raihaan and Sharukesh when I reach VIT Chennai")
        assertTrue(multi is AssistantCommand.CompoundSetup)
        val mSetup = multi as AssistantCommand.CompoundSetup
        assertEquals(listOf("Raihaan", "Sharukesh"), mSetup.contactQueries)
        assertEquals("VIT Chennai", mSetup.destinationQuery)

        val atForm = AssistantCommandParser.parse("Inform my friend ryan at Madurai Junction")
        assertTrue(atForm is AssistantCommand.CompoundSetup)
        val aSetup = atForm as AssistantCommand.CompoundSetup
        assertEquals(listOf("my friend ryan"), aSetup.contactQueries)
        assertEquals("Madurai Junction", aSetup.destinationQuery)
    }

    @Test
    fun parseRadiusAndDoorstepCommands() {
        assertEquals(AssistantCommand.SetRadius(200), AssistantCommandParser.parse("Set radius to 200m"))
        assertEquals(AssistantCommand.SetRadius(2000), AssistantCommandParser.parse("radius 2 km"))
        assertEquals(AssistantCommand.SetRadius(150), AssistantCommandParser.parse("doorstep mode"))
    }

    @Test
    fun parseBookmarkAndLocationCommands() {
        assertEquals(
            AssistantCommand.SaveBookmark("Kumudam Block"),
            AssistantCommandParser.parse("Save this place as Kumudam Block")
        )
        assertEquals(AssistantCommand.WhereAmI, AssistantCommandParser.parse("Where am I?"))
        assertEquals(AssistantCommand.UseCurrentLocation, AssistantCommandParser.parse("use my current location"))
        assertEquals(AssistantCommand.CheckStatus, AssistantCommandParser.parse("check gps accuracy"))
    }

    @Test
    fun parseStartStopAndSmsCommands() {
        assertEquals(AssistantCommand.StartMonitoring, AssistantCommandParser.parse("start monitoring"))
        assertEquals(AssistantCommand.StopMonitoring, AssistantCommandParser.parse("stop tracking"))
        assertEquals(AssistantCommand.SendTestSms, AssistantCommandParser.parse("send test sms"))
    }

    @Test
    fun parseSmsFollowUpsAsConversationInsteadOfDestinations() {
        for (reply in listOf("yes received", "Yes, it is received.", "Yeah, they got it!", "It was delivered")) {
            assertEquals(AssistantCommand.Conversation(ConversationReply.SMS_RECEIVED), AssistantCommandParser.parse(reply))
        }
        for (reply in listOf("No, they didn't receive the test SMS.", "It has not been received yet")) {
            assertEquals(AssistantCommand.Conversation(ConversationReply.SMS_NOT_RECEIVED), AssistantCommandParser.parse(reply))
        }
        assertEquals(AssistantCommand.Conversation(ConversationReply.SMS_DELIVERY_QUESTION), AssistantCommandParser.parse("Did they get it?"))
        assertEquals(AssistantCommand.Conversation(ConversationReply.YES), AssistantCommandParser.parse("yes"))
        assertEquals(AssistantCommand.Conversation(ConversationReply.NO), AssistantCommandParser.parse("no, not yet"))
        assertEquals(AssistantCommand.Conversation(ConversationReply.THANKS), AssistantCommandParser.parse("thank you!"))
        assertEquals(AssistantCommand.SetDestination("VIT Chennai", explicit = false), AssistantCommandParser.parse("VIT Chennai"))
    }

    @Test
    fun parseFollowUpsThatReferToEarlierChat() {
        assertEquals(AssistantCommand.PickSuggestedPlace(1), AssistantCommandParser.parse("Use the second one"))
        assertEquals(AssistantCommand.RecallLastRequest, AssistantCommandParser.parse("What did I just ask?"))
        assertEquals(AssistantCommand.DirectionsToDestination, AssistantCommandParser.parse("Directions to it"))
        assertEquals(AssistantCommand.Conversation(ConversationReply.UNHANDLED_QUESTION), AssistantCommandParser.parse("Tell me more"))
    }

    @Test
    fun parseCoordinatesAndContact() {
        val coordCmd = AssistantCommandParser.parse("12.56489, 80.12296")
        assertTrue(coordCmd is AssistantCommand.SetDestination)
        assertEquals(AssistantCommand.SetContact(listOf("Mom")), AssistantCommandParser.parse("notify Mom"))
    }

    @Test
    fun fuzzyContactMatcher_resolvesIndianAndFriendNames() {
        val contacts = listOf(
            "Kutral" to "+12025550100",
            "Raihaan Campus" to "+12025550101",
            "Sharukesh Pillai" to "+12025550102",
            "Karthik" to "+12025550103",
            "Amma" to "+12025550104"
        )

        // Kutral variations (including "kutralam")
        for (heard in listOf("control", "kuthral", "kutralam")) {
            val m = ContactMatcher.findBestMatches(heard, contacts)
            assertTrue("Expected '$heard' to match Kutral", m.isNotEmpty())
            assertEquals("Failed for '$heard'", "Kutral", m.first().name)
            assertTrue("Score too low for '$heard': ${m.first().score}", m.first().score >= 0.60)
        }

        // Raihaan variations
        for (heard in listOf("raihaan", "raihan", "ryan", "rayan", "rehan", "ray on", "my friend ryan")) {
            val m = ContactMatcher.findBestMatches(heard, contacts)
            assertTrue("Expected '$heard' to match Raihaan Campus", m.isNotEmpty())
            assertEquals("Failed for '$heard'", "Raihaan Campus", m.first().name)
            assertTrue("Score too low for '$heard': ${m.first().score}", m.first().score >= 0.60)
        }

        // Sharukesh variations
        for (heard in listOf("sharukesh", "sharukh", "shahrukh", "sarukesh", "charu kesh", "share cash", "sha rukesh")) {
            val m = ContactMatcher.findBestMatches(heard, contacts)
            assertTrue("Expected '$heard' to match Sharukesh Pillai", m.isNotEmpty())
            assertEquals("Failed for '$heard'", "Sharukesh Pillai", m.first().name)
            assertTrue("Score too low for '$heard': ${m.first().score}", m.first().score >= 0.60)
        }

        // Karthik split words
        val karthik = ContactMatcher.findBestMatches("car thick", contacts)
        assertEquals("Karthik", karthik.first().name)
        assertTrue(karthik.first().score >= 0.60)
    }
}
