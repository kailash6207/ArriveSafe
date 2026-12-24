package com.example.myapplication

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

object TripTrackerState {
    const val LIVE_FIX_TIMEOUT_MILLIS = 45_000L
    private val handler = Handler(Looper.getMainLooper())
    private var latestFixElapsedMillis = Long.MIN_VALUE
    private val expireLocation = Runnable {
        liveDistanceMeters = null
        liveSpeedKmh = null
        liveAccuracyMeters = null
        waitingToLeaveZone = false
    }
    var liveDistanceMeters by mutableStateOf<Float?>(null)
    var liveSpeedKmh by mutableStateOf<Float?>(null)
    var liveAccuracyMeters by mutableStateOf<Float?>(null)
    var initialDistanceMeters by mutableStateOf<Float?>(null)
    var waitingToLeaveZone by mutableStateOf(false)

    fun reset() {
        handler.removeCallbacks(expireLocation)
        expireLocation.run()
        latestFixElapsedMillis = Long.MIN_VALUE
        initialDistanceMeters = null
    }

    fun update(
        distanceMeters: Float,
        speedMetersPerSec: Float,
        accuracyMeters: Float?,
        waitingToArm: Boolean,
        fixElapsedMillis: Long
    ) {
        if (fixElapsedMillis <= latestFixElapsedMillis) return
        latestFixElapsedMillis = fixElapsedMillis
        handler.removeCallbacks(expireLocation)
        handler.postDelayed(expireLocation, LIVE_FIX_TIMEOUT_MILLIS)

        val currentInitial = initialDistanceMeters
        if (currentInitial == null || distanceMeters > currentInitial) {
            initialDistanceMeters = distanceMeters
        }
        liveDistanceMeters = distanceMeters
        liveSpeedKmh = if (speedMetersPerSec > 0.5f) speedMetersPerSec * 3.6f else 0f
        liveAccuracyMeters = accuracyMeters
        waitingToLeaveZone = waitingToArm
    }

    fun getProgressFraction(radius: Float): Float {
        val currentDist = liveDistanceMeters ?: return 0f
        val startDist = initialDistanceMeters ?: (currentDist + 100f)
        if (startDist <= radius) return 1f
        val totalTravelSpan = (startDist - radius).coerceAtLeast(1f)
        val remainingSpan = (currentDist - radius).coerceAtLeast(0f)
        val progress = 1f - (remainingSpan / totalTravelSpan)
        return progress.coerceIn(0f, 1f)
    }
}
