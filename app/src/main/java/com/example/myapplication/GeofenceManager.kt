package com.example.myapplication

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices

class GeofenceManager(private val context: Context) {
    private val geofencingClient = LocationServices.getGeofencingClient(context)

    private fun getGeofencePendingIntent(
        phoneNumber: String,
        message: String,
        includeTime: Boolean,
        includeBattery: Boolean = true,
        includeMapsLink: Boolean = true,
        latitude: Double = 0.0,
        longitude: Double = 0.0,
        targetRadius: Float = 350f,
        destName: String = "Destination"
    ): PendingIntent {
        val intent = Intent(context, GeofenceBroadcastReceiver::class.java).apply {
            putExtra("phone_number", phoneNumber)
            putExtra("message", message)
            putExtra("include_time", includeTime)
            putExtra("include_battery", includeBattery)
            putExtra("include_maps_link", includeMapsLink)
            putExtra("latitude", latitude)
            putExtra("longitude", longitude)
            putExtra("target_radius", targetRadius)
            putExtra("dest_name", destName)
        }
        return PendingIntent.getBroadcast(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
    }

    @SuppressLint("MissingPermission")
    fun addGeofence(
        requestId: String,
        latitude: Double,
        longitude: Double,
        radius: Float,
        phoneNumber: String,
        message: String,
        includeTime: Boolean,
        includeBattery: Boolean = true,
        includeMapsLink: Boolean = true,
        triggerImmediately: Boolean = true,
        destName: String = "Destination"
    ) {
        val pendingIntent = getGeofencePendingIntent(
            phoneNumber = phoneNumber,
            message = message,
            includeTime = includeTime,
            includeBattery = includeBattery,
            includeMapsLink = includeMapsLink,
            latitude = latitude,
            longitude = longitude,
            targetRadius = radius,
            destName = destName
        )

        geofencingClient.removeGeofences(listOf(requestId)).addOnCompleteListener {
            geofencingClient.removeGeofences(pendingIntent).addOnCompleteListener {
                // Play Services geofencing needs >= 300m for reliable background transition wakeups;
                // GeofenceBroadcastReceiver verifies exact user radius before triggering SMS.
                val effectiveGeofenceRadius = maxOf(radius, 300f)
                val geofence = Geofence.Builder()
                    .setRequestId(requestId)
                    .setCircularRegion(latitude, longitude, effectiveGeofenceRadius)
                    .setExpirationDuration(Geofence.NEVER_EXPIRE)
                    .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER)
                    .setNotificationResponsiveness(0)
                    .build()

                val initialTrigger = if (triggerImmediately) {
                    GeofencingRequest.INITIAL_TRIGGER_ENTER
                } else {
                    0
                }

                val geofencingRequest = GeofencingRequest.Builder()
                    .setInitialTrigger(initialTrigger)
                    .addGeofence(geofence)
                    .build()

                geofencingClient.addGeofences(geofencingRequest, pendingIntent)
                    .addOnSuccessListener {
                        Log.d("GeofenceManager", "Geofence added (radius=${effectiveGeofenceRadius}m, target=${radius}m)")
                    }
                    .addOnFailureListener {
                        val errorMsg = when ((it as? com.google.android.gms.common.api.ApiException)?.statusCode) {
                            com.google.android.gms.location.GeofenceStatusCodes.GEOFENCE_NOT_AVAILABLE -> "Location services disabled"
                            com.google.android.gms.location.GeofenceStatusCodes.GEOFENCE_TOO_MANY_GEOFENCES -> "Too many geofences"
                            com.google.android.gms.location.GeofenceStatusCodes.GEOFENCE_TOO_MANY_PENDING_INTENTS -> "Too many pending intents"
                            else -> it.message ?: "Unknown error"
                        }
                        Log.e("GeofenceManager", "Failed to add geofence: $errorMsg")
                    }
            }
        }
    }

    fun removeGeofence(
        phoneNumber: String,
        message: String,
        includeTime: Boolean = false,
        includeBattery: Boolean = true,
        includeMapsLink: Boolean = true,
        latitude: Double = 0.0,
        longitude: Double = 0.0
    ) {
        geofencingClient.removeGeofences(listOf("arrival_geofence"))
        geofencingClient.removeGeofences(
            getGeofencePendingIntent(
                phoneNumber = phoneNumber,
                message = message,
                includeTime = includeTime,
                includeBattery = includeBattery,
                includeMapsLink = includeMapsLink,
                latitude = latitude,
                longitude = longitude
            )
        )
            .addOnSuccessListener {
                Log.d("GeofenceManager", "Geofence removed successfully")
            }
            .addOnFailureListener {
                Log.e("GeofenceManager", "Failed to remove geofence: ${it.message}")
            }
    }

    fun removeAllGeofences() {
        geofencingClient.removeGeofences(listOf("arrival_geofence"))
            .addOnSuccessListener {
                Log.d("GeofenceManager", "All geofences removed successfully")
            }
            .addOnFailureListener {
                Log.e("GeofenceManager", "Failed to remove all geofences: ${it.message}")
            }
    }
}
