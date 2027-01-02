package com.example.myapplication

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.ActivityNotFoundException
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.speech.RecognizerIntent
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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
import com.example.myapplication.ui.theme.Appearance
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ArriveSafeScreen(
    appearance: Appearance,
    onAppearanceChange: (Appearance) -> Unit,
    viewModel: ArriveSafeViewModel = viewModel()
) {
    val context = LocalContext.current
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

    var pickingContactSlot by rememberSaveable { mutableStateOf(1) }

    val contactPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val selected = try {
            result.data?.data?.let { uri ->
                context.contentResolver.query(
                    uri, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, null
                )?.use { cursor ->
                    if (!cursor.moveToFirst()) return@use null
                    val number = cursor.getString(cursor.getColumnIndexOrThrow(Phone.NUMBER))
                    if (number.isNullOrBlank()) return@use null
                    cursor.getString(cursor.getColumnIndexOrThrow(Phone.DISPLAY_NAME)).orEmpty() to number
                }
            }
        } catch (_: RuntimeException) {
            null
        }
        if (selected == null) {
            Toast.makeText(context, "Couldn't read that number. Enter it manually.", Toast.LENGTH_SHORT).show()
        } else if (pickingContactSlot == 1) {
            viewModel.onContactSelected(selected.first, selected.second)
        } else {
            viewModel.onSecondaryContactSelected(selected.first, selected.second)
        }
    }

    fun openPhonePicker() {
        try {
            contactPickerLauncher.launch(Intent(Intent.ACTION_PICK).setType(Phone.CONTENT_TYPE))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "Contact picker unavailable. Enter the number manually.", Toast.LENGTH_SHORT).show()
        }
    }

    val contactsPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.updatePermissionStatus()
        if (granted) openPhonePicker()
        else Toast.makeText(context, "Contacts access denied. Enter the number manually.", Toast.LENGTH_SHORT).show()
    }

    fun pickContact(slot: Int) {
        pickingContactSlot = slot
        if (viewModel.hasContactsPermission) openPhonePicker()
        else contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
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
    val navigationScope = rememberCoroutineScope()
    val sectionRequesters = remember { DashboardSection.entries.associateWith { BringIntoViewRequester() } }
    val sectionRevealHeight = with(LocalDensity.current) { 144.dp.toPx() }
    var selectedSection by remember { mutableStateOf(DashboardSection.Destination) }
    fun navigateTo(section: DashboardSection) {
        selectedSection = section
        navigationScope.launch {
            sectionRequesters.getValue(section).bringIntoView(Rect(0f, 0f, 1f, sectionRevealHeight))
        }
    }

    AmbientCanvas()
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = colors.background.copy(alpha = 0.48f),
                    titleContentColor = colors.onSurface
                ),
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Place, contentDescription = null, tint = colors.primary)
                        Text(
                            "ArriveSafe",
                            modifier = Modifier.weight(1f, fill = false),
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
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
                    AppearanceMenu(appearance, onAppearanceChange)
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
        DashboardFrame(
            padding = padding,
            selected = selectedSection,
            onSelect = ::navigateTo
        ) { wideLayout ->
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
                val progressFraction = TripTrackerState.getProgressFraction(radiusFloat)

                GlassPanel(Modifier.fillMaxWidth()) {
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
                                val status = if (distMeters <= radiusFloat) "Inside zone" else "Outside zone"
                                Text(
                                    text = status,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.primary
                                )
                            }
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

            val destinationContent: @Composable () -> Unit = {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    GlassHeading("Destination")
                    OutlinedTextField(
                        value = viewModel.searchQuery,
                        onValueChange = { viewModel.searchLocation(it) },
                        label = { Text("Search Destination") },
                        placeholder = { Text("Place, coords, or Maps link") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            viewModel.searchLocation(viewModel.searchQuery, submit = true)
                        }),
                        modifier = Modifier.fillMaxWidth(),
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        trailingIcon = {
                            if (viewModel.isSearching) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            } else if (viewModel.searchQuery.isNotEmpty()) {
                                Row {
                                    IconButton(onClick = { viewModel.searchLocation("") }) {
                                        Icon(Icons.Default.Clear, contentDescription = "Clear destination search")
                                    }
                                    IconButton(onClick = { viewModel.searchLocation(viewModel.searchQuery, submit = true) }) {
                                        Icon(Icons.Default.Search, contentDescription = "Search OpenStreetMap")
                                    }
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
                    } else if (!viewModel.isSearching && viewModel.searchQuery.trim().length >= 2) {
                        PlaceSearchFallback(
                            query = viewModel.searchQuery,
                            onSearchInMaps = { viewModel.searchInGoogleMaps(context, viewModel.searchQuery) }
                        )
                    }

                    // Quick Location Buttons: Current | Pick on Map | Coords
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        GlassButton(
                            onClick = { viewModel.setCurrentLocation() },
                            modifier = Modifier.weight(1f),
                            enabled = viewModel.hasLocationPermission && !viewModel.isLocating,
                            accent = colors.secondary,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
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
                        GlassButton(
                            onClick = { viewModel.openMapPicker() },
                            modifier = Modifier.weight(1f),
                            accent = colors.secondary,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Default.AddLocationAlt, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Map Pin", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                        }
                        GlassButton(
                            onClick = { showManualCoords = !showManualCoords },
                            modifier = Modifier.weight(1f),
                            accent = if (showManualCoords) colors.primary else colors.secondary,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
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
                        CoordinateEditor(
                            latitude = manualLat,
                            longitude = manualLon,
                            onLatitudeChange = { manualLat = it },
                            onLongitudeChange = { manualLon = it },
                            onApply = {
                                viewModel.applyManualCoordinates(manualLat, manualLon).also { applied ->
                                    if (applied) showManualCoords = false
                                }
                            }
                        )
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
                            Column(
                                modifier = Modifier.padding(start = 10.dp, top = 8.dp, end = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                OutlinedTextField(
                                    value = nameField,
                                    onValueChange = { updated ->
                                        nameField = updated
                                        if (updated.text != viewModel.destinationName) {
                                            viewModel.updateDestinationName(updated.text)
                                        }
                                    },
                                    label = { Text("Destination Name") },
                                    textStyle = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                                    modifier = Modifier.fillMaxWidth().onFocusChanged { nameFocused = it.isFocused }
                                )
                                if (viewModel.resolvedAddress.isNotEmpty()) {
                                    Text(
                                        text = viewModel.resolvedAddress,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.onTertiaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(modifier = Modifier.weight(1f)) {
                                        viewModel.roadDistanceMeters?.let { distance ->
                                            Text(
                                                text = "${LocationHelper.formatDistance(distance)} away",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.onTertiaryContainer
                                            )
                                        }
                                    }
                                    IconButton(onClick = { viewModel.saveCurrentDestinationBookmark() }) {
                                        Icon(Icons.Default.BookmarkAdd, contentDescription = "Save Place", tint = colors.tertiary)
                                    }
                                    IconButton(onClick = { viewModel.openInMaps(context) }) {
                                        Icon(Icons.Default.Map, contentDescription = "View on Maps", tint = colors.tertiary)
                                    }
                                    IconButton(
                                        onClick = { viewModel.openDirections(context) },
                                        enabled = !viewModel.isOpeningDirections
                                    ) {
                                        if (viewModel.isOpeningDirections) {
                                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                        } else {
                                            Icon(Icons.Default.Directions, contentDescription = "Directions", tint = colors.tertiary)
                                        }
                                    }
                                    IconButton(onClick = { viewModel.clearDestination() }) {
                                        Icon(Icons.Default.Close, contentDescription = "Clear Destination")
                                    }
                                }
                            }
                        }
                    }

                    // Compact Trigger Radius Chips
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
                }
            }

            val contactsContent: @Composable () -> Unit = {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        GlassHeading("Arrival contacts")
                        Spacer(Modifier.weight(1f))
                        if (!viewModel.showSecondaryContact) {
                            TextButton(
                                onClick = { viewModel.showSecondaryContact = true },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.heightIn(min = 32.dp)
                            ) {
                                Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Add 2nd", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            }
                        }
                    }
                    OutlinedTextField(
                        value = viewModel.phoneNumber,
                        onValueChange = { viewModel.onPhoneNumberChanged(it) },
                        label = {
                            Text(
                                text = if (viewModel.contactName.isNotEmpty()) "Notify: ${viewModel.contactName}"
                                else "Contact number",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        placeholder = { Text("Phone number", maxLines = 1) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next),
                        trailingIcon = {
                            IconButton(
                                onClick = { pickContact(1) },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(Icons.Default.Contacts, contentDescription = "Pick Contact", modifier = Modifier.size(20.dp))
                            }
                        }
                    )

                    if (viewModel.showSecondaryContact) {
                        OutlinedTextField(
                            value = viewModel.secondaryPhone,
                            onValueChange = { viewModel.onSecondaryPhoneChanged(it) },
                            label = {
                                Text(
                                    text = if (viewModel.secondaryContactName.isNotEmpty()) "2nd: ${viewModel.secondaryContactName}"
                                    else "2nd contact number",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            placeholder = { Text("Phone number", maxLines = 1) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done),
                            trailingIcon = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { pickContact(2) },
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Icon(Icons.Default.Contacts, contentDescription = "Pick 2nd Contact", modifier = Modifier.size(20.dp))
                                    }
                                    IconButton(
                                        onClick = { viewModel.removeSecondaryContact() },
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "Remove 2nd Contact", modifier = Modifier.size(20.dp))
                                    }
                                }
                            }
                        )
                    }
                }
            }

            val monitoringContent: @Composable () -> Unit = {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassHeading("Arrival monitoring")
                    Text(
                        if (viewModel.isGeofenceActive) "Watching for your arrival" else "Send an SMS when you reach the destination",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant
                    )
                    ArrivalSmsStatusRow(viewModel.arrivalSmsStatus, viewModel.legacyArrivalSmsTime)
                    if (!viewModel.isGeofenceActive) {
                        GlassButton(
                            onClick = { viewModel.startMonitoring() },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                            enabled = viewModel.getRecipientNumbers().isNotEmpty() && viewModel.latitude.isNotBlank()
                        ) {
                            Icon(Icons.Default.Navigation, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Start Monitoring Arrival", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        GlassButton(
                            onClick = { viewModel.stopMonitoring() },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                            accent = colors.error
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Stop Monitoring", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            val destinationModifier = Modifier.fillMaxWidth()
                .bringIntoViewRequester(sectionRequesters.getValue(DashboardSection.Destination))
            val contactsModifier = Modifier.fillMaxWidth()
                .bringIntoViewRequester(sectionRequesters.getValue(DashboardSection.Contacts))
            val monitoringModifier = Modifier.fillMaxWidth()
                .bringIntoViewRequester(sectionRequesters.getValue(DashboardSection.Monitoring))
            if (wideLayout) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    GlassPanel(Modifier.weight(2f).then(destinationModifier), destinationContent)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        GlassPanel(contactsModifier, contactsContent)
                        GlassPanel(monitoringModifier, monitoringContent)
                    }
                }
            } else {
                GlassPanel(destinationModifier, destinationContent)
                GlassPanel(contactsModifier, contactsContent)
                GlassPanel(monitoringModifier, monitoringContent)
            }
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
            savedPlaces = viewModel.savedPlaces,
            onSavePlace = viewModel::saveMapBookmark,
            onResolveAddress = { lat, lon -> viewModel.lookupPinAddress(lat, lon) },
            onSearchPlaces = viewModel::searchPlacesForMapPicker,
            offlinePlacesInstalled = viewModel.offlinePlacesInstalled,
            importingOfflinePlaces = viewModel.importingOfflinePlaces,
            onImportOfflinePlaces = viewModel::importOfflinePlaces,
            onSearchInMaps = { query -> viewModel.searchInGoogleMaps(context, query) },
            onPinDirections = { lat, lon -> viewModel.openPinDirections(context, lat, lon) },
            onPreviewRoute = viewModel::previewMapRoute,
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
            onPickContactClick = { pickContact(1) },
            onDismiss = { viewModel.showAssistantSheet = false }
        )
    }
}

@Composable
private fun AppearanceMenu(appearance: Appearance, onAppearanceChange: (Appearance) -> Unit) {
    var showChoices by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { showChoices = true }) {
            val icon = when (appearance) {
                Appearance.Light -> Icons.Default.LightMode
                Appearance.Dark -> Icons.Default.DarkMode
                Appearance.System -> Icons.Default.BrightnessAuto
            }
            Icon(icon, contentDescription = "Appearance: ${appearance.label}")
        }
        DropdownMenu(expanded = showChoices, onDismissRequest = { showChoices = false }) {
            Appearance.entries.forEach { choice ->
                DropdownMenuItem(
                    text = { Text(choice.label) },
                    trailingIcon = {
                        if (choice == appearance) Icon(Icons.Default.Check, contentDescription = "Selected")
                    },
                    onClick = {
                        showChoices = false
                        onAppearanceChange(choice)
                    }
                )
            }
        }
    }
}

