package com.example.myapplication

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.util.Log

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

    private fun buildSentIntent(context: Context, phone: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, SmsStatusReceiver::class.java).apply {
            putExtra("phone", phone)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * Sends an SMS to the given recipient, handling multi-part messages
     * and sanitizing any formatting (spaces, hyphens, parentheses).
     */
    fun sendSms(context: Context, phoneNumber: String, message: String): Boolean {
        try {
            val cleanPhone = phoneNumber.replace(Regex("[^0-9+]"), "")
            if (cleanPhone.isEmpty()) {
                Log.e("SmsSender", "Cannot send SMS: phone number is empty after sanitization")
                return false
            }
            val finalMsg = message.trim().ifEmpty { "I've arrived safely!" }
            val smsManager = getSmsManager(context)
            val parts = smsManager.divideMessage(finalMsg)
            val baseReqCode = cleanPhone.hashCode()

            if (parts.size > 1) {
                val sentIntents = ArrayList<PendingIntent>(parts.size)
                for (i in parts.indices) {
                    sentIntents.add(buildSentIntent(context, cleanPhone, baseReqCode + i))
                }
                smsManager.sendMultipartTextMessage(cleanPhone, null, parts, sentIntents, null)
            } else {
                val sentIntent = buildSentIntent(context, cleanPhone, baseReqCode)
                smsManager.sendTextMessage(cleanPhone, null, finalMsg, sentIntent, null)
            }
            Log.d("SmsSender", "SMS queued via SmsManager (${parts.size} part(s))")
            return true
        } catch (e: Exception) {
            Log.e("SmsSender", "SMS send failed (${e.javaClass.simpleName})")
            return false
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

        var anySuccess = false
        for (recipient in recipients) {
            if (sendSms(context, recipient, message)) {
                anySuccess = true
            }
        }

        if (anySuccess) {
            prefs.edit()
                .putBoolean("trip_sms_sent", true)
                .putLong("last_arrival_sms_time", System.currentTimeMillis())
                .putBoolean("is_active", false)
                .apply()
            ArrivalAlertHelper.triggerArrivalAlert(context)
        } else {
            Log.e("SmsSender", "All SMS dispatch attempts failed; keeping trip active for retry")
        }
        return anySuccess
    }
}
