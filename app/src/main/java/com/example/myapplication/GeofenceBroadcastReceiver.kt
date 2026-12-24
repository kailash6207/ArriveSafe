package com.example.myapplication

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.Location
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.Granularity
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class GeofenceBroadcastReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val geofencingEvent = GeofencingEvent.fromIntent(intent) ?: return

        if (geofencingEvent.hasError()) {
            Log.e("GeofenceReceiver", "Geofencing error: ${geofencingEvent.errorCode}")
            return
        }

        if (geofencingEvent.geofenceTransition != Geofence.GEOFENCE_TRANSITION_ENTER) {
            return
        }

        val prefs = SecurePreferences.get(context)
        if (!prefs.getBoolean("is_active", false) || prefs.getBoolean("trip_sms_sent", false)) {
            Log.d("GeofenceReceiver", "Ignoring geofence event: monitoring is inactive or SMS already sent")
            return
        }

        val phoneNumber = intent.getStringExtra("phone_number")?.ifEmpty { null }
            ?: prefs.getString("all_phones", "")?.ifEmpty { null }
            ?: prefs.getString("last_phone", "") ?: ""
        var message = intent.getStringExtra("message")?.ifEmpty { null }
            ?: prefs.getString("last_message", "I've arrived safely!") ?: "I've arrived safely!"
        val includeTime = intent.getBooleanExtra("include_time", prefs.getBoolean("include_time", true))
        val includeBattery = intent.getBooleanExtra("include_battery", prefs.getBoolean("include_battery", true))
        val includeMapsLink = intent.getBooleanExtra("include_maps_link", prefs.getBoolean("include_maps_link", true))
        val destLat = if (intent.hasExtra("latitude")) intent.getDoubleExtra("latitude", 0.0)
            else prefs.getString("last_lat", "0.0")?.toDoubleOrNull() ?: 0.0
        val destLon = if (intent.hasExtra("longitude")) intent.getDoubleExtra("longitude", 0.0)
            else prefs.getString("last_lon", "0.0")?.toDoubleOrNull() ?: 0.0
        val targetRadius = intent.getFloatExtra(
            "target_radius",
            prefs.getString("last_radius", "350")?.toFloatOrNull() ?: 350f
        )
        val destName = intent.getStringExtra("dest_name")
            ?: prefs.getString("last_dest_name", "Destination") ?: "Destination"
        val notifyAlreadyThere = prefs.getBoolean("notify_already_there", false)

        val actualLocation = geofencingEvent.triggeringLocation
        val hasTrustedTriggerFix = actualLocation != null &&
            destLat != 0.0 && destLon != 0.0 &&
            LocationHelper.isLocationUsable(actualLocation, maxAgeMillis = 30_000L, maxAccuracyMeters = 120f)

        if (hasTrustedTriggerFix && actualLocation != null) {
            val handled = evaluateAndHandle(
                context = context,
                prefs = prefs,
                location = actualLocation,
                destLat = destLat,
                destLon = destLon,
                targetRadius = targetRadius,
                destName = destName,
                phoneNumber = phoneNumber,
                baseMessage = message,
                includeTime = includeTime,
                includeBattery = includeBattery,
                includeMapsLink = includeMapsLink,
                notifyAlreadyThere = notifyAlreadyThere
            )
            if (!handled) {
                startPrecisionService(
                    context, destLat, destLon, targetRadius, destName,
                    phoneNumber, message, includeTime, includeBattery, includeMapsLink, notifyAlreadyThere
                )
            }
            return
        }

        // Triggering location is missing, stale, or coarse (>120m): verify with a live high-accuracy fix
        val pendingResult = goAsync()
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = powerManager?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "ArriveSafe:GeofenceVerifyWakeLock"
        )?.apply {
            setReferenceCounted(false)
            acquire(12_000L)
        }

        fun finishAsync() {
            try {
                if (wakeLock?.isHeld == true) wakeLock.release()
            } catch (_: Exception) {}
            try {
                pendingResult.finish()
            } catch (_: Exception) {}
        }

        val fusedClient = LocationServices.getFusedLocationProviderClient(context)
        val req = CurrentLocationRequest.Builder()
            .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
            .setGranularity(Granularity.GRANULARITY_FINE)
            .setMaxUpdateAgeMillis(3_000L)
            .setDurationMillis(8_000L)
            .build()

        @SuppressLint("MissingPermission")
        fun runVerify() {
            try {
                fusedClient.getCurrentLocation(req, null)
                    .addOnSuccessListener { verifiedLoc ->
                        val isUsable = verifiedLoc != null &&
                            destLat != 0.0 && destLon != 0.0 &&
                            LocationHelper.isLocationUsable(verifiedLoc, maxAgeMillis = 30_000L, maxAccuracyMeters = 120f)
                        val confirmed = if (isUsable && verifiedLoc != null) {
                            evaluateAndHandle(
                                context = context,
                                prefs = prefs,
                                location = verifiedLoc,
                                destLat = destLat,
                                destLon = destLon,
                                targetRadius = targetRadius,
                                destName = destName,
                                phoneNumber = phoneNumber,
                                baseMessage = message,
                                includeTime = includeTime,
                                includeBattery = includeBattery,
                                includeMapsLink = includeMapsLink,
                                notifyAlreadyThere = prefs.getBoolean("notify_already_there", false)
                            )
                        } else false

                        if (!confirmed) {
                            startPrecisionService(
                                context, destLat, destLon, targetRadius, destName,
                                phoneNumber, message, includeTime, includeBattery, includeMapsLink, notifyAlreadyThere
                            )
                        }
                        finishAsync()
                    }
                    .addOnFailureListener {
                        startPrecisionService(
                            context, destLat, destLon, targetRadius, destName,
                            phoneNumber, message, includeTime, includeBattery, includeMapsLink, notifyAlreadyThere
                        )
                        finishAsync()
                    }
            } catch (_: Exception) {
                startPrecisionService(
                    context, destLat, destLon, targetRadius, destName,
                    phoneNumber, message, includeTime, includeBattery, includeMapsLink, notifyAlreadyThere
                )
                finishAsync()
            }
        }
        runVerify()
    }

    private fun startPrecisionService(
        context: Context,
        destLat: Double,
        destLon: Double,
        targetRadius: Float,
        destName: String,
        phoneNumber: String,
        message: String,
        includeTime: Boolean,
        includeBattery: Boolean,
        includeMapsLink: Boolean,
        notifyAlreadyThere: Boolean
    ) {
        try {
            ArrivalService.start(
                context = context,
                destLat = destLat,
                destLon = destLon,
                radius = targetRadius,
                destName = destName,
                phoneNumber = phoneNumber,
                message = message,
                includeTime = includeTime,
                includeBattery = includeBattery,
                includeMapsLink = includeMapsLink,
                notifyIfAlreadyThere = notifyAlreadyThere
            )
        } catch (_: Exception) {}
    }

    private fun evaluateAndHandle(
        context: Context,
        prefs: android.content.SharedPreferences,
        location: Location,
        destLat: Double,
        destLon: Double,
        targetRadius: Float,
        destName: String,
        phoneNumber: String,
        baseMessage: String,
        includeTime: Boolean,
        includeBattery: Boolean,
        includeMapsLink: Boolean,
        notifyAlreadyThere: Boolean
    ): Boolean {
        if (!prefs.getBoolean("is_active", false) || prefs.getBoolean("trip_sms_sent", false)) return true
        val previousWasOutside = prefs.getBoolean("was_outside", false)
        val distanceMeters = LocationHelper.distanceMeters(
            location.latitude, location.longitude,
            destLat, destLon
        )
        val accuracy = if (location.hasAccuracy() && location.accuracy > 0f) location.accuracy else null
        val eval = ArrivalEvaluator.evaluate(
            distanceMeters = distanceMeters,
            locationAccuracyMeters = accuracy,
            targetRadius = targetRadius,
            previousWasOutside = previousWasOutside,
            notifyIfAlreadyThere = notifyAlreadyThere
        )

        if (eval.wasOutside != previousWasOutside) {
            prefs.edit().putBoolean("was_outside", eval.wasOutside).apply()
        }

        if (!eval.shouldTrigger ||
            (eval.effectiveRadius == 150f && !ArrivalEvaluator.canConfirmWithSingleFix(eval, accuracy))
        ) {
            Log.d(
                "GeofenceReceiver",
                "Geofence entered outer ring (${distanceMeters.toInt()}m, acc=${accuracy?.toInt() ?: -1}m), " +
                "deferring to ArrivalService for exact ${eval.effectiveRadius.toInt()}m precision"
            )
            return false
        }

        var message = SmsSender.latestTripMessage(context, destLat, destLon, baseMessage)
        if (includeTime) {
            val currentTime = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
            if (!message.contains("(Reached at")) {
                message += " (Reached at $currentTime)"
            }
        }

        if (includeBattery) {
            val battery = BatteryHelper.getBatteryPercentage(context)
            if (battery != null) {
                message += "\n🔋 Battery: $battery%"
            }
        }

        if (includeMapsLink) {
            val finalLat = if (location.latitude != 0.0) location.latitude else destLat
            val finalLon = if (location.longitude != 0.0) location.longitude else destLon

            if (finalLat != 0.0 && finalLon != 0.0) {
                val formattedLat = String.format(Locale.US, "%.6f", finalLat)
                val formattedLon = String.format(Locale.US, "%.6f", finalLon)
                val mapsUrl = "https://maps.google.com/?q=$formattedLat,$formattedLon"
                message += "\n📍 Location: $mapsUrl"
            }
        }

        if (phoneNumber.isNotEmpty()) {
            Log.d("GeofenceReceiver", "Geofence ENTER confirmed (accuracy=${accuracy?.toInt()}m)")
            val sent = SmsSender.sendArrivalSmsOnce(context, phoneNumber, message)
            val alreadySent = prefs.getBoolean("trip_sms_sent", false)

            if (sent) {
                showArrivalNotification(context, phoneNumber, message)
            }

            if (sent || alreadySent) {
                try {
                    ArrivalWatchdogReceiver.cancel(context)
                    GeofenceManager(context).removeAllGeofences()
                    ArrivalService.stop(context)
                    prefs.edit()
                        .putBoolean("is_active", false)
                        .putBoolean("was_outside", false)
                        .apply()
                } catch (e: Exception) {
                    Log.e("GeofenceReceiver", "Failed to cleanup geofence: ${e.message}")
                }
                return true
            }
        } else {
            Log.e("GeofenceReceiver", "No phone number found in intent or prefs")
        }
        return false
    }

    private fun showArrivalNotification(context: Context, phoneNumber: String, message: String) {
        try {
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channelId = "arrival_alert_channel"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    channelId,
                    "Arrival Alerts",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Alerts when arrival SMS is sent to your emergency contact"
                }
                notificationManager.createNotificationChannel(channel)
            }

            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                0,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("ArriveSafe: Arrival SMS Sent!")
                .setContentText("Arrival SMS queued for $phoneNumber.")
                .setStyle(NotificationCompat.BigTextStyle().bigText("Sent to $phoneNumber:\n$message"))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            notificationManager.notify(2001, notification)
        } catch (e: Exception) {
            Log.e("GeofenceReceiver", "Error displaying notification: ${e.message}")
        }
    }
}
