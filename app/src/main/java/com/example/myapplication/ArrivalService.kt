package com.example.myapplication

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.Granularity
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Intelligent adaptive arrival monitoring service.
 * Supports both multi-hour long journeys and local neighborhood trips with
 * high-precision GPS arrival verification and reliable SMS dispatch.
 */
class ArrivalService : Service() {

    enum class TrackingTier(
        val priority: Int,
        val intervalMillis: Long,
        val minUpdateIntervalMillis: Long,
        val minDistanceMeters: Float,
        val label: String
    ) {
        HIGHWAY_CRUISE(
            Priority.PRIORITY_HIGH_ACCURACY,
            intervalMillis = 30_000L,
            minUpdateIntervalMillis = 15_000L,
            minDistanceMeters = 0f,
            label = "Highway Precision"
        ),
        REGIONAL_TRANSIT(
            Priority.PRIORITY_HIGH_ACCURACY,
            intervalMillis = 12_000L,
            minUpdateIntervalMillis = 6_000L,
            minDistanceMeters = 0f,
            label = "Regional Transit"
        ),
        CITY_APPROACH(
            Priority.PRIORITY_HIGH_ACCURACY,
            intervalMillis = 5_000L,
            minUpdateIntervalMillis = 2_500L,
            minDistanceMeters = 0f,
            label = "Approaching Vicinity"
        ),
        LOCAL_VICINITY(
            Priority.PRIORITY_HIGH_ACCURACY,
            intervalMillis = 3_000L,
            minUpdateIntervalMillis = 1_500L,
            minDistanceMeters = 0f,
            label = "Entering Destination Area"
        ),
        FINAL_DOORSTEP(
            Priority.PRIORITY_HIGH_ACCURACY,
            intervalMillis = 1_500L,
            minUpdateIntervalMillis = 750L,
            minDistanceMeters = 0f,
            label = "Doorstep Precision"
        )
    }

    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private var locationCallback: LocationCallback? = null
    private var gpsListener: LocationListener? = null
    private val trackingHandler = Handler(Looper.getMainLooper())
    private val locationExpired = Runnable {
        updateAcquiringNotification(null)
        applyTrackingTier(TrackingTier.FINAL_DOORSTEP)
    }
    private var currentTier: TrackingTier? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var isArrivalTriggered = false
    private var wasOutside = false
    private val confirmationTracker = ArrivalConfirmationTracker(requiredConsecutiveFixes = 2)
    private var lastAcceptedLocation: Location? = null
    private var bestRecentLocation: Location? = null

    // Tracking target params
    private var targetLat: Double = 0.0
    private var targetLon: Double = 0.0
    private var targetRadius: Float = 350f
    private var targetDestName: String = "Destination"
    private var targetPhone: String = ""
    private var targetBaseMessage: String = "I've arrived safely!"
    private var targetIncludeTime: Boolean = true
    private var targetIncludeBattery: Boolean = true
    private var targetIncludeMapsLink: Boolean = true
    private var targetNotifyIfAlreadyThere: Boolean = false

    override fun onCreate() {
        super.onCreate()
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)

