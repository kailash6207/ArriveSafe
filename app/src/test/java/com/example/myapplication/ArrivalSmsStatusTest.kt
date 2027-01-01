package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Test

class ArrivalSmsStatusTest {
    @Test
    fun onlyMarksRecipientSentAfterAllPartsSucceed() {
        val initial = ArrivalSmsStatus("trip", listOf("??", "??"), updatedAt = 1)
        val sending = initial.recordPart(0, 1, failure = null, time = 2)
        assertEquals(0, sending.sentCount)
        assertEquals(2, sending.pendingCount)

        val partialFailure = sending
            .recordPart(0, 0, failure = null, time = 3)
            .recordPart(1, 0, failure = "No cellular service", time = 4)
            .recordPart(1, 1, failure = null, time = 5)
        assertEquals(1, partialFailure.sentCount)
        assertEquals(1, partialFailure.failedCount)
        assertEquals(0, partialFailure.pendingCount)
        assertEquals("No cellular service", partialFailure.failureReason)
    }

    @Test
    fun ignoresDuplicateAndOutOfRangeCallbacks() {
        val sent = ArrivalSmsStatus("trip", listOf("?"), updatedAt = 1)
            .recordPart(0, 0, failure = null, time = 2)
        assertEquals(sent, sent.recordPart(0, 0, failure = "Duplicate", time = 3))
        assertEquals(sent, sent.recordPart(0, 1, failure = null, time = 3))
        assertEquals(sent, sent.recordPart(1, 0, failure = null, time = 3))
    }
}
