package com.example.myapplication

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.net.Uri
import android.os.Looper
import android.provider.ContactsContract
import android.speech.tts.TextToSpeech
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.Granularity
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.cos

data class PlaceResult(
    val name: String,
    val address: String,
    val latitude: Double,
    val longitude: Double,
    val distanceMetersFromUser: Float? = null,
    val isApproximateArea: Boolean = false,
    val isSavedPlace: Boolean = false,
    val suggestedRadiusMeters: Int? = null
)

class ArriveSafeViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext
    private val geofenceManager = GeofenceManager(context)
    private val fusedLocationClient = LocationServices.getFusedLocationProviderClient(context)
    private val geocoder = Geocoder(context, Locale.getDefault())
    private val prefs = SecurePreferences.get(context)
    private val offlinePlaces = OfflinePlaces(context)
    internal var offlinePlacesInstalled by mutableStateOf(offlinePlaces.installed)
        private set
    internal var importingOfflinePlaces by mutableStateOf(false)
        private set

    var phoneNumber by mutableStateOf(prefs.getString("last_phone", "") ?: "")
    var contactName by mutableStateOf(prefs.getString("last_contact", "") ?: "")
    var secondaryPhone by mutableStateOf(prefs.getString("last_phone_2", "") ?: "")
    var secondaryContactName by mutableStateOf(prefs.getString("last_contact_2", "") ?: "")
    var showSecondaryContact by mutableStateOf(
        prefs.getString("last_phone_2", "")?.isNotEmpty() == true
    )
    var arrivalSoundVibrate by mutableStateOf(prefs.getBoolean("arrival_sound_vibrate", true))
    var latitude by mutableStateOf(prefs.getString("last_lat", "") ?: "")
    var longitude by mutableStateOf(prefs.getString("last_lon", "") ?: "")
    var destinationName by mutableStateOf(prefs.getString("last_dest_name", "") ?: "")
    var resolvedAddress by mutableStateOf(prefs.getString("last_resolved_address", "") ?: "")
    var destinationAccuracyMeters by mutableStateOf<Float?>(null)
    var roadDistanceMeters by mutableStateOf<Float?>(null)
    var staleDestinationNotice by mutableStateOf<String?>(null)
    var radius by mutableStateOf(
        prefs.getString("last_radius", "350")?.let {
            if (it == "50" || it.isEmpty()) "350" else it
        } ?: "350"
    )
    var isBatteryOptimized by mutableStateOf(false)
    var message by mutableStateOf(prefs.getString("last_message", "I've arrived safely!") ?: "I've arrived safely!")
    var includeTime by mutableStateOf(prefs.getBoolean("include_time", true))
    var includeBattery by mutableStateOf(prefs.getBoolean("include_battery", true))
    var includeMapsLink by mutableStateOf(prefs.getBoolean("include_maps_link", true))
    var isGeofenceActive by mutableStateOf(prefs.getBoolean("is_active", false))
    internal var arrivalSmsStatus by mutableStateOf(ArrivalSmsStatus.load(prefs))
        private set
    internal val legacyArrivalSmsTime = prefs.getLong(ArrivalSmsStatus.LEGACY_TIME_KEY, 0L)

    var isLocating by mutableStateOf(false)
    var isOpeningDirections by mutableStateOf(false)
        private set
    var searchQuery by mutableStateOf("")
    var searchResults by mutableStateOf<List<PlaceResult>>(emptyList())
    var isSearching by mutableStateOf(false)
    var savedPlaces by mutableStateOf<List<PlaceResult>>(emptyList())
    var recentPlaces by mutableStateOf(PlaceMemory.decode(prefs.getString("recent_places", null)))
        private set

    private fun rememberDestination(area: Boolean, suggestedRadius: Int?) {
        val place = PlaceResult(destinationName, resolvedAddress, latitude.toDoubleOrNull() ?: return,
            longitude.toDoubleOrNull() ?: return, isApproximateArea = area, suggestedRadiusMeters = suggestedRadius)
        val updated = PlaceMemory.remember(recentPlaces, place)
        if (updated == recentPlaces) return
        recentPlaces = updated
        prefs.edit().putString("recent_places", PlaceMemory.encode(updated)).apply()
    }

    fun clearRecentPlaces() {
        recentPlaces = emptyList()
        prefs.edit().remove("recent_places").apply()
        searchLocation("")
    }

    // Map picker state
    var showMapPicker by mutableStateOf(false)
    var mapInitLat by mutableStateOf(0.0)
    var mapInitLon by mutableStateOf(0.0)
    var userBiasLat by mutableStateOf<Double?>(null)
    var userBiasLon by mutableStateOf<Double?>(null)
    var userBiasAccuracyMeters by mutableStateOf<Float?>(null)

    // Assistant & Voice state
    var showAssistantSheet by mutableStateOf(false)
    var voiceReplyEnabled by mutableStateOf(prefs.getBoolean("voice_reply_enabled", true))
    var isAssistantBusy by mutableStateOf(false)
    private var assistantHistory by mutableStateOf(
        AssistantHistory.decode(prefs.getString("assistant_chat", null)).ifEmpty {
            listOf(
                AssistantMessage(
                    isUser = false,
                    text = "Hi! Ask me to set a destination, check GPS, or help with your trip."
                )
            )
        }
    )
    var assistantMessages: List<AssistantMessage>
        get() = assistantHistory
        private set(value) {
            assistantHistory = value.takeLast(AssistantHistory.LIMIT)
            prefs.edit().putString("assistant_chat", AssistantHistory.encode(assistantHistory)).apply()
        }
    private var chatRevision = 0
    private var textToSpeech: TextToSpeech? = null
    private var isTtsReady = false

    val liveBackendConfigured = LiveBackend.isConfigured
    private var liveSession by mutableStateOf<LiveBackend.Session?>(null)
    val isLiveSignedIn: Boolean get() = liveSession != null
    val isLiveVoiceAllowed: Boolean get() = liveSession?.liveVoiceAllowed == true
    val isCloudChatAvailable: Boolean get() = liveSession?.chatAllowed == true
    var useCloudChat by mutableStateOf(false)
        private set

    fun setCloudChat(enabled: Boolean) {
        useCloudChat = enabled && isCloudChatAvailable
    }
    var isLiveSigningIn by mutableStateOf(false)
        private set
    var liveConnectionState by mutableStateOf(LiveConnectionState.DISCONNECTED)
    var liveStatusMessage by mutableStateOf<String?>(null)
    var isLiveMicMuted by mutableStateOf(false)
    private var liveClient: GeminiLiveClient? = null
    private var liveConnectJob: Job? = null

    var hasLocationPermission by mutableStateOf(false)
    var hasCoarseOnlyLocationPermission by mutableStateOf(false)
    var hasSmsPermission by mutableStateOf(false)
    var hasContactsPermission by mutableStateOf(false)
    var hasBackgroundLocationPermission by mutableStateOf(false)
    var hasNotificationPermission by mutableStateOf(false)
    var hasRecordAudioPermission by mutableStateOf(false)

    private var searchJob: Job? = null
    private var locateJob: Job? = null
    private var mapBiasJob: Job? = null
    private var pinNameJob: Job? = null
    private var roadDistanceJob: Job? = null
    private var activeLocationCallback: LocationCallback? = null

    private val legacyInaccuratePoints = listOf(
        12.555 to 80.124,
        12.554 to 80.1245,
        12.553 to 80.125,
        12.556 to 80.115,
        12.563 to 80.118,
        12.5574 to 80.1134
    )

    private val prefListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "is_active") {
            isGeofenceActive = prefs.getBoolean("is_active", false)
        }
        if (key == ArrivalSmsStatus.KEY) {
            arrivalSmsStatus = ArrivalSmsStatus.load(prefs)
        }
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        loadSavedPlaces()
        updatePermissionStatus()
        refreshBatteryOptimizationStatus()

        val currentSavedRadius = prefs.getString("last_radius", "350")
        val effectiveRadius = if (currentSavedRadius == "50" || currentSavedRadius.isNullOrEmpty()) "350" else currentSavedRadius
        radius = effectiveRadius

        prefs.edit()
            .putBoolean("include_time", includeTime)
            .putBoolean("include_battery", includeBattery)
            .putBoolean("include_maps_link", includeMapsLink)
            .putBoolean("arrival_sound_vibrate", arrivalSoundVibrate)
            .putString("last_radius", effectiveRadius)
            .apply()

        val savedLat = latitude.toDoubleOrNull()
        val savedLon = longitude.toDoubleOrNull()

        if (!isGeofenceActive && savedLat != null && savedLon != null) {
            val label = LocationHelper.buildingLabel(savedLat, savedLon, destinationName, resolvedAddress)
            if (label != destinationName) updateDestinationName(label)
        }

        // Clean up any saved Plus-Code-only destination name (e.g. "R5R3-CHQ")
        if (savedLat != null && savedLon != null && isPlusCode(destinationName.substringBefore(",").trim())) {
            val cleanedFromAddr = resolvedAddress.split(",")
                .map { it.trim() }
                .firstOrNull { it.isNotEmpty() && !isPlusCode(it) && !it.matches(Regex("^[0-9]+[/-]?[0-9A-Za-z]*$")) }
            if (!cleanedFromAddr.isNullOrEmpty()) {
                updateDestinationName(cleanedFromAddr)
            } else {
                val originalName = destinationName
                viewModelScope.launch(Dispatchers.IO) {
                    val rev = reverseGeocodeNameAndAddress(savedLat, savedLon)
                    if (rev != null && !isPlusCode(rev.first)) {
                        withContext(Dispatchers.Main) {
                            updateResolvedDestination(savedLat, savedLon, originalName, rev.first, rev.second)
                        }
                    }
                }
            }
        }

        // Clear any leftover destination from the old hardcoded inaccurate coordinates table
        val isLegacyBogus = savedLat != null && savedLon != null && legacyInaccuratePoints.any { (bLat, bLon) ->
            LocationHelper.distanceMeters(savedLat, savedLon, bLat, bLon) < 10f
        }
        if (isLegacyBogus) {
            val oldName = destinationName.ifEmpty { "previous destination" }
            stopMonitoring()
            clearDestination()
            staleDestinationNotice =
                "Cleared old inaccurate coordinates for \"$oldName\". Tap \"Use Current Location\" or \"Pick Exact Pin on Map\" to set the exact spot."
        } else if (isGeofenceActive && hasLocationPermission && hasSmsPermission) {
            val lat = savedLat
            val lon = savedLon
            val rad = effectiveRadius.toFloatOrNull() ?: 350f
            val phones = getCombinedPhoneString()
            if (lat != null && lon != null && phones.isNotEmpty()) {
                ArrivalService.start(
                    context = context,
                    destLat = lat,
                    destLon = lon,
                    radius = rad,
                    destName = destinationName.ifEmpty { "Destination" },
                    phoneNumber = phones,
                    message = message,
                    includeTime = includeTime,
                    includeBattery = includeBattery,
                    includeMapsLink = includeMapsLink
                )
            }
        }
        if (!isLegacyBogus && savedLat != null && savedLon != null && LocationHelper.needsPinName(destinationName)) {
            resolveSavedPinName(savedLat, savedLon)
        }
        if (!isLegacyBogus && !prefs.contains("place_memory_initialized")) {
            rememberDestination(area = false, suggestedRadius = null)
            prefs.edit().putBoolean("place_memory_initialized", true).apply()
        }
    }

    override fun onCleared() {
        super.onCleared()
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        locateJob?.cancel()
        mapBiasJob?.cancel()
        activeLocationCallback?.let { fusedLocationClient.removeLocationUpdates(it) }
        liveClient?.disconnect()
        liveClient = null
        textToSpeech?.stop()
        textToSpeech?.shutdown()
        textToSpeech = null
    }

    fun signInToLive(username: String, password: String) {
        if (!liveBackendConfigured || isLiveSigningIn || username.isBlank() || password.isEmpty()) return
        isLiveSigningIn = true
        viewModelScope.launch {
            try {
                val session = LiveBackend.signIn(username.trim(), password)
                liveSession = session
                liveConnectionState = LiveConnectionState.DISCONNECTED
                liveStatusMessage = if (session.liveVoiceAllowed) "Signed in. Start Live when ready."
                    else "Live voice is not enabled for this account."
            } catch (e: LiveBackend.RequestFailed) {
                liveConnectionState = LiveConnectionState.ERROR
                liveStatusMessage = when (e.status) {
                    401 -> "Username or password is incorrect."
                    429 -> "Too many attempts. Try again later."
                    else -> "The sign-in server is unavailable."
                }
            } catch (_: java.io.IOException) {
                liveConnectionState = LiveConnectionState.ERROR
                liveStatusMessage = "Could not reach the sign-in server securely."
            } catch (_: org.json.JSONException) {
                liveConnectionState = LiveConnectionState.ERROR
                liveStatusMessage = "The sign-in server sent an invalid response."
            } finally {
                isLiveSigningIn = false
            }
        }
    }

    fun signOutOfLive() {
        val token = liveSession?.token ?: return
        liveSession = null
        useCloudChat = false
        stopGeminiLive()
        viewModelScope.launch {
            try {
                LiveBackend.signOut(token)
            } catch (_: java.io.IOException) {
                liveStatusMessage = "Signed out on this phone. The server session will expire shortly."
            }
        }
    }

    fun startGeminiLive() {
        val session = liveSession
        if (session == null || !session.liveVoiceAllowed) {
            liveConnectionState = LiveConnectionState.ERROR
            liveStatusMessage = if (session == null) "Sign in to use Live voice." else "Live voice is not enabled for this account."
            return
        }
        if (!hasRecordAudioPermission) {
            liveConnectionState = LiveConnectionState.ERROR
            liveStatusMessage = "Microphone permission required for Live audio."
            return
        }
        if (liveConnectionState == LiveConnectionState.CONNECTING || liveConnectionState == LiveConnectionState.CONNECTED) return
        liveConnectionState = LiveConnectionState.CONNECTING
        liveStatusMessage = "Checking Live voice access…"
        liveConnectJob = viewModelScope.launch {
            try {
                if (!LiveBackend.canUseLive(session.token)) {
                    liveSession = session.copy(liveVoiceAllowed = false)
                    liveConnectionState = LiveConnectionState.ERROR
                    liveStatusMessage = "Live voice is not enabled for this account."
                    return@launch
                }
                connectLiveClient(session.token)
            } catch (e: LiveBackend.RequestFailed) {
                if (e.status == 401) liveSession = null
                liveConnectionState = LiveConnectionState.ERROR
                liveStatusMessage = if (e.status == 401) "Session expired. Sign in again." else "Could not check Live voice access."
            } catch (_: java.io.IOException) {
                liveConnectionState = LiveConnectionState.ERROR
                liveStatusMessage = "Could not reach the Live voice server securely."
            } catch (_: org.json.JSONException) {
                liveConnectionState = LiveConnectionState.ERROR
                liveStatusMessage = "The Live voice server sent an invalid response."
            }
        }
    }

    private fun connectLiveClient(token: String) {
        textToSpeech?.stop()
        if (liveClient == null) {
            liveClient = GeminiLiveClient(
                onStateChanged = { state, msg ->
                    viewModelScope.launch(Dispatchers.Main) {
                        liveConnectionState = state
                        liveStatusMessage = msg
                    }
                },
                onTranscript = { isUser, text ->
                    viewModelScope.launch(Dispatchers.Main) {
                        appendLiveTranscript(isUser, text)
                    }
                },
                onExecuteTool = { name, args ->
                    executeGeminiLiveTool(name, args)
                }
            )
        }
        isLiveMicMuted = false
        liveClient?.isMuted = false
        liveClient?.connect(token)
    }

    fun stopGeminiLive() {
        liveConnectJob?.cancel()
        liveClient?.disconnect()
        liveConnectionState = LiveConnectionState.DISCONNECTED
        liveStatusMessage = null
        isLiveMicMuted = false
    }

    fun toggleGeminiLiveMute() {
        isLiveMicMuted = !isLiveMicMuted
        liveClient?.isMuted = isLiveMicMuted
    }

    private fun appendLiveTranscript(isUser: Boolean, text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val last = assistantMessages.lastOrNull()
        if (last != null && last.isUser == isUser && last.places.isEmpty() && last.contacts.isEmpty() && last.action == null) {
            val merged = if (last.text.endsWith(clean)) last.text else "${last.text} $clean".trim()
            assistantMessages = assistantMessages.dropLast(1) + last.copy(text = merged)
        } else {
            assistantMessages = assistantMessages + AssistantMessage(isUser = isUser, text = clean)
        }
    }

    private suspend fun executeGeminiLiveTool(name: String, args: JSONObject): JSONObject {
        return when (name) {
            "set_destination" -> {
                val query = args.optString("query").trim()
                if (query.isEmpty()) return JSONObject().put("error", "Missing destination query")
                val results = resolvePlacesForAssistant(query)
                if (results.isEmpty()) {
                    JSONObject().put("status", "not_found").put("message", "No exact place found for $query")
                } else if (results.first().isApproximateArea) {
                    JSONObject().put("status", "needs_selection").put("message", "Verify this area with Map Pin first.")
                } else {
                    val top = results.first()
                    withContext(Dispatchers.Main) {
                        selectPlace(top)
                    }
                    JSONObject()
                        .put("status", "ok")
                        .put("destination_name", top.name)
                        .put("active_radius_meters", radius.toIntOrNull() ?: 350)
                        .put("distance_meters", top.distanceMetersFromUser?.toInt() ?: -1)
                }
            }

            "set_contact" -> {
                val query = args.optString("name_or_number").trim()
                val slot = args.optInt("slot", 1).coerceIn(1, 2)
                if (query.isEmpty()) return JSONObject().put("error", "Missing contact name or number")
                val res = withContext(Dispatchers.Default) {
                    val contacts = loadAllContacts()
                    val digits = query.replace(Regex("[^0-9+]"), "")
                    val isRawPhone = digits.length >= 7 && query.none { it.isLetter() }
                    val matches = if (!isRawPhone && hasContactsPermission) {
                        val alias = getLearnedAlias(query)
                        ContactMatcher.findBestMatches(alias ?: query, contacts, minScore = 0.45)
                    } else emptyList()
                    Triple(isRawPhone, matches, contacts.take(3))
                }
                val (isRawPhone, matches, _) = res
                if (isRawPhone) {
                    withContext(Dispatchers.Main) {
                        if (slot == 1) onContactSelected("", query)
                        else {
                            showSecondaryContact = true
                            onSecondaryContactSelected("", query)
                        }
                    }
                    JSONObject().put("status", "ok").put("slot", slot)
                } else if (!hasContactsPermission) {
                    JSONObject().put("status", "permission_required").put("message", "Contacts permission is not granted")
                } else if (matches.isEmpty()) {
                    JSONObject().put("status", "not_found").put("message", "No contact matched $query")
                } else {
                    val top = matches.first()
                    withContext(Dispatchers.Main) {
                        if (slot == 1) onContactSelected(top.name, top.number)
                        else {
                            showSecondaryContact = true
                            onSecondaryContactSelected(top.name, top.number)
                        }
                    }
                    JSONObject()
                        .put("status", "ok")
                        .put("contact_name", top.name)
                        .put("slot", slot)
                }
            }

            "set_radius" -> {
                val meters = args.optInt("meters", 350).coerceIn(50, 10000)
                withContext(Dispatchers.Main) {
                    updateRadius(meters.toString())
                }
                JSONObject()
                    .put("status", "ok")
                    .put("radius_meters", meters)
                    .put("notify_if_already_inside", true)
            }

            "start_monitoring" -> {
                withContext(Dispatchers.Main) {
                    if (latitude.toDoubleOrNull() == null || longitude.toDoubleOrNull() == null) {
                        JSONObject().put("status", "missing_destination")
                    } else if (getRecipientNumbers().isEmpty()) {
                        JSONObject().put("status", "missing_contact")
                    } else if (!hasLocationPermission || !hasSmsPermission) {
                        JSONObject().put("status", "missing_permissions")
                    } else {
                        appendAssistantReply(
                            "Start monitoring for $destinationName and send an arrival SMS to the configured contacts?",
                            false,
                            action = AssistantAction("Start Monitoring", "start_monitoring")
                        )
                        JSONObject().put("status", "confirmation_required")
                    }
                }
            }

            "stop_monitoring" -> {
                withContext(Dispatchers.Main) { stopMonitoring() }
                JSONObject().put("status", "stopped")
            }

            "get_trip_status" -> {
                val loc = if (hasLocationPermission) fetchQuickHighAccuracyLocation() else null
                val destLat = latitude.toDoubleOrNull()
                val destLon = longitude.toDoubleOrNull()
                val dist = if (loc != null && destLat != null && destLon != null) {
                    LocationHelper.distanceMeters(loc.latitude, loc.longitude, destLat, destLon).toInt()
                } else TripTrackerState.liveDistanceMeters?.toInt() ?: -1
                JSONObject()
                    .put("is_monitoring_active", isGeofenceActive)
                    .put("destination", destinationName.ifEmpty { "Not set" })
                    .put("distance_meters", dist)
                    .put("radius_meters", radius.toIntOrNull() ?: 350)
                    .put("gps_accuracy_meters", loc?.takeIf { it.hasAccuracy() }?.accuracy?.toInt() ?: -1)
                    .put("background_location_ok", hasBackgroundLocationPermission)
                    .put("battery_unrestricted", !isBatteryOptimized)
            }

            "save_current_place" -> {
                val name = args.optString("name").trim().ifEmpty { "Saved Spot" }
                val hasCoords = latitude.toDoubleOrNull() != null && longitude.toDoubleOrNull() != null
                if (hasCoords) {
                    withContext(Dispatchers.Main) {
                        updateDestinationName(name)
                        saveCurrentDestinationBookmark()
                    }
                    JSONObject().put("status", "ok").put("saved_name", name)
                } else {
                    val loc = if (hasLocationPermission) fetchQuickHighAccuracyLocation() else null
                    if (loc != null) {
                        withContext(Dispatchers.Main) {
                            onLocationSelected(loc.latitude, loc.longitude, name, "Saved GPS Pin")
                            saveCurrentDestinationBookmark()
                        }
                        JSONObject().put("status", "ok").put("saved_name", name)
                    } else {
                        JSONObject().put("status", "no_gps")
                    }
                }
            }

            "send_test_sms" -> {
                withContext(Dispatchers.Main) {
                    JSONObject().put("status", promptForTestSms(fromVoice = false))
                }
            }

            else -> JSONObject().put("error", "Unknown tool: $name")
        }
    }

    private var cachedContacts: List<Pair<String, String>> = emptyList()
    private var cachedContactsTimeMs: Long = 0L
    private var pendingVoiceContactQuery: String? = null
    private var awaitingTestSmsReceipt = prefs.getBoolean("assistant_awaiting_sms_receipt", false)
        set(value) {
            if (field == value) return
            field = value
            prefs.edit().putBoolean("assistant_awaiting_sms_receipt", value).apply()
        }

    private fun getLearnedAlias(spokenQuery: String): String? {
        val raw = prefs.getString("voice_aliases_json", null) ?: return null
        return try {
            val obj = JSONObject(raw)
            val key = spokenQuery.trim().lowercase(Locale.US)
            obj.optString(key).takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    private fun saveLearnedAlias(spokenQuery: String, contactName: String) {
        val key = spokenQuery.trim().lowercase(Locale.US)
        if (key.isEmpty() || key.equals(contactName.trim(), ignoreCase = true)) return
        try {
            val raw = prefs.getString("voice_aliases_json", "{}") ?: "{}"
            val obj = JSONObject(raw)
            obj.put(key, contactName.trim())
            prefs.edit().putString("voice_aliases_json", obj.toString()).apply()
        } catch (_: Exception) {}
    }

    fun confirmAssistantContactPick(name: String, number: String) {
        onContactSelected(name, number)
        pendingVoiceContactQuery?.let { spoken ->
            saveLearnedAlias(spoken, name)
            pendingVoiceContactQuery = null
        }
        appendAssistantReply("Contact -> $name ($number)", fromVoice = false)
    }

    private fun ensureTts() {
        if (textToSpeech != null) return
        try {
            textToSpeech = TextToSpeech(context) { status ->
                isTtsReady = (status == TextToSpeech.SUCCESS)
                if (isTtsReady) {
                    textToSpeech?.language = Locale.getDefault()
                }
            }
        } catch (_: Exception) {}
    }

    fun toggleVoiceReply() {
        voiceReplyEnabled = !voiceReplyEnabled
        prefs.edit().putBoolean("voice_reply_enabled", voiceReplyEnabled).apply()
        if (!voiceReplyEnabled) {
            textToSpeech?.stop()
        } else {
            ensureTts()
        }
    }

    fun clearAssistantChat() {
        chatRevision++
        awaitingTestSmsReceipt = false
        pendingVoiceContactQuery = null
        assistantMessages = listOf(
            AssistantMessage(
                isUser = false,
                text = "Chat cleared. Ask me to set a destination, pick a contact, check GPS accuracy, or start/stop monitoring."
            )
        )
    }

    private fun speakIfRequested(text: String, fromVoice: Boolean) {
        if (!fromVoice || !voiceReplyEnabled) return
        ensureTts()
        if (!isTtsReady) return
        try {
            val cleanForSpeech = text.replace(Regex("[📍🎯⚠️✅⏸️🔋⚡•]"), "").trim()
            textToSpeech?.speak(cleanForSpeech, TextToSpeech.QUEUE_FLUSH, null, "ArriveSafeReply")
        } catch (_: Exception) {}
    }

    private fun appendAssistantReply(
        text: String,
        fromVoice: Boolean,
        places: List<PlaceResult> = emptyList(),
        contacts: List<Pair<String, String>> = emptyList(),
        action: AssistantAction? = null
    ) {
        assistantMessages = assistantMessages + AssistantMessage(
            isUser = false,
            text = text,
            places = places,
            contacts = contacts,
            action = action
        )
        speakIfRequested(text, fromVoice)
    }

    fun sendAssistantVoiceCandidates(rawCandidates: List<String>) {
        if (isAssistantBusy) return
        val candidates = rawCandidates.map { it.trim() }.filter { it.isNotEmpty() }
        if (candidates.isEmpty()) return
        if (isConversationFollowUp(AssistantCommandParser.parse(candidates.first()))) {
            sendAssistantMessage(candidates.first(), fromVoice = true)
            return
        }

        ensureTts()
        showAssistantSheet = true
        viewModelScope.launch {
            isAssistantBusy = true
            try {
                // Run contact loading and fuzzy N-best scoring strictly off the main thread
                val (allContacts, bestText, bestScore) = withContext(Dispatchers.Default) {
                    val contacts = loadAllContacts()
                    var chosen = candidates.first()
                    var topScore = -1.0

                    for (cand in candidates) {
                        val parsed = AssistantCommandParser.parse(cand)
                        val contactQueries = when (parsed) {
                            is AssistantCommand.CompoundSetup -> parsed.contactQueries
                            is AssistantCommand.SetContact -> parsed.queries
                            is AssistantCommand.SetDestination -> if (!parsed.explicit) listOf(parsed.query) else emptyList()
                            else -> emptyList()
                        }
                        val contactScore = if (contactQueries.isNotEmpty() && contacts.isNotEmpty()) {
                            contactQueries.maxOf { cq ->
                                val aliasTarget = getLearnedAlias(cq)
                                val lookup = aliasTarget ?: cq
                                ContactMatcher.findBestMatches(lookup, contacts, minScore = 0.0)
                                    .firstOrNull()?.score ?: 0.0
                            }
                        } else 0.0
                        val savedPlaceBonus = if (savedPlaces.any { cand.contains(it.name, ignoreCase = true) }) 0.25 else 0.0
                        val totalScore = contactScore + savedPlaceBonus

                        if (totalScore > topScore) {
                            topScore = totalScore
                            chosen = cand
                        }
                    }
                    Triple(contacts, chosen, topScore)
                }


                val cleanUserText = withContext(Dispatchers.Default) {
                    buildCleanVoiceBubbleText(bestText, allContacts)
                }
                assistantMessages = assistantMessages + AssistantMessage(isUser = true, text = cleanUserText)
                val command = AssistantCommandParser.parse(bestText)
                executeAssistantCommand(command, fromVoice = true, preloadedContacts = allContacts)
            } finally {
                isAssistantBusy = false
            }
        }
    }

    fun sendAssistantMessage(rawInput: String, fromVoice: Boolean = false) {
        val input = rawInput.trim()
        if (input.isEmpty() || isAssistantBusy) return

        assistantMessages = assistantMessages + AssistantMessage(isUser = true, text = input)
        if (fromVoice) {
            showAssistantSheet = true
        }

        val command = AssistantCommandParser.parse(input)
        if (!isConversationFollowUp(command) &&
            liveConnectionState == LiveConnectionState.CONNECTED && liveClient != null
        ) {
            awaitingTestSmsReceipt = false
            liveClient?.sendTextTurn(input)
            return
        }

        viewModelScope.launch {
            isAssistantBusy = true
            try {
                executeAssistantCommand(command, fromVoice, preloadedContacts = null)
            } finally {
                isAssistantBusy = false
            }
        }
    }

    private fun isConversationFollowUp(command: AssistantCommand): Boolean =
        command is AssistantCommand.Conversation || command is AssistantCommand.PickSuggestedPlace ||
            command == AssistantCommand.RecallLastRequest || command == AssistantCommand.RecentPlaces ||
            command == AssistantCommand.DirectionsToDestination

    private suspend fun executeAssistantCommand(
        command: AssistantCommand,
        fromVoice: Boolean,
        preloadedContacts: List<Pair<String, String>>?
    ) {
        if (command !is AssistantCommand.Conversation) awaitingTestSmsReceipt = false
        when (command) {
            is AssistantCommand.Conversation -> {
                if (command.reply != ConversationReply.UNHANDLED_QUESTION || !answerWithCloudChat(fromVoice)) {
                    respondToConversation(command.reply, fromVoice)
                }
            }
            is AssistantCommand.PickSuggestedPlace -> {
                val place = assistantMessages.lastOrNull { !it.isUser }?.places?.getOrNull(command.index)
                if (place == null) {
                    appendAssistantReply("I don’t have that option in my latest reply. Ask me to search for the place again.", fromVoice)
                } else {
                    selectPlace(place)
                    appendAssistantReply("Destination set to ${place.name}.", fromVoice)
                }
            }
            AssistantCommand.RecentPlaces -> {
                appendAssistantReply(if (recentPlaces.isEmpty()) "No recent destinations yet."
                    else "Your most recent destinations. Choose one or search by name for older places.",
                    fromVoice, places = recentPlaces.take(5))
            }
            AssistantCommand.RecallLastRequest -> {
                val previous = assistantMessages.dropLast(1).lastOrNull { it.isUser }?.text
                appendAssistantReply(previous?.let { "Before this, you asked: \"$it\"" } ?: "There’s no earlier request in this chat.", fromVoice)
            }
            AssistantCommand.DirectionsToDestination -> {
                if (latitude.toDoubleOrNull() != null && longitude.toDoubleOrNull() != null) {
                    appendAssistantReply(
                        "Open directions to ${destinationName.ifBlank { "your saved destination" }}?",
                        fromVoice,
                        action = AssistantAction("Directions", "open_directions")
                    )
                } else appendAssistantReply("Set a destination first so I know where you want to go.", fromVoice)
            }

            is AssistantCommand.Help -> {
                appendAssistantReply(
                    "Try saying or typing:\n" +
                        "• \"Notify Mom when I reach Chengalpattu\"\n" +
                        "• \"Set radius to 200m\" or \"Doorstep mode\"\n" +
                        "• \"Where am I?\" / \"Check GPS\"\n" +
                        "• \"Save this place as Kumudam Block\"\n" +
                        "• \"Show recent places\"\n" +
                        "• \"Start monitoring\" / \"Stop monitoring\"",
                    fromVoice
                )
            }

            is AssistantCommand.StopMonitoring -> {
                if (isGeofenceActive) {
                    stopMonitoring()
                    appendAssistantReply("Monitoring stopped.", fromVoice)
                } else {
                    appendAssistantReply("Monitoring is already off.", fromVoice)
                }
            }

            is AssistantCommand.StartMonitoring -> {
                val missing = buildList {
                    if (latitude.toDoubleOrNull() == null || longitude.toDoubleOrNull() == null) add("a destination")
                    if (getRecipientNumbers().isEmpty()) add("an emergency contact")
                }
                if (missing.isNotEmpty()) {
                    appendAssistantReply(
                        "I still need ${missing.joinToString(" and ")} before starting.",
                        fromVoice,
                        action = if (latitude.isEmpty()) AssistantAction("Pick on Map", "open_map_picker") else null
                    )
                } else {
                    startMonitoring()
                    appendAssistantReply(
                        "Started monitoring for ${destinationName.ifEmpty { "Destination" }} (${radius}m radius) -> ${getCombinedPhoneString()}.",
                        fromVoice
                    )
                }
            }

            is AssistantCommand.SendTestSms -> {
                promptForTestSms(fromVoice)
            }

            is AssistantCommand.SetRadius -> {
                updateRadius(command.meters.toString())
                appendAssistantReply("Arrival trigger radius set to ${command.meters} meters.", fromVoice)
            }

            is AssistantCommand.SetNotifyAlreadyThere -> {
                appendAssistantReply("Arrival SMS is always enabled when monitoring starts inside the zone.", fromVoice)
            }

            is AssistantCommand.UseCurrentLocation -> {
                if (!hasLocationPermission) {
                    appendAssistantReply("Location permission is required first.", fromVoice)
                    return
                }
                val loc = fetchQuickHighAccuracyLocation()
                if (loc != null) {
                    destinationAccuracyMeters = if (loc.hasAccuracy()) loc.accuracy else null
                    val rev = resolveCurrentLocationName(loc)
                    val label = rev?.first?.takeIf { it.isNotEmpty() } ?: "Current Location"
                    onLocationSelected(loc.latitude, loc.longitude, label, rev?.second ?: "")
                    val accStr = if (loc.hasAccuracy()) " (±${loc.accuracy.toInt()}m)" else ""
                    appendAssistantReply(
                        "Destination set to your current location: $label$accStr.",
                        fromVoice,
                        action = AssistantAction("Save Place", "save_bookmark")
                    )
                } else {
                    appendAssistantReply("Couldn't get a fresh GPS fix. Try 'Pick on Map' to drop a pin.", fromVoice, action = AssistantAction("Pick on Map", "open_map_picker"))
                }
            }

            is AssistantCommand.SaveBookmark -> {
                val targetName = command.name.trim()
                if (latitude.toDoubleOrNull() != null && longitude.toDoubleOrNull() != null) {
                    if (targetName.isNotEmpty()) updateDestinationName(targetName)
                    saveCurrentDestinationBookmark()
                    appendAssistantReply("Saved \"${destinationName}\" at $latitude, $longitude.", fromVoice)
                } else if (hasLocationPermission) {
                    val loc = fetchQuickHighAccuracyLocation()
                    if (loc != null) {
                        val name = targetName.ifEmpty { "Saved Spot" }
                        onLocationSelected(loc.latitude, loc.longitude, name, "Saved GPS Pin")
                        saveCurrentDestinationBookmark()
                        appendAssistantReply("Locked GPS (±${loc.accuracy.toInt()}m) and saved \"$name\".", fromVoice)
                    } else {
                        appendAssistantReply("No destination set and couldn't lock GPS yet. Pick a pin on the map first.", fromVoice, action = AssistantAction("Pick on Map", "open_map_picker"))
                    }
                } else {
                    appendAssistantReply("Set a destination first, then I can bookmark it.", fromVoice)
                }
            }

            is AssistantCommand.WhereAmI -> {
                if (!hasLocationPermission) {
                    appendAssistantReply("Location permission is missing.", fromVoice)
                    return
                }
                val loc = fetchQuickHighAccuracyLocation()
                if (loc == null) {
                    appendAssistantReply("Could not acquire GPS fix right now. Make sure device Location is on.", fromVoice)
                    return
                }
                val rev = resolveCurrentLocationName(loc)
                val coords = "${LocationHelper.formatCoord(loc.latitude)}, ${LocationHelper.formatCoord(loc.longitude)}"
                val acc = if (loc.hasAccuracy()) "±${loc.accuracy.toInt()}m" else "unknown"
                val addrLine = rev?.let { (name, address) ->
                    if (address.isBlank() || address.contains(name, ignoreCase = true)) address.ifBlank { name }
                    else "$name\n$address"
                } ?: "Address unavailable"
                val destLat = latitude.toDoubleOrNull()
                val destLon = longitude.toDoubleOrNull()
                val distLine = if (destLat != null && destLon != null) {
                    val d = LocationHelper.distanceMeters(loc.latitude, loc.longitude, destLat, destLon)
                    val dStr = if (d >= 1000f) String.format(Locale.US, "%.2f km", d / 1000f) else "${d.toInt()} m"
                    "\nStraight-line distance to ${destinationName.ifEmpty { "destination" }}: $dStr"
                } else ""
                appendAssistantReply(
                    "You are at $coords (accuracy $acc).\n$addrLine$distLine",
                    fromVoice,
                    action = AssistantAction("Set This as Destination", "use_current_location")
                )
            }

            is AssistantCommand.CheckStatus -> {
                val loc = if (hasLocationPermission) fetchQuickHighAccuracyLocation() else null
                val accStr = loc?.takeIf { it.hasAccuracy() }?.let { "±${it.accuracy.toInt()}m" } ?: "unavailable"
                val destLat = latitude.toDoubleOrNull()
                val destLon = longitude.toDoubleOrNull()
                val distStr = if (loc != null && destLat != null && destLon != null) {
                    val d = LocationHelper.distanceMeters(loc.latitude, loc.longitude, destLat, destLon)
                    if (d >= 1000f) String.format(Locale.US, "%.2f km", d / 1000f) else "${d.toInt()} m"
                } else TripTrackerState.liveDistanceMeters?.let {
                    if (it >= 1000f) String.format(Locale.US, "%.2f km", it / 1000f) else "${it.toInt()} m"
                } ?: "no destination set"

                val issues = mutableListOf<String>()
                var suggestedAction: AssistantAction? = null
                if (!hasLocationPermission || !hasSmsPermission) {
                    issues.add("Missing Location/SMS permission")
                }
                if (!hasBackgroundLocationPermission) {
                    issues.add("Background location not set to 'Allow all the time'")
                    suggestedAction = AssistantAction("Fix Background Location", "fix_bg_location")
                }
                if (isBatteryOptimized) {
                    issues.add("Battery optimization enabled")
                    if (suggestedAction == null) suggestedAction = AssistantAction("Allow Unrestricted", "fix_battery")
                }
                val statusSummary = buildString {
                    append("Monitoring: ${if (isGeofenceActive) "ACTIVE" else "OFF"}\n")
                    append("Destination: ${destinationName.ifEmpty { "Not set" }}\n")
                    append("Straight-line distance: $distStr\n")
                    append("Radius: ${radius}m\n")
                    append("GPS accuracy: $accStr\n")
                    append("Contact: ${getCombinedPhoneString().ifEmpty { "Not set" }}")
                    if (issues.isNotEmpty()) {
                        append("\n⚠️ Needs attention: ${issues.joinToString("; ")}")
                    } else {
                        append("\n✅ All permissions & tracking checks look healthy.")
                    }
                }
                appendAssistantReply(statusSummary, fromVoice, action = suggestedAction)
            }

            is AssistantCommand.SetContact -> {
                val res = resolveMultipleContacts(command.queries, preloadedContacts)
                appendAssistantReply(res.note, fromVoice, contacts = res.suggestions, action = res.fallbackAction)
            }

            is AssistantCommand.SetDestination -> {
                if (!command.explicit && exactRecent(command.query).isEmpty() && answerWithCloudChat(fromVoice)) return
                if (!command.explicit && hasContactsPermission && command.query.split(Regex("\\s+")).size <= 3) {
                    val contactMatches = withContext(Dispatchers.Default) {
                        val contacts = preloadedContacts ?: loadAllContacts()
                        val aliasTarget = getLearnedAlias(command.query)
                        ContactMatcher.findBestMatches(aliasTarget ?: command.query, contacts, minScore = 0.72)
                    }
                    if (contactMatches.isNotEmpty()) {
                        val results = resolvePlacesForAssistant(command.query)
                        val topContact = contactMatches.first()
                        pendingVoiceContactQuery = command.query
                        appendAssistantReply(
                            "Did you mean contact ${topContact.name} or destination \"${command.query}\"? Tap one:",
                            fromVoice,
                            places = results.take(2),
                            contacts = contactMatches.take(2).map { it.name to it.number }
                        )
                        return
                    }
                }
                val results = resolvePlacesForAssistant(command.query)
                handleDestinationResolution(command.query, results, fromVoice, startAfter = false)
            }

            is AssistantCommand.CompoundSetup -> {
                val notes = mutableListOf<String>()
                var pendingPlaces: List<PlaceResult> = emptyList()
                var suggestedContacts: List<Pair<String, String>> = emptyList()
                var contactMatched = true
                var action: AssistantAction? = null

                command.radiusMeters?.let { rad ->
                    updateRadius(rad.toString())
                    notes.add("Radius -> ${rad}m")
                }

                if (command.contactQueries.isNotEmpty()) {
                    val res = resolveMultipleContacts(command.contactQueries, preloadedContacts)
                    notes.add(res.note)
                    suggestedContacts = res.suggestions
                    contactMatched = res.matched
                    if (!res.matched && res.fallbackAction != null) {
                        action = res.fallbackAction
                    }
                }

                var destinationResolved = command.destinationQuery == null
                command.destinationQuery?.let { dQuery ->
                    val results = resolvePlacesForAssistant(dQuery)
                    if (results.isEmpty()) {
                        notes.add("Couldn't find \"$dQuery\". Tap 'Pick on Map' to drop a pin.")
                        if (action == null) action = AssistantAction("Pick on Map", "open_map_picker")
                    } else {
                        val top = results.first()
                        if (!top.isApproximateArea) {
                            destinationResolved = true
                            onLocationSelected(
                                top.latitude,
                                top.longitude,
                                top.name,
                                top.address,
                                if (command.radiusMeters == null) top.suggestedRadiusMeters else null
                            )
                            val distInfo = top.distanceMetersFromUser?.let { d ->
                                if (d >= 1000f) String.format(Locale.US, " (%.1f km away)", d / 1000f)
                                else " (${d.toInt()} m away)"
                            } ?: ""
                            val radNote = if (top.suggestedRadiusMeters != null && command.radiusMeters == null) {
                                " (${radius}m area radius)"
                            } else ""
                            notes.add("Destination -> ${top.name}$distInfo$radNote")
                        } else {
                            pendingPlaces = results.take(4)
                            notes.add("Pick the exact match for \"$dQuery\" below or use Map Pin:")
                            if (action == null) action = AssistantAction("Pick on Map", "open_map_picker")
                        }
                    }
                }

                if (command.startMonitoring && destinationResolved && contactMatched && pendingPlaces.isEmpty() &&
                    latitude.toDoubleOrNull() != null && getRecipientNumbers().isNotEmpty() &&
                    hasLocationPermission && hasSmsPermission
                ) {
                    startMonitoring()
                    notes.add("Monitoring started!")
                }

                appendAssistantReply(
                    notes.joinToString("\n"),
                    fromVoice,
                    places = pendingPlaces,
                    contacts = suggestedContacts,
                    action = action
                )
            }
        }
    }

    private suspend fun answerWithCloudChat(fromVoice: Boolean): Boolean {
        val session = liveSession?.takeIf { useCloudChat && it.chatAllowed } ?: return false
        val revision = chatRevision
        val history = assistantMessages
        val reply = try {
            LiveBackend.askAssistant(session.token, history).takeIf { it.isNotBlank() }
        } catch (_: java.io.IOException) {
            null
        } catch (_: org.json.JSONException) {
            null
        }
        if (revision != chatRevision || !useCloudChat || liveSession?.token != session.token) return true
        appendAssistantReply(reply ?: "I couldn’t reach AI chat. Local commands such as checking GPS and setting a destination still work.", fromVoice)
        return true
    }

    private fun handleDestinationResolution(
        query: String,
        results: List<PlaceResult>,
        fromVoice: Boolean,
        startAfter: Boolean
    ) {
        if (results.isEmpty()) {
            appendAssistantReply(
                "No exact match for \"$query\". Drop a pin on the map or paste coordinates/Maps link.",
                fromVoice,
                action = AssistantAction("Pick on Map", "open_map_picker")
            )
            return
        }
        val top = results.first()
        if (results.size == 1 || top.isSavedPlace || !top.isApproximateArea) {
            selectPlace(top)
            val distInfo = top.distanceMetersFromUser?.let { d ->
                if (d >= 1000f) String.format(Locale.US, " (%.1f km away)", d / 1000f) else " (${d.toInt()} m away)"
            } ?: ""
            val suffix = if (top.isApproximateArea) "\n⚠️ Area center only—verify with Map Pin if needed." else ""
            if (startAfter && getRecipientNumbers().isNotEmpty()) {
                startMonitoring()
            }
            appendAssistantReply(
                "Destination set to ${top.name}$distInfo.$suffix",
                fromVoice,
                places = if (results.size > 1) results.drop(1).take(3) else emptyList(),
                action = if (top.isApproximateArea) AssistantAction("Verify on Map", "open_map_picker") else AssistantAction("Start Monitoring", "start_monitoring")
            )
        } else {
            appendAssistantReply(
                "Found ${results.size} matches for \"$query\" (area-level). Tap one to set or use Map Pin:",
                fromVoice,
                places = results.take(4),
                action = AssistantAction("Pick on Map", "open_map_picker")
            )
        }
    }

    fun triggerAssistantAction(actionKey: String) {
        when (actionKey) {
            "start_monitoring" -> {
                startMonitoring()
                if (isGeofenceActive) {
                    appendAssistantReply("Monitoring started for ${destinationName.ifEmpty { "Destination" }}.", false)
                }
            }
            "stop_monitoring" -> {
                stopMonitoring()
                appendAssistantReply("Monitoring stopped.", false)
            }
            "open_map_picker" -> {
                showAssistantSheet = false
                openMapPicker()
            }
            "fix_bg_location" -> openAppSettings(context)
            "fix_battery" -> requestBatteryOptimizationExemption(context)
            "save_bookmark" -> saveCurrentDestinationBookmark()
            "use_current_location" -> sendAssistantMessage("use current location", fromVoice = false)
            "open_directions" -> openDirections(context)
        }
    }

    private data class ContactResolution(
        val note: String,
        val matched: Boolean,
        val suggestions: List<Pair<String, String>> = emptyList(),
        val fallbackAction: AssistantAction? = null
    )

    private suspend fun resolveMultipleContacts(
        queries: List<String>,
        preloadedContacts: List<Pair<String, String>>? = null
    ): ContactResolution {
        if (queries.isEmpty()) return ContactResolution("No contact specified.", matched = false)

        // Compute contact matches off the main thread so large phonebooks never cause ANR
        val prepared = withContext(Dispatchers.Default) {
            val allContacts = preloadedContacts ?: loadAllContacts()
            queries.take(2).map { q ->
                val digits = q.replace(Regex("[^0-9+]"), "")
                val isRawPhone = digits.length >= 7 && q.none { it.isLetter() }
                val matches = if (!isRawPhone && hasContactsPermission) {
                    val aliasTarget = getLearnedAlias(q)
                    ContactMatcher.findBestMatches(aliasTarget ?: q, allContacts, minScore = 0.42)
                } else emptyList()
                Triple(q, isRawPhone, matches to allContacts.take(3))
            }
        }

        val notes = mutableListOf<String>()
        val suggestions = mutableListOf<Pair<String, String>>()
        var allMatched = true
        var fallbackAction: AssistantAction? = null

        prepared.forEachIndexed { idx, (q, isRawPhone, pair) ->
            val (matches, fallbackContacts) = pair
            val res = applySingleContactResolution(
                query = q,
                slot = idx + 1,
                isRawPhone = isRawPhone,
                matches = matches,
                fallbackContacts = fallbackContacts
            )
            notes.add(res.note)
            suggestions.addAll(res.suggestions)
            if (!res.matched) {
                allMatched = false
                if (fallbackAction == null) fallbackAction = res.fallbackAction
            }
        }
        return ContactResolution(
            note = notes.joinToString("\n"),
            matched = allMatched,
            suggestions = suggestions.distinctBy { it.first },
            fallbackAction = fallbackAction
        )
    }

    private fun applySingleContactResolution(
        query: String,
        slot: Int,
        isRawPhone: Boolean,
        matches: List<ContactMatcher.Match>,
        fallbackContacts: List<Pair<String, String>>
    ): ContactResolution {
        if (isRawPhone) {
            if (slot == 1) onContactSelected("", query.trim())
            else {
                showSecondaryContact = true
                onSecondaryContactSelected("", query.trim())
            }
            return ContactResolution("Contact -> $query", matched = true)
        }
        if (!hasContactsPermission) {
            return ContactResolution(
                "Contacts permission is needed to look up \"$query\" by name.",
                matched = false,
                fallbackAction = AssistantAction("Pick from Contacts", "pick_contact")
            )
        }


        if (matches.isEmpty()) {
            pendingVoiceContactQuery = query
            return ContactResolution(
                "Couldn't find \"$query\" in contacts. Tap below to pick:",
                matched = false,
                suggestions = fallbackContacts,
                fallbackAction = AssistantAction("Pick from Contacts", "pick_contact")
            )
        }

        val top = matches.first()
        val secondScore = matches.getOrNull(1)?.score ?: 0.0
        val clearLead = (top.score - secondScore) >= 0.08
        val isExactish = top.score >= 0.88

        if (top.score >= 0.60 || (top.score >= 0.54 && clearLead)) {
            if (slot == 1) {
                onContactSelected(top.name, top.number)
            } else {
                showSecondaryContact = true
                onSecondaryContactSelected(top.name, top.number)
            }
            pendingVoiceContactQuery = if (isExactish) null else query
            val labelPrefix = if (slot == 1) "Contact" else "2nd Contact"
            val note = "$labelPrefix -> ${top.name} (${top.number})"
            val alternatives = if (!isExactish && matches.size > 1) {
                matches.drop(1).take(2).map { it.name to it.number }
            } else emptyList()
            return ContactResolution(note, matched = true, suggestions = alternatives)
        }

        pendingVoiceContactQuery = query
        return ContactResolution(
            "Choose a contact:",
            matched = false,
            suggestions = matches.take(4).map { it.name to it.number },
            fallbackAction = AssistantAction("Pick from Contacts", "pick_contact")
        )
    }

    private fun loadAllContacts(): List<Pair<String, String>> {
        val now = System.currentTimeMillis()
        if (cachedContacts.isNotEmpty() && now - cachedContactsTimeMs < 60_000L) {
            return cachedContacts
        }
        val results = mutableListOf<Pair<String, String>>()
        val seenNames = HashSet<String>()
        try {
            val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            context.contentResolver.query(uri, projection, null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIdx)?.trim() ?: continue
                    val num = cursor.getString(numIdx)?.trim() ?: continue
                    if (name.isNotEmpty() && num.isNotEmpty() && seenNames.add(name.lowercase(Locale.US))) {
                        results.add(name to num)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w("ArriveSafeVM", "Contact lookup failed: ${e.message}")
        }
        cachedContacts = results
        cachedContactsTimeMs = now
        return results
    }

    private suspend fun resolvePlacesForAssistant(query: String): List<PlaceResult> {
        val directory = TownshipPlaces.search(query)
        if (directory.isNotEmpty() && TownshipPlaces.isTownshipQuery(query)) {
            return (findSavedPlaces(query) + directory)
                .distinctBy { it.latitude to it.longitude }.take(5)
        }
        val remembered = exactRecent(query)
        if (remembered.isNotEmpty() && findSavedPlaces(query).isEmpty() && directory.isEmpty()) return remembered
        return kotlinx.coroutines.withContext(Dispatchers.IO) {
            val biasLoc = getBiasLocation()
            val biasLat = biasLoc?.latitude
            val biasLon = biasLoc?.longitude

            val parsedPin = LocationHelper.parseCoordinatesOrMapsLink(query, resolveShortLinks = true)
            if (parsedPin != null) {
                val rev = reverseGeocodeNameAndAddress(parsedPin.latitude, parsedPin.longitude)
                return@withContext listOf(
                    parsedPin.copy(
                        name = if (LocationHelper.needsPinName(parsedPin.name)) rev?.first ?: parsedPin.name else parsedPin.name,
                        address = rev?.second ?: parsedPin.address,
                        distanceMetersFromUser = biasLat?.let { bLat ->
                            biasLon?.let { bLon ->
                                LocationHelper.distanceMeters(bLat, bLon, parsedPin.latitude, parsedPin.longitude)
                            }
                        }
                    )
                )
            }

            val normalizedQuery = LocationHelper.normalizePlaceSearch(query)
            val matchingSaved = findSavedPlaces(normalizedQuery)
            val genericWords = setOf("college", "university", "campus", "school", "institute", "road", "street", "nagar", "township")
            val tokens = PlaceNames.words(normalizedQuery).filterNot { it in genericWords }
                .ifEmpty { PlaceNames.words(normalizedQuery) }

            val online = searchOnlinePlaces(normalizedQuery, biasLat, biasLon, limit = 5)
            val combined = PlaceNames.rank(normalizedQuery, matchingSaved + directory + online)
            val deduped = mutableListOf<PlaceResult>()
            for (item in combined) {
                val dup = deduped.any { !item.isSavedPlace && LocationHelper.distanceMeters(it.latitude, it.longitude, item.latitude, item.longitude) < 40f }
                if (!dup) {
                    val dist = if (biasLat != null && biasLon != null) {
                        LocationHelper.distanceMeters(biasLat, biasLon, item.latitude, item.longitude)
                    } else null
                    val hay = placeSearchText(item)
                    val missing = tokens.isNotEmpty() && tokens.any { !hay.contains(it) }
                    deduped.add(item.copy(distanceMetersFromUser = dist, isApproximateArea = item.isApproximateArea ||
                        (!item.isSavedPlace && item !in directory && missing)))
                }
            }
            deduped.take(5)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun acquireHighAccuracyLocation(
        maxWaitMs: Long,
        targetAccuracyMeters: Float,
        maxAcceptableAccuracyMeters: Float
    ): Location? {
        if (!hasLocationPermission) return null

        // Fast-path only if lastLocation is genuinely fresh (<= 10s) and already within target accuracy
        val quickLast = getRecentUsableLastLocation(
            maxAgeMillis = 10_000L,
            maxAccuracyMeters = targetAccuracyMeters
        )
        if (quickLast != null) return quickLast

        return kotlinx.coroutines.withTimeoutOrNull(maxWaitMs + 500L) {
            suspendCancellableCoroutine { cont ->
                var bestLocation: Location? = null
                var completed = false
                var refineJob: Job? = null
                var timeoutJob: Job? = null

                val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 800L)
                    .setMinUpdateIntervalMillis(400L)
                    .setMinUpdateDistanceMeters(0f)
                    .setGranularity(Granularity.GRANULARITY_FINE)
                    .setWaitForAccurateLocation(true)
                    .setMaxUpdateAgeMillis(0L)
                    .build()

                lateinit var callback: LocationCallback

                fun finish(loc: Location?) {
                    if (completed) return
                    completed = true
                    refineJob?.cancel()
                    timeoutJob?.cancel()
                    try {
                        fusedLocationClient.removeLocationUpdates(callback)
                    } catch (_: Exception) {}
                    if (activeLocationCallback === callback) {
                        activeLocationCallback = null
                    }
                    if (cont.isActive) cont.resume(loc)
                }

                callback = object : LocationCallback() {
                    override fun onLocationResult(result: LocationResult) {
                        if (completed) return
                        for (loc in result.locations) {
                            if (!LocationHelper.isLocationFresh(loc, 30_000L)) continue
                            val locAcc = if (loc.hasAccuracy() && loc.accuracy > 0f) loc.accuracy else continue

                            val currentBest = bestLocation
                            val bestAcc = currentBest?.takeIf { it.hasAccuracy() }?.accuracy
                            if (LocationAccuracyFilter.isBetterFix(
                                    currentBestAccuracy = bestAcc,
                                    currentBestTimeMs = currentBest?.time ?: 0L,
                                    candidateAccuracy = locAcc,
                                    candidateTimeMs = loc.time
                                )
                            ) {
                                bestLocation = loc
                            }

                            if (locAcc <= targetAccuracyMeters) {
                                finish(loc)
                                return
                            }

                            // Once we have a decent GPS fix (<= 45m), allow 1.5s more for GNSS convergence
                            if (locAcc <= 45f && refineJob == null) {
                                refineJob = viewModelScope.launch {
                                    delay(1_500L)
                                    val chosen = bestLocation?.takeIf {
                                        it.hasAccuracy() && it.accuracy <= maxAcceptableAccuracyMeters
                                    }
                                    finish(chosen)
                                }
                            }
                        }
                    }
                }

                activeLocationCallback = callback
                cont.invokeOnCancellation {
                    completed = true
                    refineJob?.cancel()
                    timeoutJob?.cancel()
                    try {
                        fusedLocationClient.removeLocationUpdates(callback)
                    } catch (_: Exception) {}
                    if (activeLocationCallback === callback) {
                        activeLocationCallback = null
                    }
                }

                try {
                    fusedLocationClient.requestLocationUpdates(request, callback, Looper.getMainLooper())
                } catch (_: Exception) {
                    finish(null)
                    return@suspendCancellableCoroutine
                }

                // Also kick a fine CurrentLocationRequest to nudge GNSS hardware immediately
                try {
                    val quickReq = CurrentLocationRequest.Builder()
                        .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
                        .setGranularity(Granularity.GRANULARITY_FINE)
                        .setMaxUpdateAgeMillis(0L)
                        .setDurationMillis(maxWaitMs)
                        .build()
                    fusedLocationClient.getCurrentLocation(quickReq, null)
                        .addOnSuccessListener { loc ->
                            if (completed || loc == null) return@addOnSuccessListener
                            if (!LocationHelper.isLocationFresh(loc, 30_000L) || !loc.hasAccuracy() || loc.accuracy <= 0f) return@addOnSuccessListener
                            val currentBest = bestLocation
                            val bestAcc = currentBest?.takeIf { it.hasAccuracy() }?.accuracy
                            if (LocationAccuracyFilter.isBetterFix(bestAcc, currentBest?.time ?: 0L, loc.accuracy, loc.time)) {
                                bestLocation = loc
                            }
                            if (loc.accuracy <= targetAccuracyMeters) {
                                finish(loc)
                            }
                        }
                } catch (_: Exception) {}

                timeoutJob = viewModelScope.launch {
                    delay(maxWaitMs)
                    if (!completed) {
                        val candidate = bestLocation?.takeIf {
                            it.hasAccuracy() && it.accuracy in 0.1f..maxAcceptableAccuracyMeters
                        }
                        if (candidate != null) {
                            finish(candidate)
                        } else {
                            fusedLocationClient.lastLocation
                                .addOnSuccessListener { lastLoc ->
                                    val usableLast = lastLoc?.takeIf {
                                        LocationHelper.isLocationUsable(
                                            it,
                                            maxAgeMillis = 30_000L,
                                            maxAccuracyMeters = maxAcceptableAccuracyMeters
                                        )
                                    }
                                    finish(usableLast)
                                }
                                .addOnFailureListener { finish(null) }
                        }
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun getRecentUsableLastLocation(
        maxAgeMillis: Long,
        maxAccuracyMeters: Float
    ): Location? {
        if (!hasLocationPermission) return null
        return suspendCancellableCoroutine { cont ->
            fusedLocationClient.lastLocation
                .addOnSuccessListener { loc ->
                    val usable = loc?.takeIf {
                        LocationHelper.isLocationUsable(it, maxAgeMillis, maxAccuracyMeters)
                    }
                    if (cont.isActive) cont.resume(usable)
                }
                .addOnFailureListener { if (cont.isActive) cont.resume(null) }
        }
    }

    /**
     * Refreshes the straight-line (as-the-crow-flies) distance from the
     * current location to the saved destination pin.
     */
    fun refreshRoadDistance() {
        roadDistanceJob?.cancel()
        roadDistanceMeters = null
        val destLat = latitude.toDoubleOrNull() ?: return
        val destLon = longitude.toDoubleOrNull() ?: return
        roadDistanceJob = viewModelScope.launch {
            var current = getRecentUsableLastLocation(300_000L, 1000f)
            if (current == null) {
                // The location may arrive shortly; retry once after a short delay.
                delay(5_000)
                current = getRecentUsableLastLocation(300_000L, 1000f)
            }
            val loc = current ?: return@launch
            roadDistanceMeters = LocationHelper.distanceMeters(loc.latitude, loc.longitude, destLat, destLon)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun fetchQuickHighAccuracyLocation(): Location? {
        return acquireHighAccuracyLocation(
            maxWaitMs = 4_500L,
            targetAccuracyMeters = LocationAccuracyFilter.TARGET_HIGH_PRECISION_METERS,
            maxAcceptableAccuracyMeters = 180f
        )
    }

    private fun loadSavedPlaces() {
        val raw = prefs.getString("saved_places_json", null) ?: return
        try {
            val arr = JSONArray(raw)
            val list = mutableListOf<PlaceResult>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    PlaceResult(
                        name = obj.getString("name"),
                        address = obj.optString("address", ""),
                        latitude = obj.getDouble("lat"),
                        longitude = obj.getDouble("lon"),
                        isSavedPlace = true
                    )
                )
            }
            savedPlaces = list
        } catch (_: Exception) {}
    }

    fun saveCurrentDestinationBookmark() {
        val lat = latitude.toDoubleOrNull() ?: return
        val lon = longitude.toDoubleOrNull() ?: return
        val name = destinationName.trim().ifEmpty { "Pinned Location" }
        saveMapBookmark(lat, lon, name, resolvedAddress)
    }

    fun saveMapBookmark(lat: Double, lon: Double, name: String, address: String) {
        if (name.isBlank() || !LocationHelper.isValidLatLon(lat, lon)) return
        val updated = savedPlaces.filterNot { it.name.equals(name, ignoreCase = true) } +
            PlaceResult(
                name = name,
                address = address.ifEmpty { "Saved Pin: ${LocationHelper.formatCoord(lat)}, ${LocationHelper.formatCoord(lon)}" },
                latitude = lat,
                longitude = lon,
                isSavedPlace = true
            )
        savedPlaces = updated
        val arr = JSONArray()
        updated.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("name", p.name)
                    put("address", p.address)
                    put("lat", p.latitude)
                    put("lon", p.longitude)
                }
            )
        }
        prefs.edit().putString("saved_places_json", arr.toString()).apply()
        Toast.makeText(context, "Saved \"$name\" for instant search next time", Toast.LENGTH_SHORT).show()
    }

    fun updatePermissionStatus() {
        val loc = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val sms = ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
        val contacts = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        val bg = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val notif = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val audio = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        hasLocationPermission = loc
        hasCoarseOnlyLocationPermission = coarse && !loc
        hasSmsPermission = sms
        hasContactsPermission = contacts
        hasBackgroundLocationPermission = bg
        hasNotificationPermission = notif
        hasRecordAudioPermission = audio

        refreshBatteryOptimizationStatus()

        if (isGeofenceActive && (!loc || !sms || !bg)) {
            stopMonitoring()
        }
    }

    fun refreshBatteryOptimizationStatus() {
        isBatteryOptimized = !BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)
    }

    fun requestBatteryOptimizationExemption(context: Context) {
        BatteryOptimizationHelper.requestIgnoreBatteryOptimizations(context)
    }

    fun updateRadius(newRadius: String) {
        radius = newRadius
        prefs.edit().putString("last_radius", newRadius).apply()
        if (isGeofenceActive) {
            stopMonitoring()
            Toast.makeText(context, "Trigger radius updated. Tap Start Monitoring to apply.", Toast.LENGTH_SHORT).show()
        }
    }

    fun onMessageChanged(newMessage: String) {
        message = newMessage
        prefs.edit().putString("last_message", newMessage).apply()
    }

    fun openMapPicker() {
        mapBiasJob?.cancel()
        mapBiasJob = viewModelScope.launch {
            val quickLoc = getRecentUsableLastLocation(maxAgeMillis = 60_000L, maxAccuracyMeters = 200f)
            userBiasLat = quickLoc?.latitude
            userBiasLon = quickLoc?.longitude
            userBiasAccuracyMeters = quickLoc?.takeIf { it.hasAccuracy() }?.accuracy

            val destLat = latitude.toDoubleOrNull()
            val destLon = longitude.toDoubleOrNull()
            val initialLoc = quickLoc ?: if (destLat == null || destLon == null) acquireHighAccuracyLocation(
                maxWaitMs = 2_500L,
                targetAccuracyMeters = 35f,
                maxAcceptableAccuracyMeters = 250f
            ) else null
            if (initialLoc != null) {
                userBiasLat = initialLoc.latitude
                userBiasLon = initialLoc.longitude
                userBiasAccuracyMeters = initialLoc.takeIf { it.hasAccuracy() }?.accuracy
            }
            mapInitLat = destLat ?: initialLoc?.latitude ?: 0.0
            mapInitLon = destLon ?: initialLoc?.longitude ?: 0.0
            showMapPicker = true

            // Keep refining user dot in the background if fix is missing or coarser than 25m
            val currentAcc = userBiasAccuracyMeters
            if (hasLocationPermission && (currentAcc == null || currentAcc > 25f)) {
                val refined = acquireHighAccuracyLocation(
                    maxWaitMs = 5_000L,
                    targetAccuracyMeters = 15f,
                    maxAcceptableAccuracyMeters = 150f
                )
                if (refined != null) {
                    userBiasLat = refined.latitude
                    userBiasLon = refined.longitude
                    userBiasAccuracyMeters = refined.takeIf { it.hasAccuracy() }?.accuracy
                }
            }
        }
    }

    suspend fun lookupPinAddress(lat: Double, lon: Double): Pair<String, String>? {
        return withContext(Dispatchers.IO) {
            reverseGeocodeNameAndAddress(lat, lon)
        }
    }

    internal suspend fun searchPlacesForMapPicker(
        query: String, offlineOnly: Boolean, center: MapPoint, submitted: Boolean
    ): List<PlaceResult> {
        if (LocationHelper.isCoordinateOrMapsInput(query)) {
            if (!offlineOnly && submitted) return resolvePlacesForAssistant(query)
            return listOfNotNull(LocationHelper.parseCoordinatesOrMapsLink(query, resolveShortLinks = false))
        }
        val local = findSavedPlaces(query) + TownshipPlaces.search(query)
        return withContext(Dispatchers.IO) {
            val indexed = offlinePlaces.search(query)
            if (offlineOnly) return@withContext (local + indexed)
                .distinctBy { it.latitude to it.longitude }.take(20)
            val bias = center.takeUnless { it.latitude == 0.0 && it.longitude == 0.0 }
            val online = searchOnlinePlaces(
                LocationHelper.normalizePlaceSearch(query), bias?.latitude, bias?.longitude,
                limit = 15, explicitSearch = submitted
            )
            PlaceNames.mapMatches(query, local + exactRecent(query) + online + indexed, bias)
        }
    }

    internal fun importOfflinePlaces(uri: Uri) {
        if (importingOfflinePlaces) return
        importingOfflinePlaces = true
        viewModelScope.launch {
            try {
                offlinePlaces.install(uri)
                offlinePlacesInstalled = true
                Toast.makeText(context, "Offline places imported.", Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(context, "Could not import this offline places index.", Toast.LENGTH_LONG).show()
            } finally {
                importingOfflinePlaces = false
            }
        }
    }

    internal suspend fun previewMapRoute(lat: Double, lon: Double, mode: RouteMode): RoutePreview {
        if (!LocationHelper.isValidLatLon(lat, lon)) return RoutePreview.Unavailable("Choose a destination pin first.")
        val fix = getRecentUsableLastLocation(maxAgeMillis = 45_000L, maxAccuracyMeters = 150f)
            ?: acquireHighAccuracyLocation(maxWaitMs = 4_000L, targetAccuracyMeters = 40f, maxAcceptableAccuracyMeters = 150f)
            ?: return RoutePreview.Unavailable("Couldn’t get your current location. Check location permission and try again.")
        return OpenMapServices.previewRoute(
            origin = MapPoint(fix.latitude, fix.longitude),
            destination = MapPoint(lat, lon),
            mode = mode
        )
    }

    fun confirmMapPin(lat: Double, lon: Double, name: String, address: String) {
        showMapPicker = false
        val label = name.trim().takeUnless(LocationHelper::needsPinName)
        val latText = LocationHelper.formatCoord(lat)
        val lonText = LocationHelper.formatCoord(lon)
        if (latitude == latText && longitude == lonText) {
            if (label != null && label != destinationName) {
                updateDestinationName(label)
            } else if (LocationHelper.needsPinName(destinationName)) {
                resolveSavedPinName(lat, lon)
            }
            return
        }
        destinationAccuracyMeters = null
        onLocationSelected(
            lat, lon,
            label ?: "Pinned Location",
            address.ifBlank { "Map Pin: $latText, $lonText" }
        )
        if (label == null) resolveSavedPinName(lat, lon)
    }

    private fun resolveSavedPinName(lat: Double, lon: Double) {
        if (!LocationHelper.isValidLatLon(lat, lon)) return
        val originalName = destinationName
        if (originalName != "Pinned Location") updateDestinationName("Pinned Location")
        val bookmark = findSavedPlaceNearPin(lat, lon)
        pinNameJob?.cancel()
        pinNameJob = viewModelScope.launch {
            val (name, address) = bookmark?.let { it.name to it.address } ?: lookupPinAddress(lat, lon) ?: return@launch
            if (!LocationHelper.needsPinName(name) && !isPlusCode(name.substringBefore(",").trim())) {
                updateResolvedDestination(lat, lon, "Pinned Location", name, address, allowDuringMonitoring = true)
            }
        }
    }

    fun openInMaps(context: Context) {
        val lat = latitude.toDoubleOrNull()
        val lon = longitude.toDoubleOrNull()
        if (lat == null || lon == null) {
            Toast.makeText(context, "Please set a destination or use current location first", Toast.LENGTH_SHORT).show()
            return
        }

        val label = Uri.encode(destinationName.ifEmpty { "Destination" })
        val uri = Uri.parse("geo:$lat,$lon?q=$lat,$lon($label)")
        launchMaps(context, uri, Uri.parse("https://maps.google.com/?q=$lat,$lon"))
    }

    fun searchInGoogleMaps(context: Context, query: String) {
        val encoded = Uri.encode(query.trim())
        launchMaps(
            context,
            Uri.parse("geo:0,0?q=$encoded"),
            Uri.parse("https://www.google.com/maps/search/?api=1&query=$encoded")
        )
    }

    fun openPinDirections(context: Context, lat: Double, lon: Double) {
        val uri = Uri.parse(LocationHelper.directionsUrl(lat, lon) ?: return)
        launchMaps(context, uri, uri)
    }

    fun openDirections(context: Context) {
        if (isOpeningDirections) return
        val savedLat = latitude
        val savedLon = longitude
        val lat = savedLat.toDoubleOrNull()
        val lon = savedLon.toDoubleOrNull()
        if (lat == null || lon == null || !LocationHelper.isValidLatLon(lat, lon)) {
            Toast.makeText(context, "Set a destination pin to get directions.", Toast.LENGTH_SHORT).show()
            return
        }
        viewModelScope.launch {
            isOpeningDirections = true
            try {
                val origin = if (hasLocationPermission) acquireHighAccuracyLocation(
                    maxWaitMs = 3_000L,
                    targetAccuracyMeters = 25f,
                    maxAcceptableAccuracyMeters = 40f
                )?.takeIf { LocationHelper.isLocationUsable(it, 10_000L, 40f) } else null
                if (latitude != savedLat || longitude != savedLon || showMapPicker || isLocating) return@launch
                val url = LocationHelper.directionsUrl(lat, lon, origin?.latitude, origin?.longitude) ?: return@launch
                val uri = Uri.parse(url)
                launchMaps(context, uri, uri)
            } finally {
                isOpeningDirections = false
            }
        }
    }

    private fun launchMaps(context: Context, appUri: Uri, webUri: Uri) {
        val mapIntent = Intent(Intent.ACTION_VIEW, appUri).apply {
            setPackage("com.google.android.apps.maps")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            context.startActivity(mapIntent)
        } catch (_: android.content.ActivityNotFoundException) {
            val webIntent = Intent(Intent.ACTION_VIEW, webUri).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            try {
                context.startActivity(webIntent)
            } catch (_: android.content.ActivityNotFoundException) {
                Toast.makeText(context, "No map app or browser is available.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun openAppSettings(context: Context) {
        val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        context.startActivity(intent)
    }

    private fun buildCleanVoiceBubbleText(rawText: String, contacts: List<Pair<String, String>>): String {
        if (contacts.isEmpty()) return rawText
        val parsed = AssistantCommandParser.parse(rawText)
        val queries = when (parsed) {
            is AssistantCommand.CompoundSetup -> parsed.contactQueries
            is AssistantCommand.SetContact -> parsed.queries
            else -> emptyList()
        }
        var cleaned = rawText
        for (q in queries) {
            val alias = getLearnedAlias(q)
            val top = ContactMatcher.findBestMatches(alias ?: q, contacts, minScore = 0.60).firstOrNull()
            if (top != null && !q.equals(top.name, ignoreCase = true)) {
                cleaned = cleaned.replace(q, top.name, ignoreCase = true)
            }
        }
        return cleaned
    }

    private fun isPlusCode(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        return text.trim().matches(Regex("^[23456789CFGHJMPQRVWX]{4,8}[+\\-][23456789CFGHJMPQRVWX]{2,5}$", RegexOption.IGNORE_CASE))
    }

    private fun getBestNameForAddress(address: Address): String {
        val full = address.getAddressLine(0) ?: ""
        val feature = address.featureName?.takeUnless {
            isPlusCode(it) || it == address.subAdminArea || it == address.adminArea || it == address.countryName
        }
        val thoroughfare = address.thoroughfare?.takeUnless { isPlusCode(it) }
        val locality = address.locality?.takeUnless { isPlusCode(it) }
        val subLocality = address.subLocality?.takeUnless { isPlusCode(it) }

        val isDoorNumber = feature != null && feature.matches(Regex("^[0-9]+[/-]?[0-9A-Za-z]*$"))
        val cleanStreet = thoroughfare?.replace(Regex("\\bLn\\b", RegexOption.IGNORE_CASE), "Lane")

        return when {
            feature != null && !isDoorNumber && feature.length > 3 && feature != thoroughfare -> {
                if (!locality.isNullOrEmpty() && !feature.contains(locality, ignoreCase = true)) {
                    "$feature, $locality"
                } else {
                    feature
                }
            }
            !cleanStreet.isNullOrEmpty() && !subLocality.isNullOrEmpty() -> {
                if (!locality.isNullOrEmpty()) "$cleanStreet, $subLocality, $locality" else "$cleanStreet, $subLocality"
            }
            !cleanStreet.isNullOrEmpty() -> {
                if (!locality.isNullOrEmpty()) "$cleanStreet, $locality" else cleanStreet
            }
            !subLocality.isNullOrEmpty() -> {
                if (!locality.isNullOrEmpty()) "$subLocality, $locality" else subLocality
            }
            !locality.isNullOrEmpty() -> locality
            full.isNotEmpty() -> {
                val parts = full.split(",")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && !isPlusCode(it) && !it.matches(Regex("^[0-9]+[/-]?[0-9A-Za-z]*$")) }
                if (parts.size >= 2) "${parts[0]}, ${parts[1]}" else parts.firstOrNull() ?: "Destination"
            }
            else -> "Destination"
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun getBiasLocation(): Location? {
        if (!hasLocationPermission) return null
        val recent = getRecentUsableLastLocation(maxAgeMillis = 120_000L, maxAccuracyMeters = 250f)
        if (recent != null) return recent
        return acquireHighAccuracyLocation(
            maxWaitMs = 3_500L,
            targetAccuracyMeters = 50f,
            maxAcceptableAccuracyMeters = 300f
        )
    }

    fun searchLocation(query: String, submit: Boolean = false) {
        searchQuery = query
        searchJob?.cancel()

        val trimmedQuery = query.trim()
        val looksLikeCoordsOrUrl = LocationHelper.isCoordinateOrMapsInput(trimmedQuery)

        // Show direct coordinate / full URL pins immediately, without waiting for the async path.
        if (looksLikeCoordsOrUrl) {
            val directPin = LocationHelper.parseCoordinatesOrMapsLink(trimmedQuery, resolveShortLinks = false)
            if (directPin != null) {
                searchResults = listOf(directPin)
                isSearching = false
                return
            }
        }

        val directory = if (looksLikeCoordsOrUrl) emptyList() else TownshipPlaces.search(trimmedQuery)
        val local = if (trimmedQuery.isBlank() || looksLikeCoordsOrUrl) emptyList()
            else (findSavedPlaces(trimmedQuery) + directory + matchingRecent(trimmedQuery))
                .distinctBy { it.latitude to it.longitude }.take(8)
        searchResults = local
        if ((trimmedQuery.length < 2 && !looksLikeCoordsOrUrl) ||
            (directory.isNotEmpty() && TownshipPlaces.isTownshipQuery(trimmedQuery))) {
            isSearching = false
            return
        }

        isSearching = true
        searchJob = viewModelScope.launch {
            try {
                if (!looksLikeCoordsOrUrl && !submit) {
                    delay(250L)
                }

                val biasLoc = getBiasLocation()
                val biasLat = biasLoc?.latitude
                val biasLon = biasLoc?.longitude

                if (looksLikeCoordsOrUrl) {
                    val resolvedPin = withContext(Dispatchers.IO) {
                        val parsedPin = LocationHelper.parseCoordinatesOrMapsLink(trimmedQuery, resolveShortLinks = true)
                        if (parsedPin != null) {
                            val rev = reverseGeocodeNameAndAddress(parsedPin.latitude, parsedPin.longitude)
                            parsedPin.copy(
                                name = if (parsedPin.name.startsWith("Pinned Location") || parsedPin.name.startsWith("Maps Pin")) {
                                    rev?.first ?: parsedPin.name
                                } else {
                                    parsedPin.name
                                },
                                address = rev?.second?.ifEmpty { parsedPin.address } ?: parsedPin.address,
                                distanceMetersFromUser = biasLat?.let { bLat ->
                                    biasLon?.let { bLon ->
                                        LocationHelper.distanceMeters(bLat, bLon, parsedPin.latitude, parsedPin.longitude)
                                    }
                                }
                            )
                        } else null
                    }
                    if (resolvedPin != null && searchQuery.trim() == trimmedQuery) {
                        searchResults = listOf(resolvedPin)
                    }
                    return@launch
                }

                val normalizedQuery = LocationHelper.normalizePlaceSearch(trimmedQuery)
                val tokens = PlaceNames.words(normalizedQuery)
                val matchingSaved = local

                val ranked = withContext(Dispatchers.IO) {
                    val online = searchOnlinePlaces(normalizedQuery, biasLat, biasLon, limit = 6, explicitSearch = submit)
                    val combined = PlaceNames.rank(normalizedQuery, matchingSaved + online)
                    val deduped = mutableListOf<PlaceResult>()
                    for (item in combined) {
                        val duplicate = deduped.any { existing ->
                            !item.isSavedPlace && LocationHelper.distanceMeters(
                                existing.latitude, existing.longitude,
                                item.latitude, item.longitude
                            ) < 40f
                        }
                        if (!duplicate) {
                            val dist = if (biasLat != null && biasLon != null) {
                                LocationHelper.distanceMeters(biasLat, biasLon, item.latitude, item.longitude)
                            } else null
                            val hay = placeSearchText(item)
                            val missingTokens = tokens.isNotEmpty() && tokens.any { !hay.contains(it) }
                            deduped.add(
                                item.copy(
                                    distanceMetersFromUser = dist,
                                    isApproximateArea = item.isApproximateArea ||
                                        (!item.isSavedPlace && item !in directory && missingTokens)
                                )
                            )
                        }
                    }
                    deduped.take(8)
                }

                if (searchQuery.trim() == trimmedQuery) {
                    searchResults = ranked
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("ArriveSafeVM", "Search failed: ${e.message}")
                if (searchQuery.trim() == trimmedQuery) {
                    searchResults = emptyList()
                }
            } finally {
                if (isActive) isSearching = false
            }
        }
    }

    private fun placeSearchText(place: PlaceResult): String =
        LocationHelper.normalizePlaceSearch("${place.name} ${place.address}").lowercase(Locale.US)

    private fun matchingRecent(query: String): List<PlaceResult> {
        return recentPlaces.filter { PlaceNames.matchesName(query, it) }
    }

    private fun exactRecent(query: String): List<PlaceResult> {
        val words = PlaceNames.words(query)
        if (words.isEmpty()) return emptyList()
        val matches = recentPlaces.filter {
            PlaceNames.words(it.name) == words || PlaceNames.words(it.name.substringBefore(',')) == words
        }.take(5)
        return if (matches.size > 1) matches.map { it.copy(isApproximateArea = true) } else matches
    }

    private fun findSavedPlaces(query: String): List<PlaceResult> {
        return savedPlaces.filter { PlaceNames.matchesName(query, it) }
    }

    private suspend fun searchOnlinePlaces(
        query: String,
        biasLat: Double?,
        biasLon: Double?,
        limit: Int,
        explicitSearch: Boolean = true
    ): List<PlaceResult> = kotlinx.coroutines.coroutineScope {
        suspend fun searchProviders(text: String): List<PlaceResult> {
            // Public OpenStreetMap geocoders are used only for submitted searches, never per keystroke.
            val photon = if (explicitSearch) async { OpenMapServices.searchPhoton(text, biasLat, biasLon, limit) } else null
            val android = queryAndroidGeocoder(text, biasLat, biasLon)
            val combined = photon?.await().orEmpty() + android
            val places = if (combined.isEmpty() && explicitSearch) {
                LocationHelper.searchNominatim(text, biasLat, biasLon, limit)
            } else combined
            return places.map { place ->
                place.copy(name = LocationHelper.buildingLabel(place.latitude, place.longitude, place.name, place.address))
            }
        }

        val primary = searchProviders(query)
        if (!query.contains("Kumudam Block", ignoreCase = true) ||
            primary.any { placeSearchText(it).contains("kumudam block") }
        ) return@coroutineScope primary

        val alternate = searchProviders(query.replace("Kumudam Block", "Kumudham Block", ignoreCase = true))
        val combined = alternate + primary
        if (combined.isNotEmpty() || !query.contains("Anupuram", ignoreCase = true)) return@coroutineScope combined
        searchProviders("Anupuram DAE Township").map { it.copy(isApproximateArea = true) }
    }

    private suspend fun queryAndroidGeocoder(query: String, biasLat: Double?, biasLon: Double?): List<PlaceResult> {
        return try {
            kotlinx.coroutines.withTimeoutOrNull(4000L) {
                val results = mutableListOf<Address>()
                if (biasLat != null && biasLon != null) {
                    val deltaLat = 0.5
                    val deltaLon = 0.5 / cos(Math.toRadians(biasLat)).coerceAtLeast(0.2)
                    @Suppress("DEPRECATION")
                    val bounded = geocoder.getFromLocationName(
                        query, 5,
                        (biasLat - deltaLat).coerceAtLeast(-90.0),
                        (biasLon - deltaLon).coerceAtLeast(-180.0),
                        (biasLat + deltaLat).coerceAtMost(90.0),
                        (biasLon + deltaLon).coerceAtMost(180.0)
                    )
                    if (!bounded.isNullOrEmpty()) results.addAll(bounded)
                }
                if (results.isEmpty()) {
                    @Suppress("DEPRECATION")
                    val global = geocoder.getFromLocationName(query, 5)
                    if (!global.isNullOrEmpty()) results.addAll(global)
                }
                results.map { address ->
                    PlaceResult(
                        name = androidPlaceLabel(address),
                        address = address.getAddressLine(0) ?: "",
                        latitude = address.latitude,
                        longitude = address.longitude,
                        isApproximateArea = address.thoroughfare.isNullOrBlank() &&
                            (address.featureName.isNullOrBlank() || address.featureName in listOf(
                                address.locality, address.subLocality, address.adminArea,
                                address.subAdminArea, address.countryName))
                    )
                }
            } ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun applyManualCoordinates(latInput: String, lonInput: String): Boolean {
        val lat = latInput.trim().toDoubleOrNull()
        val lon = lonInput.trim().toDoubleOrNull()
        if (lat == null || lon == null || !LocationHelper.isValidLatLon(lat, lon)) {
            Toast.makeText(context, "Enter valid latitude (-90..90) and longitude (-180..180)", Toast.LENGTH_SHORT).show()
            return false
        }
        staleDestinationNotice = null
        viewModelScope.launch(Dispatchers.IO) {
            val rev = reverseGeocodeNameAndAddress(lat, lon)
            val name = rev?.first
                ?: "Pinned Location (${LocationHelper.formatCoord(lat)}, ${LocationHelper.formatCoord(lon)})"
            val addr = rev?.second ?: "GPS: ${LocationHelper.formatCoord(lat)}, ${LocationHelper.formatCoord(lon)}"
            launch(Dispatchers.Main) {
                destinationAccuracyMeters = null
                onLocationSelected(lat, lon, name, addr)
                Toast.makeText(context, "Exact coordinates applied!", Toast.LENGTH_SHORT).show()
            }
        }
        return true
    }

    fun onPhoneNumberChanged(number: String) {
        if (number != phoneNumber) onContactSelected("", number)
    }

    fun onContactSelected(name: String, number: String) {
        contactName = name
        phoneNumber = number
        prefs.edit().putString("last_contact", name).putString("last_phone", number).apply()
        saveAllPhones()
    }

    fun onSecondaryPhoneChanged(number: String) {
        if (number != secondaryPhone) onSecondaryContactSelected("", number)
    }

    fun onSecondaryContactSelected(name: String, number: String) {
        showSecondaryContact = true
        secondaryContactName = name
        secondaryPhone = number
        prefs.edit()
            .putString("last_contact_2", name)
            .putString("last_phone_2", number)
            .apply()
        saveAllPhones()
    }

    fun removeSecondaryContact() {
        secondaryPhone = ""
        secondaryContactName = ""
        showSecondaryContact = false
        prefs.edit()
            .remove("last_phone_2")
            .remove("last_contact_2")
            .apply()
        saveAllPhones()
    }

    fun getRecipientNumbers(): List<String> {
        return listOf(phoneNumber, secondaryPhone)
            .map { it.replace(Regex("[^0-9+]"), "").trim() }
            .filter { it.isNotEmpty() }
    }

    fun getCombinedPhoneString(): String {
        val numbers = getRecipientNumbers()
        return if (numbers.isNotEmpty()) numbers.joinToString(", ") else phoneNumber
    }

    private fun saveAllPhones() {
        prefs.edit().putString("all_phones", getCombinedPhoneString()).apply()
    }

    fun selectPlace(place: PlaceResult) = onLocationSelected(place.latitude, place.longitude,
        place.name, place.address, place.suggestedRadiusMeters, place.isApproximateArea)

    fun onLocationSelected(
        lat: Double,
        lon: Double,
        placeName: String,
        fullAddr: String = "",
        suggestedRadiusMeters: Int? = null,
        approximate: Boolean = false
    ) {
        pinNameJob?.cancel()
        searchJob?.cancel()
        isSearching = false
        staleDestinationNotice = null
        latitude = LocationHelper.formatCoord(lat)
        longitude = LocationHelper.formatCoord(lon)
        destinationName = placeName
        resolvedAddress = fullAddr
        searchResults = emptyList()
        searchQuery = ""

        val currentRad = radius.toIntOrNull() ?: 350
        if (suggestedRadiusMeters != null && currentRad == 150) {
            staleDestinationNotice =
                "\"$placeName\" is an area pin. Use Map Pin or Current to center the 150 m zone on your exact spot."
        } else if (suggestedRadiusMeters != null && currentRad < suggestedRadiusMeters) {
            val adapted = if (suggestedRadiusMeters >= 850) "1000" else suggestedRadiusMeters.toString()
            updateRadius(adapted)
            staleDestinationNotice =
                "\"$placeName\" is an area pin—radius auto-set to ${adapted}m. For 150m doorstep precision, tap Map Pin or Current at your exact spot."
        }

        message = SmsSender.defaultArrivalMessage(destinationName)
        saveDestination(lat, lon, destinationName, message, fullAddr)
        rememberDestination(approximate, suggestedRadiusMeters)
        if (isGeofenceActive) {
            stopMonitoring()
        }
    }

    fun updateDestinationName(newName: String) {
        message = SmsSender.messageAfterRename(message, destinationName, newName)
        destinationName = newName
        prefs.edit()
            .putString("last_dest_name", newName)
            .putString("last_message", message)
            .apply()
        val old = recentPlaces.firstOrNull { it.latitude == latitude.toDoubleOrNull() && it.longitude == longitude.toDoubleOrNull() }
        rememberDestination(old?.isApproximateArea ?: false, old?.suggestedRadiusMeters)
    }

    fun clearDestination() {
        pinNameJob?.cancel()
        destinationName = ""
        resolvedAddress = ""
        latitude = ""
        longitude = ""
        destinationAccuracyMeters = null
        prefs.edit()
            .remove("last_lat")
            .remove("last_lon")
            .remove("last_dest_name")
            .remove("last_resolved_address")
            .apply()
        if (isGeofenceActive) {
            stopMonitoring()
        }
    }

    private fun saveDestination(lat: Double, lon: Double, name: String, msg: String, fullAddr: String = "") {
        prefs.edit()
            .putString("last_lat", LocationHelper.formatCoord(lat))
            .putString("last_lon", LocationHelper.formatCoord(lon))
            .putString("last_dest_name", name)
            .putString("last_message", msg)
            .putString("last_resolved_address", fullAddr)
            .apply()
    }

    @SuppressLint("MissingPermission")
    fun setCurrentLocation() {
        if (!hasLocationPermission) {
            Toast.makeText(context, "Location permission is required to detect position", Toast.LENGTH_SHORT).show()
            return
        }

        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? android.location.LocationManager
        val isGpsOn = lm?.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER) == true
        val isNetworkOn = lm?.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER) == true
        if (!isGpsOn && !isNetworkOn) {
            Toast.makeText(context, "Device Location/GPS is turned OFF. Please enable it in Settings.", Toast.LENGTH_LONG).show()
            try {
                val intent = Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                context.startActivity(intent)
            } catch (_: Exception) {}
            return
        }

        locateJob?.cancel()
        activeLocationCallback?.let { fusedLocationClient.removeLocationUpdates(it) }
        activeLocationCallback = null
        isLocating = true
        staleDestinationNotice = null

        locateJob = viewModelScope.launch {
            try {
                val maxAccuracy = if (radius == "150") 75f else LocationAccuracyFilter.MAX_QUICK_LOCK_ACCURACY_METERS
                val loc = acquireHighAccuracyLocation(
                    maxWaitMs = 6_500L,
                    targetAccuracyMeters = 20f,
                    maxAcceptableAccuracyMeters = maxAccuracy
                )
                if (loc != null) {
                    destinationAccuracyMeters = if (loc.hasAccuracy()) loc.accuracy else null
                    processResolvedLocation(loc.latitude, loc.longitude)
                } else {
                    isLocating = false
                    Toast.makeText(
                        context,
                        "Couldn't lock GPS within ±${maxAccuracy.toInt()} m. Try open sky or place the pin on the map.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (_: kotlinx.coroutines.CancellationException) {
                isLocating = false
            } catch (_: Exception) {
                isLocating = false
                Toast.makeText(context, "Unable to get accurate GPS fix. Try picking on the Map.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun androidPlaceLabel(address: Address): String {
        val original = getBestNameForAddress(address)
        val feature = address.featureName
        if (feature != null && feature in listOf(address.countryName, address.adminArea, address.locality, address.subLocality)) {
            return PlaceNames.label(feature, if (feature == address.adminArea) null else address.locality,
                address.adminArea, address.countryName)
        }
        val building = if (address.hasLatitude() && address.hasLongitude())
            LocationHelper.buildingLabel(address.latitude, address.longitude, original, address.getAddressLine(0).orEmpty())
        else original
        if (building != original) return building
        val campus = address.getAddressLine(0)?.split(',')?.map { it.trim() }?.firstOrNull {
            Regex("""(?i)\b(university|college|institute|campus)\b""").containsMatchIn(it) && !isPlusCode(it.substringBefore(" "))
        }
        return PlaceNames.label(if (campus != null && !feature.isNullOrBlank() && original.startsWith(feature)) feature else original,
            address.locality, address.adminArea, address.countryName, campus)
    }

    private fun androidLandmarkName(address: Address): String? {
        val streetWithNumber = listOfNotNull(address.subThoroughfare, address.thoroughfare).joinToString(" ")
        val houseNumber = address.subThoroughfare
        val addressParts = listOfNotNull(
            address.thoroughfare, address.subThoroughfare, streetWithNumber, address.locality,
            address.subLocality, address.subAdminArea, address.adminArea, address.countryName
        ).map(PlaceNames::words)
        return listOfNotNull(address.premises, address.featureName).firstOrNull { candidate ->
            candidate.length > 3 && candidate.any(Char::isLetter) && !isPlusCode(candidate) &&
                (houseNumber.isNullOrBlank() || !candidate.startsWith("$houseNumber ")) &&
                !candidate.endsWith(" township", ignoreCase = true) && PlaceNames.words(candidate) !in addressParts
        }
    }

    private suspend fun reverseGeocodeNameAndAddress(lat: Double, lon: Double): Pair<String, String>? {
        TownshipPlaces.nameAtPin(lat, lon)?.let { return it.name to it.address }
        val photon = OpenMapServices.reversePhoton(lat, lon)
        if (photon != null && photon.distanceMeters <= 30f) {
            // When available, use the short name of the same mapped venue, never a nearby feature.
            val detailed = if (photon.kind == PinLabelKind.Landmark && photon.featureId != null &&
                photon.name.substringBefore(',').length > 42
            ) LocationHelper.reverseGeocodeNominatim(lat, lon)?.takeIf { it.featureId == photon.featureId }
            else null
            val result = detailed ?: photon
            return LocationHelper.buildingLabel(lat, lon, result.name, result.address) to result.address
        }
        val androidResult = kotlinx.coroutines.withTimeoutOrNull(2000L) {
            try {
                @Suppress("DEPRECATION")
                val addresses = geocoder.getFromLocation(lat, lon, 5).orEmpty()
                val nearbyAddresses = addresses.mapNotNull { address ->
                    if (!address.hasLatitude() || !address.hasLongitude()) return@mapNotNull null
                    val distance = LocationHelper.distanceMeters(lat, lon, address.latitude, address.longitude)
                    if (distance <= 2_000f) address to distance else null
                }.sortedBy { it.second }
                val block = nearbyAddresses.firstOrNull { (address, distance) ->
                    distance <= 75f && address.featureName?.let(LocationHelper::isNamedBlock) == true
                }?.first
                if (block != null) {
                    return@withTimeoutOrNull PinLabel(
                        androidPlaceLabel(block), block.getAddressLine(0).orEmpty(), PinLabelKind.Landmark
                    )
                }
                val landmark = nearbyAddresses.firstNotNullOfOrNull { (address, distance) ->
                    if (distance > 75f) null else androidLandmarkName(address)?.let { name ->
                        PinLabel(
                            PlaceNames.label(name, address.locality, address.adminArea, address.countryName),
                            address.getAddressLine(0).orEmpty(),
                            PinLabelKind.Landmark
                        )
                    }
                }
                landmark ?: nearbyAddresses.firstOrNull()?.first?.let { address ->
                    val kind = if (address.thoroughfare.isNullOrBlank()) PinLabelKind.Area else PinLabelKind.Address
                    val name = if (kind == PinLabelKind.Address) {
                        PlaceNames.label(address.thoroughfare, address.locality, address.adminArea, address.countryName)
                    } else androidPlaceLabel(address)
                    PinLabel(name, address.getAddressLine(0).orEmpty(), kind)
                }
            } catch (_: Exception) { null }
        }?.takeIf { it.name.isNotBlank() && it.name != "Destination" }
        val osmResult = photon ?: LocationHelper.reverseGeocodeNominatim(lat, lon)
        val result = when {
            osmResult?.kind == PinLabelKind.Landmark && osmResult.distanceMeters <= 30f -> osmResult
            osmResult?.kind == PinLabelKind.Address && osmResult.distanceMeters <= 15f -> osmResult
            androidResult?.kind == PinLabelKind.Landmark -> androidResult
            osmResult?.kind == PinLabelKind.Landmark -> osmResult
            androidResult?.kind == PinLabelKind.Address -> androidResult
            androidResult == null || osmResult?.kind == PinLabelKind.Address -> osmResult
            else -> null
        } ?: return null
        return LocationHelper.buildingLabel(lat, lon, result.name, result.address) to result.address
    }

    fun findSavedPlaceNearPin(lat: Double, lon: Double): PlaceResult? =
        savedPlaces.asReversed()
            .minByOrNull { place -> LocationHelper.distanceMeters(lat, lon, place.latitude, place.longitude) }
            ?.takeIf { place -> LocationHelper.distanceMeters(lat, lon, place.latitude, place.longitude) <= 25f }

    private fun findNearbyBookmark(lat: Double, lon: Double, accuracyMeters: Float?): PlaceResult? =
        if (accuracyMeters != null && accuracyMeters in 0.1f..30f) findSavedPlaceNearPin(lat, lon) else null

    private suspend fun resolveCurrentLocationName(location: Location): Pair<String, String>? {
        val bookmark = findNearbyBookmark(location.latitude, location.longitude, location.takeIf { it.hasAccuracy() }?.accuracy)
        if (bookmark != null) return bookmark.name to bookmark.address
        return withContext(Dispatchers.IO) {
            reverseGeocodeNameAndAddress(location.latitude, location.longitude)
        }
    }

    private fun processResolvedLocation(lat: Double, lon: Double) {
        isLocating = false
        val savedPin = findNearbyBookmark(lat, lon, destinationAccuracyMeters)
        val coordLabel = "Current Location (${LocationHelper.formatCoord(lat)}, ${LocationHelper.formatCoord(lon)})"
        onLocationSelected(lat, lon, savedPin?.name ?: coordLabel, savedPin?.address.orEmpty())
        val accStr = destinationAccuracyMeters?.let { " (±${it.toInt()}m)" } ?: ""
        Toast.makeText(context, "GPS locked$accStr", Toast.LENGTH_SHORT).show()

        if (savedPin != null) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val geocodeResult = reverseGeocodeNameAndAddress(lat, lon)
                val name = geocodeResult?.first?.takeIf { it.isNotEmpty() && it != "Destination" }
                val fullAddr = geocodeResult?.second ?: ""
                if (name != null || fullAddr.isNotEmpty()) {
                    launch(Dispatchers.Main) {
                        updateResolvedDestination(lat, lon, coordLabel, name ?: coordLabel, fullAddr)
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun updateResolvedDestination(
        lat: Double, lon: Double, originalName: String, name: String, address: String,
        allowDuringMonitoring: Boolean = false
    ) {
        if (latitude != LocationHelper.formatCoord(lat) || longitude != LocationHelper.formatCoord(lon) ||
            destinationName != originalName || (isGeofenceActive && !allowDuringMonitoring)
        ) return
        if (address.isNotBlank()) {
            resolvedAddress = address
            prefs.edit().putString("last_resolved_address", address).apply()
        }
        updateDestinationName(name)
    }

    fun startMonitoring() {
        val lat = latitude.toDoubleOrNull()
        val lon = longitude.toDoubleOrNull()
        val rad = radius.toFloatOrNull() ?: 350f
        val targetPhones = getCombinedPhoneString()

        if (targetPhones.isEmpty()) {
            Toast.makeText(context, "Please enter at least one contact phone number first", Toast.LENGTH_SHORT).show()
            return
        }
        if (lat == null || lon == null || !LocationHelper.isValidLatLon(lat, lon)) {
            Toast.makeText(context, "Please set a valid destination first", Toast.LENGTH_SHORT).show()
            return
        }
        if (!hasLocationPermission) {
            Toast.makeText(context, "Location permission required", Toast.LENGTH_SHORT).show()
            return
        }
        if (!hasSmsPermission) {
            Toast.makeText(context, "SMS permission required", Toast.LENGTH_SHORT).show()
            return
        }

        prefs.edit()
            .putBoolean("was_outside", false)
            .putBoolean("trip_sms_sent", false)
            .putBoolean("is_active", true)
            .apply()

        val destLabel = destinationName.ifEmpty { "Destination" }
        geofenceManager.addGeofence(
            requestId = "arrival_geofence",
            latitude = lat,
            longitude = lon,
            radius = rad,
            phoneNumber = targetPhones,
            message = message,
            includeTime = includeTime,
            includeBattery = includeBattery,
            includeMapsLink = includeMapsLink,
            destName = destLabel
        )
        ArrivalService.start(
            context = context,
            destLat = lat,
            destLon = lon,
            radius = rad,
            destName = destLabel,
            phoneNumber = targetPhones,
            message = message,
            includeTime = includeTime,
            includeBattery = includeBattery,
            includeMapsLink = includeMapsLink
        )
        isGeofenceActive = true
        Toast.makeText(context, "Monitoring started for: $destLabel", Toast.LENGTH_SHORT).show()
    }

    fun stopMonitoring() {
        val lat = latitude.toDoubleOrNull() ?: 0.0
        val lon = longitude.toDoubleOrNull() ?: 0.0
        val targetPhones = getCombinedPhoneString()
        ArrivalWatchdogReceiver.cancel(context)
        geofenceManager.removeGeofence(
            phoneNumber = targetPhones,
            message = message,
            includeTime = includeTime,
            includeBattery = includeBattery,
            includeMapsLink = includeMapsLink,
            latitude = lat,
            longitude = lon
        )
        ArrivalService.stop(context)
        TripTrackerState.reset()
        isGeofenceActive = false
        prefs.edit()
            .putBoolean("is_active", false)
            .putBoolean("was_outside", false)
            .apply()
    }

    private fun respondToConversation(reply: ConversationReply, fromVoice: Boolean) {
        val response = when (reply) {
            ConversationReply.SMS_RECEIVED, ConversationReply.YES -> {
                if (reply == ConversationReply.SMS_RECEIVED || awaitingTestSmsReceipt) {
                    awaitingTestSmsReceipt = false
                    "Thanks for confirming your contact received the test SMS."
                } else "Got it. What would you like to do next?"
            }
            ConversationReply.SMS_NOT_RECEIVED, ConversationReply.NO -> {
                if (reply == ConversationReply.SMS_NOT_RECEIVED || awaitingTestSmsReceipt) {
                    "Thanks for checking. Texts can take a moment to arrive. I haven’t resent anything."
                } else "Okay. What would you like to do instead?"
            }
            ConversationReply.SMS_DELIVERY_QUESTION -> if (awaitingTestSmsReceipt) {
                "The phone queued the test SMS, but I can’t verify delivery. Did your contact get it?"
            } else "I can’t verify SMS delivery from here. Your contact can confirm whether it arrived."
            ConversationReply.THANKS -> "You’re welcome."
            ConversationReply.UNHANDLED_QUESTION ->
                "I’m not sure what you’re asking. You can ask me to check GPS, set a destination, or send a test SMS."
        }
        appendAssistantReply(response, fromVoice)
    }

    private fun promptForTestSms(fromVoice: Boolean): String {
        if (getRecipientNumbers().isEmpty()) {
            appendAssistantReply("Add a contact number before sending a test SMS.", fromVoice)
            return "missing_contact"
        }
        if (!hasSmsPermission) {
            appendAssistantReply("Grant SMS permission before sending a test SMS.", fromVoice)
            return "missing_sms_permission"
        }
        appendAssistantReply(
            "Choose a configured contact and confirm to send a test SMS.",
            fromVoice,
            action = AssistantAction("Choose test recipient", "send_test_sms")
        )
        return "confirmation_required"
    }

    fun sendTestSms(recipient: String) {
        if (recipient !in getRecipientNumbers()) {
            appendAssistantReply("That number is no longer configured. Ask to send a test SMS again.", false)
            return
        }
        if (!hasSmsPermission) {
            appendAssistantReply("Grant SMS permission before sending a test SMS.", false)
            return
        }
        val queued = SmsSender.sendSms(context, recipient, "ArriveSafe test SMS. This is not an arrival alert.")
        awaitingTestSmsReceipt = queued
        appendAssistantReply(
            if (queued) "Test SMS queued. Did your contact receive it? You can reply yes, no, or not yet."
            else "Could not queue the test SMS. Check your SIM and cellular service.",
            false
        )
    }
}
