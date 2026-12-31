package com.example.myapplication

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArriveSafeScreen(viewModel: ArriveSafeViewModel = viewModel()) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.updatePermissionStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        viewModel.updatePermissionStatus()
    }

    val recordAudioLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.updatePermissionStatus()
        if (granted) {
            viewModel.startGeminiLive()
        }
    }

    var pickingContactSlot by remember { mutableStateOf(1) }

    val contactPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickContact()
    ) { contactUri: Uri? ->
        contactUri?.let { uri ->
            val cursor = context.contentResolver.query(uri, null, null, null, null)
            cursor?.use {
                if (it.moveToFirst()) {
                    val idIndex = it.getColumnIndex(ContactsContract.Contacts._ID)
                    val nameIndex = it.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME)
                    val contactId = it.getString(idIndex)
                    val name = it.getString(nameIndex) ?: ""

                    val phonesCursor = context.contentResolver.query(
                        ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                        null,
                        ContactsContract.CommonDataKinds.Phone.CONTACT_ID + " = " + contactId,
                        null,
                        null
                    )
                    phonesCursor?.use { pCursor ->
                        if (pCursor.moveToFirst()) {
                            val numberIndex = pCursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                            val number = pCursor.getString(numberIndex)
                            if (pickingContactSlot == 1) {
                                viewModel.onContactSelected(name, number)
                            } else {
                                viewModel.onSecondaryContactSelected(name, number)
                            }
                        }
                    }
                }
            }
        }
    }

    var showManualCoords by remember { mutableStateOf(false) }

    val voiceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val candidates = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            if (!candidates.isNullOrEmpty()) {
                viewModel.sendAssistantVoiceCandidates(candidates)
            }
        }
    }

    fun startVoiceRecognition() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, java.util.Locale.getDefault().toString())
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Say command (e.g. 'Notify Mom when I reach VIT Chennai')")
        }
        try {
            voiceLauncher.launch(intent)
        } catch (_: Exception) {
            Toast.makeText(context, "Voice input unavailable on this device. Use chat instead.", Toast.LENGTH_SHORT).show()
            viewModel.showAssistantSheet = true
        }
    }

    val colors = MaterialTheme.colorScheme
    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = colors.primaryContainer,
                    titleContentColor = colors.onPrimaryContainer
                ),
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("ArriveSafe", fontWeight = FontWeight.Bold)
                        if (viewModel.isGeofenceActive) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                 color = colors.tertiaryContainer
                            ) {
                                Text(
                                    text = "ACTIVE",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                     color = colors.onTertiaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                },
                actions = {
                    if (viewModel.isBatteryOptimized) {
                        IconButton(onClick = { viewModel.requestBatteryOptimizationExemption(context) }) {
                            Icon(
                                Icons.Default.BatteryAlert,
                                contentDescription = "Allow Unrestricted Battery",
                                tint = Color(0xFFE65100)
                            )
                        }
                    }
                    IconButton(onClick = { startVoiceRecognition() }) {
                        Icon(
                            Icons.Default.Mic,
                            contentDescription = "Voice Assistant",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(onClick = { viewModel.showAssistantSheet = true }) {
                        Icon(
                                Icons.Default.AutoAwesome,
                                contentDescription = "Open ArriveSafe Assistant",
                                tint = colors.tertiary
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Compact Permission Banner (only shown if needed)
            val corePermissionsGranted = viewModel.hasLocationPermission && viewModel.hasSmsPermission
            if (!corePermissionsGranted) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (viewModel.hasCoarseOnlyLocationPermission) {
                                "Precise GPS is OFF (Approximate only — location inaccurate)"
                            } else {
                                "Location & SMS permissions needed"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                val permissions = mutableListOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION,
                                    Manifest.permission.SEND_SMS
                                )
                                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                                    permissions.add(Manifest.permission.POST_NOTIFICATIONS)
                                }
                                permissionLauncher.launch(permissions.toTypedArray())
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Text("Grant", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            } else if (!viewModel.hasBackgroundLocationPermission) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Set Location to 'Allow all the time' for locked-screen tracking",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { viewModel.openAppSettings(context) }) {
                            Text("Fix")
                        }
                    }
                }
            }

            // Refresh road distance to the destination pin whenever the pin changes
            LaunchedEffect(viewModel.latitude, viewModel.longitude) {
                viewModel.refreshRoadDistance()
            }

            // Live Trip Card (shown when monitoring is active)
            AnimatedVisibility(
                visible = viewModel.isGeofenceActive,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                val radiusFloat = maxOf(viewModel.radius.toFloatOrNull() ?: 350f, 150f)
                val distMeters = TripTrackerState.liveDistanceMeters
                val speedKmh = TripTrackerState.liveSpeedKmh
                val accuracyMeters = TripTrackerState.liveAccuracyMeters
                val waitingToArm = TripTrackerState.waitingToLeaveZone
                val progressFraction = TripTrackerState.getProgressFraction(radiusFloat)

                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = colors.primaryContainer,
                        contentColor = colors.onPrimaryContainer
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = viewModel.destinationName.ifEmpty { "Destination" },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.fillMaxWidth()
                            )
                            viewModel.roadDistanceMeters?.let { road ->
                                Text(
                                    text = "Distance from current location: ${LocationHelper.formatDistance(road)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.primary
                                )
                            }
                        }

                        LinearProgressIndicator(
                            progress = { progressFraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = colors.primary,
                            trackColor = colors.outlineVariant
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val leftText = buildString {
                                if (distMeters == null) append("Waiting for a fresh GPS fix…")
                                else if (speedKmh != null && speedKmh > 1f) append("${speedKmh.toInt()} km/h")
                                else append("Stationary")
                                if (accuracyMeters != null) append(" • ±${accuracyMeters.toInt()}m")
                            }
                            Text(
                                text = leftText,
                                style = MaterialTheme.typography.labelSmall
                            )
                            if (distMeters != null) {
                                val status = when {
                                    waitingToArm -> "Inside zone · Waiting to leave"
                                    distMeters <= radiusFloat -> "Inside zone"
                                    else -> "Outside zone"
                                }
                                Text(
                                    text = status,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (waitingToArm) colors.tertiary else colors.primary
                                )
                            }
                        }
                        if (waitingToArm) {
                            Text(
                                text = "Turn on “Notify if already inside zone” to send from here.",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        DestinationDirectionsButton(viewModel.isOpeningDirections) { viewModel.openDirections(context) }
                    }
                }
            }

            // Stale destination notice (only if cleared during migration)
            viewModel.staleDestinationNotice?.let { notice ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFFFFF3E0),
                    border = BorderStroke(1.dp, Color(0xFFFFB74D)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = Color(0xFFE65100), modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF5D4037),
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { viewModel.staleDestinationNotice = null }, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            // 1. DESTINATION CARD (Top & Compact)
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = viewModel.searchQuery,
                        onValueChange = { viewModel.searchLocation(it) },
                        label = { Text("Search Destination") },
                        placeholder = { Text("Place, coords, or Maps link") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        trailingIcon = {
                            if (viewModel.isSearching) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            } else if (viewModel.searchQuery.isNotEmpty()) {
                                IconButton(onClick = { viewModel.searchLocation("") }) {
                                    Icon(Icons.Default.Clear, null)
                                }
                            }
                        }
                    )

                    if (viewModel.recentPlaces.isNotEmpty() && viewModel.searchQuery.isBlank()) {
                        var showRecent by remember { mutableStateOf(false) }
                        TextButton(onClick = { showRecent = true }) {
                            Text("Recent places (${viewModel.recentPlaces.size})")
                        }
                        if (showRecent) AlertDialog(
                            onDismissRequest = { showRecent = false },
                            title = { Text("Recent places") },
                            text = {
                                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                                    Text("Last 100 destinations on this phone. Clearing this list keeps your bookmarks and current destination.")
                                    viewModel.recentPlaces.forEach { place ->
                                        ListItem(
                                            headlineContent = { Text(place.name) },
                                            supportingContent = { Text((if (place.isApproximateArea) "Area center · " else "") + place.address) },
                                            modifier = Modifier.clickable {
                                                showRecent = false
                                                viewModel.selectPlace(place)
                                            }
                                        )
                                    }
                                }
                            },
                            confirmButton = { TextButton(onClick = { showRecent = false }) { Text("Close") } },
                            dismissButton = { TextButton(onClick = {
                                showRecent = false
                                viewModel.clearRecentPlaces()
                            }) { Text("Clear recent places") } }
                        )
                    }

                    // Search Dropdown
                    if (viewModel.searchResults.isNotEmpty()) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                        ) {
                            Column {
                                viewModel.searchResults.forEach { place ->
                                    ListItem(
                                        headlineContent = {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(place.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                                if (place.isSavedPlace) {
                                                    Spacer(Modifier.width(6.dp))
                                                    Surface(shape = RoundedCornerShape(4.dp), color = Color(0xFFE8F5E9)) {
                                                        Text("Saved", style = MaterialTheme.typography.labelSmall, color = Color(0xFF2E7D32), modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp))
                                                    }
                                                }
                                            }
                                        },
                                        supportingContent = {
                                            Column {
                                                if (place.address.isNotEmpty()) {
                                                    Text(place.address, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                                }
                                                Text(
                                                    text = "${LocationHelper.formatCoord(place.latitude)}, ${LocationHelper.formatCoord(place.longitude)}" +
                                                        if (place.isApproximateArea) " • Area center" else "",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (place.isApproximateArea) Color(0xFFE65100) else MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        },
                                        leadingContent = {
                                            Icon(
                                                if (place.isSavedPlace) Icons.Default.Bookmark else Icons.Default.Place,
                                                null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        },
                                        modifier = Modifier.clickable {
                                            viewModel.selectPlace(place)
                                        }
                                    )
                                    HorizontalDivider()
                                }
                            }
                        }
                    }

                    // Quick Location Buttons: Current | Pick on Map | Coords
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { viewModel.setCurrentLocation() },
                            modifier = Modifier.weight(1f),
                            enabled = viewModel.hasLocationPermission && !viewModel.isLocating,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                        ) {
                            if (viewModel.isLocating) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(6.dp))
                                Text("Locking", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                            } else {
                                Icon(Icons.Default.MyLocation, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Current", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                        FilledTonalButton(
                            onClick = { viewModel.openMapPicker() },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Default.AddLocationAlt, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Map Pin", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = { showManualCoords = !showManualCoords },
                            modifier = Modifier.weight(0.85f),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Default.PinDrop, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Coords", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    // Expandable Manual Lat/Lon Editor
                    var manualLat by remember(viewModel.latitude) { mutableStateOf(viewModel.latitude) }
                    var manualLon by remember(viewModel.longitude) { mutableStateOf(viewModel.longitude) }
                    AnimatedVisibility(visible = showManualCoords) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = manualLat,
                                onValueChange = { manualLat = it },
                                label = { Text("Lat") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = manualLon,
                                onValueChange = { manualLon = it },
                                label = { Text("Lon") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                onClick = {
                                    viewModel.applyManualCoordinates(manualLat, manualLon, viewModel.destinationName)
                                    showManualCoords = false
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp)
                            ) {
                                Text("Set")
                            }
                        }
                    }

                    if (viewModel.latitude.isNotEmpty() && viewModel.longitude.isNotEmpty() && viewModel.searchResults.isEmpty()) {
                        val focusManager = LocalFocusManager.current
                        val destinationName = viewModel.destinationName
                        var nameField by remember {
                            mutableStateOf(TextFieldValue(destinationName, selection = TextRange(destinationName.length)))
                        }
                        var nameFocused by remember { mutableStateOf(false) }
                        LaunchedEffect(destinationName) {
                            if (nameField.text != destinationName) {
                                nameField = TextFieldValue(destinationName, selection = TextRange(destinationName.length))
                            }
                        }
                        LaunchedEffect(nameFocused) {
                            if (nameFocused) {
                                nameField = nameField.copy(selection = TextRange(nameField.text.length))
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = colors.tertiaryContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedTextField(
                                    value = nameField,
                                    onValueChange = { updated ->
                                        nameField = updated
                                        if (updated.text != viewModel.destinationName) {
                                            viewModel.updateDestinationName(updated.text)
                                        }
                                    },
                                    label = { Text("Destination Name") },
                                    supportingText = {
                                        Text("Arrival SMS: ${SmsSender.arrivalText(destinationName, viewModel.message)}")
                                    },
                                    maxLines = 4,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                                    modifier = Modifier.fillMaxWidth().onFocusChanged { nameFocused = it.isFocused }
                                )
                                if (viewModel.resolvedAddress.isNotEmpty()) {
                                    Text(
                                        text = viewModel.resolvedAddress,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.onTertiaryContainer
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val accLabel = viewModel.destinationAccuracyMeters?.let { " • ±${it.toInt()}m GPS" } ?: ""
                                    Text(
                                        text = "${viewModel.latitude}, ${viewModel.longitude}$accLabel",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.onTertiaryContainer,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(onClick = { viewModel.saveCurrentDestinationBookmark() }) {
                                        Icon(Icons.Default.BookmarkAdd, contentDescription = "Save Place", tint = colors.tertiary)
                                    }
                                    IconButton(onClick = { viewModel.openInMaps(context) }) {
                                        Icon(Icons.Default.Map, contentDescription = "View on Maps", tint = colors.tertiary)
                                    }
                                    IconButton(onClick = { viewModel.clearDestination() }) {
                                        Icon(Icons.Default.Close, contentDescription = "Clear Destination")
                                    }
                                }
                                viewModel.roadDistanceMeters?.let { road ->
                                    Text(
                                        text = "Distance from current location: ${LocationHelper.formatDistance(road)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.onTertiaryContainer
                                    )
                                }
                                DestinationDirectionsButton(viewModel.isOpeningDirections) { viewModel.openDirections(context) }
                            }
                        }
                    }

                    // Compact Trigger Radius Chips + Already-Inside Switch
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val presets = listOf(
                            Triple("150", "Doorstep", "150 m"),
                            Triple("350", "Stop", "350 m"),
                            Triple("1000", "Town", "1 km")
                        )
                        presets.forEach { (presetRad, title, dist) ->
                            val isSelected = viewModel.radius == presetRad
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                border = BorderStroke(1.dp, if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { viewModel.updateRadius(presetRad) }
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    val labelColor = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = labelColor
                                    )
                                    Text(dist, style = MaterialTheme.typography.labelSmall, color = labelColor)
                                }
                            }
                        }
                    }
                    Text(
                        text = "The zone is measured from the destination pin.",
                        style = MaterialTheme.typography.labelSmall
                    )

                    if (viewModel.radius !in listOf("150", "350", "1000")) {
                        Text(
                            text = "Custom radius active: ${viewModel.radius}m",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Notify if already inside zone",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )
                        Switch(
                            checked = viewModel.notifyIfAlreadyThere,
                            onCheckedChange = { viewModel.updateNotifyIfAlreadyThere(it) }
                        )
                    }
                    if (!viewModel.notifyIfAlreadyThere) {
                        Text(
                            text = "Starting inside? SMS waits until you leave and re-enter.",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }

            // 2. COMPACT CONTACT FIELD (Right above Start Monitoring)
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = colors.secondaryContainer,
                    contentColor = colors.onSecondaryContainer
                )
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = viewModel.phoneNumber,
                        onValueChange = { viewModel.onPhoneNumberChanged(it) },
                        label = {
                            Text(
                                if (viewModel.contactName.isNotEmpty()) "Notify: ${viewModel.contactName}"
                                else "Emergency Contact Number"
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        leadingIcon = { Icon(Icons.Default.Person, null) },
                        trailingIcon = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = {
                                        pickingContactSlot = 1
                                        if (!viewModel.hasContactsPermission) {
                                            permissionLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS))
                                        } else {
                                            contactPickerLauncher.launch(null)
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.Contacts, contentDescription = "Pick Contact")
                                }
                                if (!viewModel.showSecondaryContact) {
                                    IconButton(onClick = { viewModel.showSecondaryContact = true }) {
                                        Icon(Icons.Default.PersonAdd, contentDescription = "Add 2nd Contact")
                                    }
                                }
                            }
                        }
                    )

                    if (viewModel.showSecondaryContact) {
                        OutlinedTextField(
                            value = viewModel.secondaryPhone,
                            onValueChange = { viewModel.onSecondaryPhoneChanged(it) },
                            label = {
                                Text(
                                    if (viewModel.secondaryContactName.isNotEmpty()) "2nd: ${viewModel.secondaryContactName}"
                                    else "2nd Contact Number"
                                )
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                            leadingIcon = { Icon(Icons.Default.Person, null) },
                            trailingIcon = {
                                Row {
                                    IconButton(
                                        onClick = {
                                            pickingContactSlot = 2
                                            if (!viewModel.hasContactsPermission) {
                                                permissionLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS))
                                            } else {
                                                contactPickerLauncher.launch(null)
                                            }
                                        }
                                    ) {
                                        Icon(Icons.Default.Contacts, contentDescription = "Pick 2nd Contact")
                                    }
                                    IconButton(onClick = { viewModel.removeSecondaryContact() }) {
                                        Icon(Icons.Default.Close, contentDescription = "Remove 2nd Contact")
                                    }
                                }
                            }
                        )
                    }
                }
            }

            // 3. PRIMARY ACTION RIGHT HERE (Zero scrolling needed!)
            if (!viewModel.isGeofenceActive) {
                Button(
                    onClick = { viewModel.startMonitoring() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                    enabled = viewModel.getRecipientNumbers().isNotEmpty() && viewModel.latitude.trim().isNotEmpty()
                ) {
                    Icon(Icons.Default.Navigation, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Start Monitoring Arrival", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
            } else {
                Button(
                    onClick = { viewModel.stopMonitoring() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Icon(Icons.Default.Stop, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Stop Monitoring", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }

    if (viewModel.showMapPicker) {
        MapPickerDialog(
            initialLat = viewModel.mapInitLat,
            initialLon = viewModel.mapInitLon,
            initialName = viewModel.destinationName,
            initialAddress = viewModel.resolvedAddress,
            userLat = viewModel.userBiasLat,
            userLon = viewModel.userBiasLon,
            userAccuracyMeters = viewModel.userBiasAccuracyMeters,
            radiusMeters = viewModel.radius.toFloatOrNull() ?: 350f,
            findSavedPlaceNearPin = viewModel::findSavedPlaceNearPin,
            onResolveAddress = { lat, lon -> viewModel.lookupPinAddress(lat, lon) },
            onSearchPlaces = { query -> viewModel.searchPlacesForMapPicker(query) },
            onConfirm = viewModel::confirmMapPin,
            onDismiss = { viewModel.showMapPicker = false }
        )
    }

    if (viewModel.showAssistantSheet) {
        AssistantBottomSheet(
            viewModel = viewModel,
            onVoiceClick = { startVoiceRecognition() },
            onStartGeminiLiveClick = {
                if (!viewModel.hasRecordAudioPermission) {
                    recordAudioLauncher.launch(Manifest.permission.RECORD_AUDIO)
                } else {
                    viewModel.startGeminiLive()
                }
            },
            onPickContactClick = {
                pickingContactSlot = 1
                if (!viewModel.hasContactsPermission) {
                    permissionLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS))
                } else {
                    contactPickerLauncher.launch(null)
                }
            },
            onDismiss = { viewModel.showAssistantSheet = false }
        )
    }
}

@Composable
private fun DestinationDirectionsButton(isOpening: Boolean, onClick: () -> Unit) {
    Column {
        FilledTonalButton(onClick = onClick, enabled = !isOpening) {
            Icon(Icons.Default.Directions, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (isOpening) "Finding current location…" else "Directions")
        }
        Text("Open Google Maps for turn-by-turn directions", style = MaterialTheme.typography.labelSmall)
    }
}