        try {
            val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock = powerManager?.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "ArriveSafe:ServiceWakeLock"
            )?.apply {
                setReferenceCounted(false)
                acquire(12 * 3600 * 1000L)
            }
        } catch (e: Exception) {
            Log.w("ArrivalService", "Failed to acquire WakeLock: ${e.message}")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createNotificationChannel()

        val prefs = SecurePreferences.get(this)
        val isActive = prefs.getBoolean("is_active", false)

        val destName = intent?.getStringExtra("dest_name")
            ?: prefs.getString("last_dest_name", "Destination") ?: "Destination"

        val destLat = intent?.getDoubleExtra("dest_lat", 0.0)?.takeIf { it != 0.0 }
            ?: prefs.getString("last_lat", "0.0")?.toDoubleOrNull() ?: 0.0
        val destLon = intent?.getDoubleExtra("dest_lon", 0.0)?.takeIf { it != 0.0 }
            ?: prefs.getString("last_lon", "0.0")?.toDoubleOrNull() ?: 0.0
        val radius = intent?.getFloatExtra("radius", 350f)
            ?: prefs.getString("last_radius", "350")?.toFloatOrNull() ?: 350f
        val phoneNumber = intent?.getStringExtra("phone_number")?.ifEmpty { null }
            ?: prefs.getString("all_phones", "")?.ifEmpty { null }
            ?: prefs.getString("last_phone", "") ?: ""
        val message = intent?.getStringExtra("message")?.ifEmpty { null }
            ?: prefs.getString("last_message", "I've arrived safely!") ?: "I've arrived safely!"
        val includeTime = intent?.getBooleanExtra("include_time", true)
            ?: prefs.getBoolean("include_time", true)
        val includeBattery = intent?.getBooleanExtra("include_battery", true)
            ?: prefs.getBoolean("include_battery", true)
        val includeMapsLink = intent?.getBooleanExtra("include_maps_link", true)
            ?: prefs.getBoolean("include_maps_link", true)
        val notifyIfAlreadyThere = intent?.getBooleanExtra("notify_already_there", false)
            ?: prefs.getBoolean("notify_already_there", false)

        if (isActive && locationCallback != null && targetLat == destLat && targetLon == destLon &&
            targetRadius == radius && targetPhone == phoneNumber && targetDestName == destName
        ) {
            return START_STICKY
        }

        val notification = createNotification("Acquiring precision GPS for $destName...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        if (!isActive) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (destLat != 0.0 && destLon != 0.0 && phoneNumber.isNotEmpty()) {
            targetLat = destLat
            targetLon = destLon
            targetRadius = radius
            targetDestName = destName
            targetPhone = phoneNumber
            targetBaseMessage = message
            targetIncludeTime = includeTime
            targetIncludeBattery = includeBattery
            targetIncludeMapsLink = includeMapsLink
            targetNotifyIfAlreadyThere = notifyIfAlreadyThere

            startAdaptiveTracking()
        } else {
            Log.w("ArrivalService", "Missing required coordinates or phone number. Stopping.")
            stopSelf()
            return START_NOT_STICKY
        }

        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startAdaptiveTracking() {
        stopLocationUpdates()
        TripTrackerState.reset()
        confirmationTracker.reset()
        lastAcceptedLocation = null
        bestRecentLocation = null
        isArrivalTriggered = false

        val prefs = SecurePreferences.get(this)
        wasOutside = prefs.getBoolean("was_outside", false)

        // Start in fast HIGH_ACCURACY cadence (1.5s) to lock on quickly, then adapt to distance
        applyTrackingTier(TrackingTier.FINAL_DOORSTEP)
        trackingHandler.postDelayed(locationExpired, TripTrackerState.LIVE_FIX_TIMEOUT_MILLIS)

        // Request a fast fine-granularity high-accuracy fix right away
        try {
            val currentReq = CurrentLocationRequest.Builder()
                .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
                .setGranularity(Granularity.GRANULARITY_FINE)
                .setMaxUpdateAgeMillis(0L)
                .setDurationMillis(6_000L)
                .build()
            fusedLocationClient.getCurrentLocation(currentReq, null)
                .addOnSuccessListener { loc ->
                    if (loc != null && !isArrivalTriggered) {
                        processLocationUpdate(loc)
                    }
                }
        } catch (_: Exception) {}

        ArrivalWatchdogReceiver.scheduleNext(this, 10_000f)
    }

    private fun determineTierForDistance(distanceMeters: Float, accuracyMeters: Float?): TrackingTier {
        // If fix accuracy is coarse while reasonably close, force high-accuracy GPS
        if (accuracyMeters != null && accuracyMeters > 120f && distanceMeters <= 5_000f) {
            return TrackingTier.FINAL_DOORSTEP
        }
        return when {
            distanceMeters > 50_000f -> TrackingTier.HIGHWAY_CRUISE
            distanceMeters > 15_000f -> TrackingTier.REGIONAL_TRANSIT
            distanceMeters > 3_000f  -> TrackingTier.CITY_APPROACH
            distanceMeters > 500f    -> TrackingTier.LOCAL_VICINITY
            else                     -> TrackingTier.FINAL_DOORSTEP
        }
    }

    @SuppressLint("MissingPermission")
    private fun applyTrackingTier(tier: TrackingTier) {
        if (currentTier == tier && locationCallback != null) {
            return
        }
        currentTier = tier
        locationCallback?.let { fusedLocationClient.removeLocationUpdates(it) }
        updateGpsFallback(tier)

        Log.d("ArrivalService", "Switching to tracking tier: ${tier.label} (Interval: ${tier.intervalMillis / 1000}s)")

        val locationRequest = LocationRequest.Builder(tier.priority, tier.intervalMillis)
            .setMinUpdateIntervalMillis(tier.minUpdateIntervalMillis)
            .setMinUpdateDistanceMeters(tier.minDistanceMeters)
            .setGranularity(Granularity.GRANULARITY_FINE)
            .setWaitForAccurateLocation(true)
            .setMaxUpdateAgeMillis(0L)
            .build()

        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                for (location in result.locations) {
                    processLocationUpdate(location)
                }
            }
        }
        locationCallback = callback

        try {
            fusedLocationClient.requestLocationUpdates(
                locationRequest,
                callback,
                Looper.getMainLooper()
            ).addOnFailureListener {
                if (locationCallback === callback) locationCallback = null
                Log.e("ArrivalService", "Location update request failed for ${tier.label}", it)
            }
        } catch (e: Exception) {
            locationCallback = null
            Log.e("ArrivalService", "Failed to start location updates for tier ${tier.label}: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun updateGpsFallback(tier: TrackingTier?) {
        val manager = getSystemService(LocationManager::class.java)
        val needsGps = tier == TrackingTier.LOCAL_VICINITY || tier == TrackingTier.FINAL_DOORSTEP
        if (!needsGps) {
            gpsListener?.let { manager.removeUpdates(it) }
            gpsListener = null
        } else if (gpsListener == null && manager.getProvider(LocationManager.GPS_PROVIDER) != null) {
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) = processLocationUpdate(location)
                override fun onProviderEnabled(provider: String) = Unit
                override fun onProviderDisabled(provider: String) = Unit
                @Deprecated("Required by LocationListener on older Android versions")
                override fun onStatusChanged(provider: String, status: Int, extras: Bundle?) = Unit
            }
            try {
                manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_500L, 0f, listener, Looper.getMainLooper())
                gpsListener = listener
            } catch (e: Exception) {
                Log.w("ArrivalService", "Could not start GPS provider updates", e)
            }
        }
    }

    private fun processLocationUpdate(location: Location) {
        val prefs = SecurePreferences.get(this)
        if (isArrivalTriggered || !prefs.getBoolean("is_active", false)) return

        if (!LocationHelper.isLocationFresh(location, 30_000L)) {
            Log.d("ArrivalService", "Ignoring stale location fix (age > 30s)")
            return
        }

        val accuracy = if (location.hasAccuracy() && location.accuracy > 0f) location.accuracy else null
        if (accuracy == null || accuracy > LocationAccuracyFilter.MAX_LIVE_TRACKING_ACCURACY_METERS) {
            Log.d("ArrivalService", "Ignoring coarse/unverified fix (acc=${accuracy?.toInt() ?: -1}m)")
            if (lastAcceptedLocation == null) {
                updateAcquiringNotification(accuracy)
            }
            return
        }

        lastAcceptedLocation?.let { prev ->
            val elapsedMs = if (location.elapsedRealtimeNanos > 0L && prev.elapsedRealtimeNanos > 0L) {
                (location.elapsedRealtimeNanos - prev.elapsedRealtimeNanos) / 1_000_000L
            } else {
                location.time - prev.time
            }
            if (elapsedMs <= 0L) return
            val jumpMeters = LocationHelper.distanceMeters(
                prev.latitude, prev.longitude,
                location.latitude, location.longitude
            )
            val prevAcc = if (prev.hasAccuracy() && prev.accuracy > 0f) prev.accuracy else null
            if (LocationAccuracyFilter.isImplausibleJump(jumpMeters, elapsedMs, accuracy, prevAcc)) {
                Log.w(
                    "ArrivalService",
                    "Ignoring implausible jump: ${jumpMeters.toInt()}m in ${elapsedMs}ms (acc=${accuracy.toInt()}m)"
                )
                return
            }
        }

        lastAcceptedLocation = location
        val best = bestRecentLocation
        if (best == null || !LocationHelper.isLocationFresh(best, 15_000L) ||
            LocationAccuracyFilter.isBetterFix(
                currentBestAccuracy = if (best.hasAccuracy()) best.accuracy else null,
                currentBestTimeMs = best.time,
                candidateAccuracy = accuracy,
                candidateTimeMs = location.time
            )
        ) {
            bestRecentLocation = location
        }

        val distanceMeters = LocationHelper.distanceMeters(
            location.latitude, location.longitude,
            targetLat, targetLon
        )
        val speed = if (location.hasSpeed()) location.speed else 0f

        // A background check may already have seen the phone outside the zone.
        wasOutside = wasOutside || prefs.getBoolean("was_outside", false)
        targetNotifyIfAlreadyThere = prefs.getBoolean("notify_already_there", targetNotifyIfAlreadyThere)
        val eval = ArrivalEvaluator.evaluate(
            distanceMeters = distanceMeters,
            locationAccuracyMeters = accuracy,
            targetRadius = targetRadius,
            previousWasOutside = wasOutside,
            notifyIfAlreadyThere = targetNotifyIfAlreadyThere
        )

        if (eval.wasOutside != wasOutside) {
            wasOutside = eval.wasOutside
            prefs.edit().putBoolean("was_outside", wasOutside).apply()
        }

        val waitingToArm = eval.isWithinArrivalZone && !eval.wasOutside && !targetNotifyIfAlreadyThere
        TripTrackerState.update(distanceMeters, speed, accuracy, waitingToArm, LocationHelper.fixElapsedMillis(location))
        trackingHandler.removeCallbacks(locationExpired)
        trackingHandler.postDelayed(locationExpired, TripTrackerState.LIVE_FIX_TIMEOUT_MILLIS)

        val confirmedTrigger = confirmationTracker.recordAndShouldTrigger(eval, accuracy)

        Log.d(
            "ArrivalService",
            "Location update [${currentTier?.label}]: " +
            "(acc=${accuracy.toInt()}m, sufficient=${eval.isAccuracySufficient}). " +
            "Distance: ${distanceMeters.toInt()}m (EffectiveRadius: ${eval.effectiveRadius.toInt()}m, " +
            "wasOutside=$wasOutside, confirmedTrigger=$confirmedTrigger)"
        )

        updateNotificationDistance(targetDestName, eval, accuracy, waitingToArm)

        if (confirmedTrigger && !isArrivalTriggered) {
            isArrivalTriggered = true
            val smsLocation = bestRecentLocation?.takeIf {
                LocationHelper.isLocationFresh(it, 15_000L) &&
                    LocationHelper.distanceMeters(it.latitude, it.longitude, targetLat, targetLon) <= eval.effectiveRadius
            } ?: location
            Log.d("ArrivalService", "Arrival confirmed at ${distanceMeters.toInt()}m <= ${eval.effectiveRadius.toInt()}m (acc=${accuracy.toInt()}m)")
            triggerArrivalSms(smsLocation)
            return
        }

        val requiredTier = determineTierForDistance(distanceMeters, accuracy)
        if (requiredTier != currentTier) {
            applyTrackingTier(requiredTier)
        }

        ArrivalWatchdogReceiver.scheduleNext(this, distanceMeters)
    }

    private fun updateAcquiringNotification(accuracy: Float?) {
        val msg = if (accuracy != null) {
            "Waiting for accurate GPS for $targetDestName (±${accuracy.toInt()}m too coarse)..."
        } else {
            "Acquiring precision GPS for $targetDestName..."
        }
        try {
            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.notify(NOTIFICATION_ID, createNotification(msg))
        } catch (_: Exception) {}
    }

    private fun updateNotificationDistance(
        destName: String,
        evaluation: ArrivalEvaluator.EvaluationResult,
        accuracy: Float?,
        waitingToArm: Boolean
    ) {
        val distanceMeters = evaluation.distanceMeters
        val accText = if (accuracy != null) " • ±${accuracy.toInt()}m" else ""
        val distText = when {
            waitingToArm -> String.format(
                Locale.US,
                "Inside %s zone (%dm) — leave %dm to arm$accText",
                destName, distanceMeters.toInt(), evaluation.effectiveRadius.toInt()
            )
            distanceMeters >= 50_000f -> {
                String.format(Locale.US, "%s • %.0f km straight-line (Battery Saver)", destName, distanceMeters / 1000f)
            }
            evaluation.isWithinArrivalZone -> "${LocationHelper.formatDistance(distanceMeters)} to $destName • Inside zone$accText"
            distanceMeters <= evaluation.effectiveRadius -> "Near $destName • Confirming GPS$accText"
            else -> "${LocationHelper.formatDistance(distanceMeters)} straight-line to $destName$accText"
        }

        try {
            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val notification = createNotification(distText)
            notificationManager.notify(NOTIFICATION_ID, notification)
        } catch (_: Exception) {}
    }

    private fun triggerArrivalSms(location: Location) {
        var finalMsg = SmsSender.latestTripMessage(this, targetLat, targetLon, targetBaseMessage)
            .trim().ifEmpty { "I've arrived safely!" }
        if (targetIncludeTime) {
            val currentTime = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
            if (!finalMsg.contains("(Reached at")) {
                finalMsg = "$finalMsg (Reached at $currentTime)"
            }
        }
        if (targetIncludeBattery) {
            val battery = BatteryHelper.getBatteryPercentage(this)
            if (battery != null) {
                finalMsg = "$finalMsg\n🔋 Battery: $battery%"
            }
        }
        if (targetIncludeMapsLink) {
            val lat = if (location.latitude != 0.0) location.latitude else targetLat
            val lon = if (location.longitude != 0.0) location.longitude else targetLon
            val mapsUrl = "https://maps.google.com/?q=${String.format(Locale.US, "%.6f,%.6f", lat, lon)}"
            finalMsg = "$finalMsg\n📍 Location: $mapsUrl"
        }

        Log.d("ArrivalService", "Triggering arrival SMS")
        val sent = SmsSender.sendArrivalSmsOnce(this, targetPhone, finalMsg)
        val alreadySent = SecurePreferences.get(this)
            .getBoolean("trip_sms_sent", false)

        if (sent) {
            showArrivalNotification(targetPhone, finalMsg)
        }

        if (sent || alreadySent) {
            stopLocationUpdates()
            ArrivalWatchdogReceiver.cancel(this)
            try {
                GeofenceManager(this).removeAllGeofences()
            } catch (_: Exception) {}

            SecurePreferences.get(this)
                .edit()
                .putBoolean("is_active", false)
                .putBoolean("was_outside", false)
                .apply()

            stopSelf()
        } else {
            // Allow retry on subsequent location updates if SmsManager threw an exception
            isArrivalTriggered = false
        }
    }

    private fun showArrivalNotification(phoneNumber: String, message: String) {
        try {
            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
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

            val openAppIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            val pendingIntent = PendingIntent.getActivity(
                this,
                0,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(this, channelId)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("ArriveSafe: Arrived Safely!")
                .setContentText("Arrival SMS queued for $phoneNumber.")
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            notificationManager.notify(1002, notification)
        } catch (e: Exception) {
            Log.e("ArrivalService", "Notification display failed: ${e.message}")
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Arrival Monitoring",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps ArriveSafe active to notify your contacts upon arrival."
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun createNotification(contentText: String = "Monitoring for your arrival..."): Notification {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("ArriveSafe Active")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun stopLocationUpdates() {
        trackingHandler.removeCallbacks(locationExpired)
        updateGpsFallback(null)
        locationCallback?.let {
            fusedLocationClient.removeLocationUpdates(it)
            locationCallback = null
        }
    }

    private fun stopTracking() {
        TripTrackerState.reset()
        stopLocationUpdates()
        ArrivalWatchdogReceiver.cancel(this)
        wakeLock?.let {
            if (it.isHeld) it.release()
        }
        wakeLock = null
    }

    override fun onDestroy() {
        stopTracking()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "arrival_service_channel"

        fun start(
            context: Context,
            destLat: Double,
            destLon: Double,
            radius: Float,
            destName: String,
            phoneNumber: String,
            message: String,
            includeTime: Boolean,
            includeBattery: Boolean = true,
            includeMapsLink: Boolean,
            notifyIfAlreadyThere: Boolean
        ) {
            val intent = Intent(context, ArrivalService::class.java).apply {
                putExtra("dest_lat", destLat)
                putExtra("dest_lon", destLon)
                putExtra("radius", radius)
                putExtra("dest_name", destName)
                putExtra("phone_number", phoneNumber)
                putExtra("message", message)
                putExtra("include_time", includeTime)
                putExtra("include_battery", includeBattery)
                putExtra("include_maps_link", includeMapsLink)
                putExtra("notify_already_there", notifyIfAlreadyThere)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            ArrivalWatchdogReceiver.cancel(context)
            val intent = Intent(context, ArrivalService::class.java)
            context.stopService(intent)
        }
    }
}