@Composable
private fun ArrivalSmsStatusRow(status: ArrivalSmsStatus?, legacyTime: Long) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val timedOut by produceState(false, status) {
        value = false
        if (status != null && status.pendingCount > 0) {
            val remaining = 120_000L - (System.currentTimeMillis() - status.updatedAt)
            if (remaining > 0) delay(remaining)
            value = true
        }
    }
    val title = when {
        status == null -> if (legacyTime > 0) "Send unconfirmed" else "No SMS sent yet"
        status.failedCount == status.recipients.size -> "Failed"
        status.failedCount > 0 -> "Partially failed"
        status.pendingCount == 0 -> "Sent"
        timedOut -> "Send unconfirmed"
        else -> "Queued"
    }
    val timestamp = status?.updatedAt ?: legacyTime
    val caption = when {
        status?.failedCount == 1 && status.recipients.size == 1 -> status.failureReason
        status != null && status.recipients.size > 1 ->
            "${status.sentCount} sent · ${status.failedCount} failed · ${status.pendingCount} unconfirmed"
        status?.sentCount == 1 -> "Recipient delivery not confirmed."
        status?.pendingCount == 1 -> if (timedOut) "No send confirmation from Android." else "Waiting for Android to confirm the send."
        legacyTime > 0 -> "The earlier version recorded only when the SMS was queued."
        else -> null
    }
    Column(
        Modifier.fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
            .clip(RoundedCornerShape(12.dp))
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            "Latest arrival SMS: $title",
            color = if ((status?.failedCount ?: 0) > 0) colors.error else colors.primary,
            style = MaterialTheme.typography.labelLarge
        )
        if (caption != null) {
            Text(caption, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        if (status != null && status.recipients.size > 1 && status.failureReason != null) {
            Text(status.failureReason, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        if (timestamp > 0) {
            val time = DateUtils.formatDateTime(context, timestamp, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)
            Text(time, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun CoordinateEditor(
    latitude: String,
    longitude: String,
    onLatitudeChange: (String) -> Unit,
    onLongitudeChange: (String) -> Unit,
    onApply: () -> Boolean
) {
    val colors = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    val shape = RoundedCornerShape(14.dp)
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = colors.surface.copy(alpha = 0.72f),
        unfocusedContainerColor = colors.surface.copy(alpha = 0.48f),
        unfocusedBorderColor = colors.outline.copy(alpha = 0.6f)
    )
    val apply = { if (onApply()) focusManager.clearFocus() }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = colors.surfaceContainerHigh.copy(alpha = 0.52f),
        border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.2f))
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Manual coordinates", style = MaterialTheme.typography.labelLarge, color = colors.primary)
            Text("Enter latitude and longitude in decimal degrees.", style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = latitude,
                    onValueChange = onLatitudeChange,
                    label = { Text("Latitude") },
                    placeholder = { Text("12.42690") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                    singleLine = true,
                    shape = shape,
                    colors = fieldColors,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = longitude,
                    onValueChange = onLongitudeChange,
                    label = { Text("Longitude") },
                    placeholder = { Text("75.73990") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { apply() }),
                    singleLine = true,
                    shape = shape,
                    colors = fieldColors,
                    modifier = Modifier.weight(1f)
                )
            }
            GlassButton(onClick = apply, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.PinDrop, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Apply coordinates")
            }
        }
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
