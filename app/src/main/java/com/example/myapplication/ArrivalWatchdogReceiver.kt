package com.example.myapplication

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.Location
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.Granularity
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * High-reliability background watchdog receiver that periodically wakes the CPU
 * from Android Doze during long multi-hour journeys to guarantee arrival detection
 * never stalls even if the screen is off for hours.
 */
class ArrivalWatchdogReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        nextCheckElapsedMillis = Long.MAX_VALUE
        val prefs = SecurePreferences.get(context)
        val isActive = prefs.getBoolean("is_active", false)
        if (!isActive || prefs.getBoolean("trip_sms_sent", false)) {
            cancel(context)
            return
        }

        val destLat = prefs.getString("last_lat", "0.0")?.toDoubleOrNull() ?: 0.0
        val destLon = prefs.getString("last_lon", "0.0")?.toDoubleOrNull() ?: 0.0
        val radius = prefs.getString("last_radius", "350")?.toFloatOrNull() ?: 350f
        val destName = prefs.getString("last_dest_name", "Destination") ?: "Destination"
        val phoneNumber = prefs.getString("all_phones", "")?.ifEmpty {
            prefs.getString("last_phone", "")
        } ?: ""
        val baseMessage = prefs.getString("last_message", "I've arrived safely!") ?: "I've arrived safely!"
        val includeTime = prefs.getBoolean("include_time", true)
        val includeBattery = prefs.getBoolean("include_battery", true)
        val includeMapsLink = prefs.getBoolean("include_maps_link", true)

        if (destLat == 0.0 || destLon == 0.0 || phoneNumber.isEmpty()) {
            cancel(context)
            return
        }

        val pendingResult = goAsync()
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = powerManager?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "ArriveSafe:WatchdogWakeLock"
        )?.apply {
            setReferenceCounted(false)
            acquire(15_000L)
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
        val request = CurrentLocationRequest.Builder()
            .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
            .setGranularity(Granularity.GRANULARITY_FINE)
            .setMaxUpdateAgeMillis(3_000L)
            .setDurationMillis(10_000L)
            .build()

        @SuppressLint("MissingPermission")
        fusedClient.getCurrentLocation(request, null)
            .addOnSuccessListener { freshLoc ->
                if (freshLoc != null && LocationHelper.isLocationUsable(
                        freshLoc,
                        maxAgeMillis = 30_000L,
                        maxAccuracyMeters = LocationAccuracyFilter.MAX_LIVE_TRACKING_ACCURACY_METERS
                    )
                ) {
                    evaluateWatchdogLocation(
                        context, freshLoc, destLat, destLon, radius, destName,
                        phoneNumber, baseMessage, includeTime, includeBattery,
                        includeMapsLink
                    )
                    finishAsync()
                } else {
                    fusedClient.lastLocation.addOnSuccessListener { lastLoc ->
                        if (lastLoc != null && LocationHelper.isLocationUsable(
                                lastLoc,
                                maxAgeMillis = 30_000L,
                                maxAccuracyMeters = 200f
                            )
                        ) {
                            evaluateWatchdogLocation(
                                context, lastLoc, destLat, destLon, radius, destName,
                                phoneNumber, baseMessage, includeTime, includeBattery,
                                includeMapsLink
                            )
                        } else {
                            Log.d("ArrivalWatchdog", "Watchdog skipped coarse/stale fix; rescheduling.")
                            scheduleNext(context, 3_000f)
                        }
                        finishAsync()
                    }.addOnFailureListener {
                        scheduleNext(context, 3_000f)
                        finishAsync()
                    }
                }
            }
            .addOnFailureListener {
                scheduleNext(context, 3_000f)
                finishAsync()
            }
    }

    private fun evaluateWatchdogLocation(
        context: Context,
        location: Location,
        destLat: Double,
        destLon: Double,
        radius: Float,
        destName: String,
        phoneNumber: String,
        baseMessage: String,
        includeTime: Boolean,
        includeBattery: Boolean,
        includeMapsLink: Boolean
    ) {
        val distanceMeters = LocationHelper.distanceMeters(
            location.latitude, location.longitude, destLat, destLon
        )
        val speed = if (location.hasSpeed()) location.speed else 0f
        val accuracy = if (location.hasAccuracy()) location.accuracy else null

        val prefs = SecurePreferences.get(context)
        if (!prefs.getBoolean("is_active", false) || prefs.getBoolean("trip_sms_sent", false)) return
        val previousWasOutside = prefs.getBoolean("was_outside", false)
        val notifyAlreadyThere = prefs.getBoolean("notify_already_there", false)

        val eval = ArrivalEvaluator.evaluate(
            distanceMeters = distanceMeters,
            locationAccuracyMeters = accuracy,
            targetRadius = radius,
            previousWasOutside = previousWasOutside,
            notifyIfAlreadyThere = notifyAlreadyThere
        )

        if (eval.wasOutside != previousWasOutside) {
            prefs.edit().putBoolean("was_outside", eval.wasOutside).apply()
        }

        val waitingToArm = eval.isWithinArrivalZone && !eval.wasOutside && !notifyAlreadyThere
        TripTrackerState.update(distanceMeters, speed, accuracy, waitingToArm, LocationHelper.fixElapsedMillis(location))

        Log.d(
            "ArrivalWatchdog",
            "Watchdog ping: distance = ${distanceMeters.toInt()}m " +
            "(acc=${accuracy?.toInt() ?: -1}m, effectiveRadius=${eval.effectiveRadius.toInt()}m, " +
            "wasOutside=${eval.wasOutside}, shouldTrigger=${eval.shouldTrigger})"
        )

        val hasStrictConfirmAccuracy = if (eval.effectiveRadius == 150f) {
            ArrivalEvaluator.canConfirmWithSingleFix(eval, accuracy)
        } else {
            accuracy != null && (accuracy <= 100f || (accuracy <= 150f && distanceMeters <= eval.effectiveRadius * 0.7f))
        }

        if (eval.shouldTrigger && hasStrictConfirmAccuracy) {
            Log.d("ArrivalWatchdog", "Arrival triggered by watchdog at ${distanceMeters.toInt()}m <= ${eval.effectiveRadius.toInt()}m (acc=${accuracy?.toInt()}m)")
            dispatchWatchdogArrival(
                context, location, destLat, destLon, phoneNumber,
                baseMessage, includeTime, includeBattery, includeMapsLink
            )
        } else if (eval.shouldTrigger) {
            // Wake foreground service to confirm with high-precision GPS before firing SMS
            Log.d("ArrivalWatchdog", "Watchdog near zone with marginal accuracy (${accuracy?.toInt() ?: -1}m); waking ArrivalService to confirm.")
            try {
                ArrivalService.start(
                    context = context,
                    destLat = destLat,
                    destLon = destLon,
                    radius = radius,
                    destName = destName,
                    phoneNumber = phoneNumber,
                    message = baseMessage,
                    includeTime = includeTime,
                    includeBattery = includeBattery,
                    includeMapsLink = includeMapsLink,
                    notifyIfAlreadyThere = notifyAlreadyThere
                )
            } catch (_: Exception) {}
            scheduleNext(context, distanceMeters)
        } else {
            scheduleNext(context, distanceMeters)
        }
    }

    private fun dispatchWatchdogArrival(
        context: Context,
        location: Location,
        destLat: Double,
        destLon: Double,
        phoneNumber: String,
        baseMessage: String,
        includeTime: Boolean,
        includeBattery: Boolean,
        includeMapsLink: Boolean
    ) {
        var finalMsg = SmsSender.latestTripMessage(context, destLat, destLon, baseMessage)
            .trim().ifEmpty { "I've arrived safely!" }
        if (includeTime) {
            val currentTime = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
            if (!finalMsg.contains("(Reached at")) {
                finalMsg = "$finalMsg (Reached at $currentTime)"
            }
        }
        if (includeBattery) {
            val battery = BatteryHelper.getBatteryPercentage(context)
            if (battery != null) {
                finalMsg = "$finalMsg\n🔋 Battery: $battery%"
            }
        }
        if (includeMapsLink) {
            val lat = if (location.latitude != 0.0) location.latitude else destLat
            val lon = if (location.longitude != 0.0) location.longitude else destLon
            val mapsUrl = "https://maps.google.com/?q=${String.format(Locale.US, "%.6f,%.6f", lat, lon)}"
            finalMsg = "$finalMsg\n📍 Location: $mapsUrl"
        }

        val sent = SmsSender.sendArrivalSmsOnce(context, phoneNumber, finalMsg)
        val alreadySent = SecurePreferences.get(context)
            .getBoolean("trip_sms_sent", false)

        if (sent) {
            showArrivalNotification(context, phoneNumber, finalMsg)
        }

        if (sent || alreadySent) {
            cancel(context)
            try {
                GeofenceManager(context).removeAllGeofences()
            } catch (_: Exception) {}

            ArrivalService.stop(context)
            SecurePreferences.get(context)
                .edit()
                .putBoolean("is_active", false)
                .putBoolean("was_outside", false)
                .apply()
        } else {
            scheduleNext(context, 60_000f)
        }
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

            notificationManager.notify(3001, notification)
        } catch (e: Exception) {
            Log.e("ArrivalWatchdog", "Notification failed: ${e.message}")
        }
    }

    companion object {
        const val ACTION_WATCHDOG_CHECK = "com.example.myapplication.ACTION_WATCHDOG_CHECK"
        private const val WATCHDOG_REQUEST_CODE = 9911
        private var nextCheckElapsedMillis = Long.MAX_VALUE

        fun scheduleNext(context: Context, distanceMeters: Float) {
            val prefs = SecurePreferences.get(context)
            if (!prefs.getBoolean("is_active", false) || prefs.getBoolean("trip_sms_sent", false)) {
                cancel(context)
                return
            }

            val delayMillis: Long = when {
                distanceMeters > 50_000f -> 15 * 60 * 1000L
                distanceMeters > 15_000f -> 5 * 60 * 1000L
                distanceMeters > 3_000f  -> 2 * 60 * 1000L
                else                     -> 60 * 1000L
            }

            val triggerAtMillis = SystemClock.elapsedRealtime() + delayMillis
            // Location callbacks must not keep pushing an existing watchdog check back.
            if (triggerAtMillis >= nextCheckElapsedMillis) return

            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intent = Intent(context, ArrivalWatchdogReceiver::class.java).apply {
                action = ACTION_WATCHDOG_CHECK
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                WATCHDOG_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            try {
                alarmManager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAtMillis, pendingIntent)
                nextCheckElapsedMillis = triggerAtMillis
                Log.d("ArrivalWatchdog", "Watchdog scheduled in ${delayMillis / 1000}s for distance ${distanceMeters.toInt()}m")
            } catch (e: Exception) {
                Log.e("ArrivalWatchdog", "Failed to schedule alarm: ${e.message}")
            }
        }

        fun cancel(context: Context) {
            nextCheckElapsedMillis = Long.MAX_VALUE
            try {
                val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
                val intent = Intent(context, ArrivalWatchdogReceiver::class.java).apply {
                    action = ACTION_WATCHDOG_CHECK
                }
                val pendingIntent = PendingIntent.getBroadcast(
                    context,
                    WATCHDOG_REQUEST_CODE,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                alarmManager.cancel(pendingIntent)
                Log.d("ArrivalWatchdog", "Watchdog alarm cancelled.")
            } catch (_: Exception) {}
        }
    }
}
