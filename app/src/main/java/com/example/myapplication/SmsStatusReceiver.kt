package com.example.myapplication

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telephony.SmsManager
import android.util.Log
import androidx.core.app.NotificationCompat

/**
 * Receives asynchronous send status for outgoing SMS messages
 * so silent radio/SIM failures are logged and surfaced to the user.
 */
class SmsStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val phone = intent.getStringExtra("phone") ?: "recipient"
        val reason = when (resultCode) {
            Activity.RESULT_OK -> null
            SmsManager.RESULT_ERROR_GENERIC_FAILURE -> "Generic carrier/SIM failure (check SMS balance or SIM status)"
            SmsManager.RESULT_ERROR_RADIO_OFF -> "Cellular radio is turned off (Airplane mode)"
            SmsManager.RESULT_ERROR_NULL_PDU -> "Invalid SMS PDU"
            SmsManager.RESULT_ERROR_NO_SERVICE -> "No cellular network service"
            SmsManager.RESULT_ERROR_LIMIT_EXCEEDED -> "SMS rate limit exceeded"
            else -> "Carrier error code $resultCode"
        }
        SmsSender.recordArrivalSmsResult(context, intent, reason)
        if (reason == null) {
            Log.d("SmsStatusReceiver", "Android confirmed SMS part sent")
            return
        }
        Log.e("SmsStatusReceiver", "SMS send failed: $reason")
        showFailureNotification(context, phone, reason)
    }

    private fun showFailureNotification(context: Context, phone: String, reason: String) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channelId = "arrival_alert_channel"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    channelId,
                    "Arrival Alerts",
                    NotificationManager.IMPORTANCE_HIGH
                )
                nm.createNotificationChannel(channel)
            }
            val notif = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle("ArriveSafe: SMS Failed to $phone")
                .setContentText(reason)
                .setStyle(NotificationCompat.BigTextStyle().bigText("Could not send SMS to $phone: $reason"))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .build()
            nm.notify(4001, notif)
        } catch (e: Exception) {
            Log.e("SmsStatusReceiver", "Failed to show error notification: ${e.message}")
        }
    }
}
