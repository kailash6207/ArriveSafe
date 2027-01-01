package com.example.myapplication

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.util.Log
import java.util.UUID

object SmsSender {
    fun defaultArrivalMessage(name: String): String =
        name.trim().takeIf { it.isNotEmpty() }?.let { "I've arrived at $it safely!" } ?: "I've arrived safely!"

    fun messageAfterRename(message: String, oldName: String, newName: String): String =
        if (message.isBlank() || message == defaultArrivalMessage(oldName) || message == defaultArrivalMessage("")) {
            defaultArrivalMessage(newName)
        } else {
            message
        }

    fun arrivalText(name: String, message: String): String {
        val destination = name.trim()
        val text = message.trim()
        if (text.isEmpty() || text == defaultArrivalMessage("")) return defaultArrivalMessage(destination)
        if (destination.isEmpty()) return text
        if (text.startsWith("I've arrived at ") && text.endsWith(" safely!") && '\n' !in text)
            return defaultArrivalMessage(destination)
        if (text.contains(destination)) return text
        return "$text\nDestination: $destination"
    }

    fun latestTripMessage(context: Context, lat: Double, lon: Double, fallback: String): String {
        val prefs = SecurePreferences.get(context)
        if (prefs.getString("last_lat", null) != LocationHelper.formatCoord(lat) ||
            prefs.getString("last_lon", null) != LocationHelper.formatCoord(lon)
        ) return fallback
        return arrivalText(prefs.getString("last_dest_name", null).orEmpty(),
            prefs.getString("last_message", null) ?: fallback)
    }

