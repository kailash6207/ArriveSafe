package com.example.myapplication

import android.content.Context
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log

object ArrivalAlertHelper {

    /**
     * Triggers a pocket chime and distinct haptic vibration pattern
     * when arrival is detected and the SMS is dispatched.
     */
    fun triggerArrivalAlert(context: Context) {
        val prefs = SecurePreferences.get(context)
        val isEnabled = prefs.getBoolean("arrival_sound_vibrate", true)
        if (!isEnabled) {
            Log.d("ArrivalAlertHelper", "Arrival sound & vibration is disabled in settings")
            return
        }

        // 1. Distinct Haptic Buzz Pattern (Short pause, pulse, pause, long pulse)
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vibratorManager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vibratorManager?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }

            if (vibrator != null && vibrator.hasVibrator()) {
                val timings = longArrayOf(0, 300, 150, 400, 150, 300)
                val amplitudes = intArrayOf(0, 255, 0, 255, 0, 255)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(timings, -1)
                }
            }
        } catch (e: Exception) {
            Log.w("ArrivalAlertHelper", "Vibration failed: ${e.message}")
        }

        // 2. Play audible Arrival Notification Chime
        try {
            val alertUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            val ringtone = RingtoneManager.getRingtone(context, alertUri)
            if (ringtone != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    ringtone.audioAttributes = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                }
                ringtone.play()
            }
        } catch (e: Exception) {
            Log.w("ArrivalAlertHelper", "Chime audio failed: ${e.message}")
        }
    }
}
