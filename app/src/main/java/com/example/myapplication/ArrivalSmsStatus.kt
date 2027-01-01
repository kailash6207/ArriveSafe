package com.example.myapplication

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal data class ArrivalSmsStatus(
    val attemptId: String,
    val recipients: List<String>,
    val updatedAt: Long,
    val failureReason: String? = null
) {
    val sentCount: Int get() = recipients.count { parts -> parts.all { it == SENT } }
    val failedCount: Int get() = recipients.count { FAILED in it }
    val pendingCount: Int get() = recipients.size - sentCount - failedCount

    fun recordPart(
        recipientIndex: Int,
        partIndex: Int,
        failure: String?,
        time: Long
    ): ArrivalSmsStatus {
        val parts = recipients.getOrNull(recipientIndex) ?: return this
        if (parts.getOrNull(partIndex) != PENDING) return this
        val updatedParts = parts.replaceRange(partIndex, partIndex + 1, if (failure == null) "$SENT" else "$FAILED")
        val updatedRecipients = recipients.toMutableList().apply { this[recipientIndex] = updatedParts }
        return copy(recipients = updatedRecipients, updatedAt = time, failureReason = failureReason ?: failure)
    }

    fun putInto(editor: SharedPreferences.Editor): SharedPreferences.Editor {
        val json = JSONObject()
            .put("attempt", attemptId)
            .put("recipients", JSONArray(recipients))
            .put("updated_at", updatedAt)
            .put("failure", failureReason)
        return editor.putString(KEY, json.toString())
    }

    companion object {
        const val KEY = "arrival_sms_status"
        const val LEGACY_TIME_KEY = "last_arrival_sms_time"
        const val PENDING = '?'
        const val FAILED = 'F'
        private const val SENT = 'S'

        fun load(prefs: SharedPreferences): ArrivalSmsStatus? {
            val value = prefs.getString(KEY, null) ?: return null
            return try {
                val json = JSONObject(value)
                val recipients = json.getJSONArray("recipients")
                ArrivalSmsStatus(
                    attemptId = json.getString("attempt"),
                    recipients = List(recipients.length()) { recipients.getString(it) },
                    updatedAt = json.getLong("updated_at"),
                    failureReason = json.optString("failure").ifBlank { null }
                )
            } catch (_: JSONException) {
                null
            }
        }
    }
}