    private fun getSmsManager(context: Context): SmsManager {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val defaultSmsSubId = SubscriptionManager.getDefaultSmsSubscriptionId()
                if (defaultSmsSubId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                    SmsManager.getSmsManagerForSubscriptionId(defaultSmsSubId)
                } else {
                    context.getSystemService(SmsManager::class.java) ?: SmsManager.getDefault()
                }
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
        } catch (_: Exception) {
            @Suppress("DEPRECATION")
            SmsManager.getDefault()
        }
    }

    private fun buildSentIntent(
        context: Context,
        phone: String,
        dispatchId: String,
        partIndex: Int,
        recipientIndex: Int?
    ): PendingIntent {
        val intent = Intent(context, SmsStatusReceiver::class.java).apply {
            data = Uri.parse("arrivesafe-sms:$dispatchId/${recipientIndex ?: "test"}/$partIndex")
            putExtra("phone", phone)
            if (recipientIndex != null) {
                putExtra("arrival_attempt", dispatchId)
                putExtra("recipient_index", recipientIndex)
                putExtra("part_index", partIndex)
            }
        }
        return PendingIntent.getBroadcast(
            context,
            0,
            intent,
            PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private data class PreparedSms(val phone: String, val parts: ArrayList<String>)

    private fun prepareSms(manager: SmsManager, phone: String, message: String): PreparedSms {
        val cleanPhone = phone.replace(Regex("[^0-9+]"), "")
        require(cleanPhone.isNotEmpty()) { "Empty SMS recipient" }
        val parts = manager.divideMessage(message.trim().ifEmpty { "I've arrived safely!" })
        require(parts.isNotEmpty()) { "Empty SMS message" }
        return PreparedSms(cleanPhone, parts)
    }

    private fun queueSms(
        context: Context,
        manager: SmsManager,
        sms: PreparedSms,
        dispatchId: String,
        recipientIndex: Int? = null
    ) {
        val sentIntents = ArrayList(sms.parts.indices.map { partIndex ->
            buildSentIntent(context, sms.phone, dispatchId, partIndex, recipientIndex)
        })
        try {
            if (sms.parts.size > 1) {
                manager.sendMultipartTextMessage(sms.phone, null, sms.parts, sentIntents, null)
            } else {
                manager.sendTextMessage(sms.phone, null, sms.parts.single(), sentIntents.single(), null)
            }
        } catch (e: Exception) {
            sentIntents.forEach { it.cancel() }
            throw e
        }
        Log.d("SmsSender", "SMS queued via SmsManager (${sms.parts.size} part(s))")
    }

    fun sendSms(context: Context, phoneNumber: String, message: String): Boolean {
        return try {
            val manager = getSmsManager(context)
            queueSms(context, manager, prepareSms(manager, phoneNumber, message), UUID.randomUUID().toString())
            true
        } catch (e: Exception) {
            Log.e("SmsSender", "SMS send failed (${e.javaClass.simpleName})")
            false
        }
    }

    /**
     * Dispatches the arrival SMS once per monitoring trip, preventing duplicate sends when
     * ArrivalService, GeofenceBroadcastReceiver, and ArrivalWatchdogReceiver fire concurrently.
     * Only marks the trip completed if at least one SMS was successfully queued.
     */
    @Synchronized
    fun sendArrivalSmsOnce(context: Context, phoneNumber: String, message: String): Boolean {
        val prefs = SecurePreferences.get(context)

        if (prefs.getBoolean("trip_sms_sent", false)) {
            Log.d("SmsSender", "Duplicate arrival SMS suppressed (already sent for current trip)")
            return false
        }

        val recipients = phoneNumber.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (recipients.isEmpty()) {
            Log.e("SmsSender", "No valid recipients")
            return false
        }

        val manager = runCatching { getSmsManager(context) }.getOrNull()
        val messages = recipients.map { recipient ->
            manager?.let { runCatching { prepareSms(it, recipient, message) }.getOrNull() }
        }
        val attemptId = UUID.randomUUID().toString()
        val attemptTime = System.currentTimeMillis()
        val parts = messages.map { sms ->
            sms?.let { ArrivalSmsStatus.PENDING.toString().repeat(it.parts.size) } ?: ArrivalSmsStatus.FAILED.toString()
        }.toMutableList()
        val attempt = ArrivalSmsStatus(
            attemptId = attemptId,
            recipients = parts.toList(),
            updatedAt = attemptTime,
            failureReason = if (messages.any { it == null }) "The phone could not prepare the SMS." else null
        )
        attempt.putInto(prefs.edit()).apply()

        var anyQueued = false
        var failureReason = attempt.failureReason
        messages.forEachIndexed { index, sms ->
            if (sms != null && manager != null) {
                try {
                    queueSms(context, manager, sms, attemptId, index)
                    anyQueued = true
                } catch (e: Exception) {
                    parts[index] = ArrivalSmsStatus.FAILED.toString()
                    failureReason = failureReason ?: if (e is SecurityException) {
                        "Check ArriveSafe’s SMS permission."
                    } else {
                        "The phone could not queue the SMS. Check the SIM and mobile service."
                    }
                    Log.e("SmsSender", "Arrival SMS could not be queued (${e.javaClass.simpleName})")
                }
            }
        }

        val editor = prefs.edit()
        attempt.copy(recipients = parts, failureReason = failureReason).putInto(editor)
        if (anyQueued) {
            editor
                .putBoolean("trip_sms_sent", true)
                .putLong(ArrivalSmsStatus.LEGACY_TIME_KEY, attemptTime)
                .putBoolean("is_active", false)
        }
        editor.apply()
        if (anyQueued) ArrivalAlertHelper.triggerArrivalAlert(context)
        else {
            Log.e("SmsSender", "All SMS dispatch attempts failed; keeping trip active for retry")
        }
        return anyQueued
    }

    @Synchronized
    fun recordArrivalSmsResult(context: Context, intent: Intent, failure: String?) {
        val attemptId = intent.getStringExtra("arrival_attempt") ?: return
        val prefs = SecurePreferences.get(context)
        val status = ArrivalSmsStatus.load(prefs)?.takeIf { it.attemptId == attemptId } ?: return
        val updated = status.recordPart(
            recipientIndex = intent.getIntExtra("recipient_index", -1),
            partIndex = intent.getIntExtra("part_index", -1),
            failure = failure,
            time = System.currentTimeMillis()
        )
        if (updated != status) updated.putInto(prefs.edit()).apply()
    }
}
