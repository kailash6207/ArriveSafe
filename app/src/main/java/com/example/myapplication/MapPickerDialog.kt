package com.example.myapplication

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private enum class MapLayerStyle(val id: String, val label: String) {
    STREET("street", "Map"),
    HYBRID("hybrid", "Hybrid"),
    SATELLITE("sat", "Satellite")
}

// Crisp high-contrast palette so overlays stay 100% readable over both light streets and dark satellite imagery.
private val OverlayCardBg = Color(0xFFFDFEFE)
private val OverlayCardBorder = Color(0xFFE2E8F0)
private val PrimaryInk = Color(0xFF0F172A)
private val SecondaryInk = Color(0xFF475569)
private val AccentBlue = Color(0xFF1D4ED8)
private val AccentGreen = Color(0xFF047857)
private val ConfirmGreen = Color(0xFF16A34A)

/**
 * Full-screen map pin picker (OpenStreetMap streets and Esri imagery).
 * Features a fixed centered crosshair pin (pan-to-place + tap-to-jump), built-in search bar,
 * high-contrast floating controls, and live reverse-geocoded address preview.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MapPickerDialog(
    initialLat: Double,
    initialLon: Double,
    initialName: String,
    initialAddress: String,
    userLat: Double?,
    userLon: Double?,
    userAccuracyMeters: Float? = null,
    radiusMeters: Float,
    findSavedPlaceNearPin: (lat: Double, lon: Double) -> PlaceResult?,
    onResolveAddress: suspend (lat: Double, lon: Double) -> Pair<String, String>? = { _, _ -> null },
    onSearchPlaces: suspend (query: String) -> List<PlaceResult> = { emptyList() },
    onConfirm: (lat: Double, lon: Double, name: String, address: String) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    var selectedLat by remember { mutableDoubleStateOf(initialLat) }
    var selectedLon by remember { mutableDoubleStateOf(initialLon) }
    var isPanning by remember { mutableStateOf(false) }
    var layerStyle by remember { mutableStateOf(MapLayerStyle.STREET) }
    var isMapLoading by remember { mutableStateOf(true) }
    var mapLoadTimedOut by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    var searchPin by remember { mutableStateOf<PlaceResult?>(null) }
    var nearbyPin by remember { mutableStateOf<PlaceResult?>(null) }
    var enteredName by remember { mutableStateOf<String?>(null) }
    val atInitialPin = LocationHelper.distanceMeters(selectedLat, selectedLon, initialLat, initialLon) <= 1f
    val selectedPlace = searchPin?.takeIf {
        !it.isApproximateArea && LocationHelper.distanceMeters(selectedLat, selectedLon, it.latitude, it.longitude) <= 1f
    }
    val preferredPlace = selectedPlace ?: findSavedPlaceNearPin(selectedLat, selectedLon)
    val nearbyPlace = nearbyPin?.takeIf { it.latitude == selectedLat && it.longitude == selectedLon }
    val pinName = enteredName ?: when {
        preferredPlace != null -> preferredPlace.name
        atInitialPin && !LocationHelper.needsPinName(initialName) -> initialName
        else -> nearbyPlace?.name?.takeUnless(LocationHelper::needsPinName).orEmpty()
    }
    val pinAddress = when {
        preferredPlace != null && preferredPlace.address.isNotBlank() -> preferredPlace.address
        atInitialPin && initialAddress.isNotBlank() -> initialAddress
        else -> nearbyPlace?.address.orEmpty()
    }

    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<PlaceResult>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }
    var showNoResults by remember { mutableStateOf(false) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    fun search() {
        val query = searchQuery.trim()
        if (query.isEmpty() || isSearching) return
        focusManager.clearFocus()
        searchJob?.cancel()
        searchResults = emptyList()
        showNoResults = false
        isSearching = true
        searchJob = scope.launch {
            try {
                searchResults = onSearchPlaces(query)
                showNoResults = searchResults.isEmpty()
            } finally {
                if (currentCoroutineContext().isActive) isSearching = false
            }
        }
    }

    LaunchedEffect(userLat, userLon, userAccuracyMeters, isMapLoading) {
        if (!isMapLoading && userLat != null && userLon != null) {
            val accVal = userAccuracyMeters ?: 0f
            webViewRef?.evaluateJavascript("updateUserLocation($userLat, $userLon, $accVal);", null)
        }
    }

    LaunchedEffect(isMapLoading) {
        if (isMapLoading) {
            delay(8_000L)
            mapLoadTimedOut = true
        }
    }

    // Debounced live address lookup when pin settles
    LaunchedEffect(selectedLat, selectedLon, isPanning, preferredPlace) {
        val lat = selectedLat
        val lon = selectedLon
        if (isPanning || preferredPlace?.address?.isNotBlank() == true || !LocationHelper.isValidLatLon(lat, lon)) {
            return@LaunchedEffect
        }
        delay(600L)
        val (name, address) = onResolveAddress(lat, lon) ?: return@LaunchedEffect
        nearbyPin = PlaceResult(name, address, lat, lon)
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.stopLoading()
            webViewRef?.destroy()
            webViewRef = null
        }
    }

    BackHandler(onBack = {
        if (searchResults.isNotEmpty() || showNoResults) {
            searchResults = emptyList()
            showNoResults = false
        } else {
            onDismiss()
        }
    })

    val mapViewport: @Composable (Modifier, @Composable () -> Unit) -> Unit = { modifier, controls ->
        Box(modifier) {
            val htmlContent = remember(initialLat, initialLon, radiusMeters) {
                buildLeafletHtml(
                    initLat = initialLat,
                    initLon = initialLon,
                    userLat = userLat,
                    userLon = userLon,
                    userAccuracyMeters = userAccuracyMeters,
                    radiusMeters = radiusMeters
                )
            }

        // Full-bleed Leaflet WebView map
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    setLayerType(View.LAYER_TYPE_HARDWARE, null)
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    settings.cacheMode = WebSettings.LOAD_DEFAULT
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = false
                    settings.setSupportZoom(true)
                    settings.userAgentString += " ArriveSafe-Android/1.0"
                    webChromeClient = WebChromeClient()
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val target = request.url
                            if (request.isForMainFrame && request.hasGesture() && target.scheme == "https" &&
                                target.host in setOf("leafletjs.com", "www.openstreetmap.org")
                            ) {
                                try {
                                    ctx.startActivity(Intent(Intent.ACTION_VIEW, target))
                                } catch (_: ActivityNotFoundException) {
                                    // There is no browser to open the attribution link.
                                }
                            }
                            return true
                        }
                    }
                    addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun onMapReady() {
                                post { isMapLoading = false }
                            }

                            @JavascriptInterface
                            fun onMapMoveStart() {
                                post { isPanning = true }
                            }

                            @JavascriptInterface
                            fun onPinMoved(lat: Double, lon: Double, panning: Boolean) {
                                post {
                                    selectedLat = lat
                                    selectedLon = lon
                                    isPanning = panning
                                }
                            }
                        },
                        "AndroidBridge"
                    )
                    loadDataWithBaseURL("https://appassets.androidplatform.net/", htmlContent, "text/html", "UTF-8", null)
                    post { webViewRef = this }
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        // Centered sharp target crosshair + teardrop pin (pan-to-place UX: finger never obscures target!)
        if (!isMapLoading) Box(
            modifier = Modifier.align(Alignment.Center),
            contentAlignment = Alignment.Center
        ) {
            // Precision dot + ground shadow ring right at the exact lat/lon coordinate
            Canvas(modifier = Modifier.size(28.dp)) {
                drawCircle(
                    color = AccentGreen.copy(alpha = 0.28f),
                    radius = size.minDimension / 2f
                )
                drawCircle(
                    color = Color.White,
                    radius = size.minDimension / 2f,
                    style = Stroke(width = 2.dp.toPx())
                )
                drawCircle(
                    color = ConfirmGreen,
                    radius = 4.5.dp.toPx()
                )
            }
            // Vector pin floating cleanly above exact center point
            Icon(
                imageVector = Icons.Default.LocationOn,
                contentDescription = "Target Pin",
                tint = Color(0xFFDC2626),
                modifier = Modifier
                    .offset(y = (-17).dp)
                    .size(34.dp)
            )
        }

        if (isMapLoading) {
            Surface(
                modifier = Modifier.align(Alignment.Center),
                shape = RoundedCornerShape(14.dp),
                color = OverlayCardBg,
                shadowElevation = 6.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (!mapLoadTimedOut) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.5.dp, color = AccentBlue)
                    }
                    Text(
                        if (mapLoadTimedOut) "Map unavailable. Check your connection or use Current." else "Loading map…",
                        color = PrimaryInk,
                        fontSize = 14.sp
                    )
                }
            }
        }
        if (!isMapLoading) Column(
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            controls()
        }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().background(OverlayCardBg).statusBarsPadding().navigationBarsPadding().imePadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = OverlayCardBg,
                border = BorderStroke(1.dp, OverlayCardBorder),
                shadowElevation = 8.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = PrimaryInk
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = "Search places or addresses",
                                color = SecondaryInk,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = {
                                searchJob?.cancel()
                                searchQuery = it
                                isSearching = false
                                searchResults = emptyList()
                                showNoResults = false
                            },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = PrimaryInk,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            cursorBrush = SolidColor(AccentBlue),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { search() }),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    if (isSearching) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(horizontal = 8.dp)
                                .size(18.dp),
                            strokeWidth = 2.dp,
                            color = AccentBlue
                        )
                    } else if (searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                searchQuery = ""
                                searchResults = emptyList()
                                showNoResults = false
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Clear", tint = SecondaryInk, modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = { search() },
                            modifier = Modifier.size(38.dp)
                        ) {
                            Icon(Icons.Default.Search, contentDescription = "Search", tint = AccentBlue)
                        }
                    } else {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = null,
                            tint = SecondaryInk,
                            modifier = Modifier.padding(end = 10.dp)
                        )
                    }
                }
            }

            // Dropdown search results
            AnimatedVisibility(visible = searchResults.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = OverlayCardBg,
                    border = BorderStroke(1.dp, OverlayCardBorder),
                    shadowElevation = 8.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 132.dp)
                ) {
                    LazyColumn(modifier = Modifier.padding(vertical = 4.dp)) {
                        items(searchResults) { place ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val map = webViewRef ?: return@clickable
                                        if (isMapLoading) return@clickable
                                        focusManager.clearFocus()
                                        searchResults = emptyList()
                                        searchPin = place
                                        enteredName = null
                                        selectedLat = place.latitude
                                        selectedLon = place.longitude
                                        isPanning = false
                                        map.evaluateJavascript("flyPinTo(${place.latitude}, ${place.longitude}, 17);", null)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Default.Place, contentDescription = null, tint = AccentBlue, modifier = Modifier.size(20.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    val title = if (place.isApproximateArea) "${place.name} (area match)" else place.name
                                    Text(title, color = PrimaryInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (place.address.isNotBlank()) {
                                        Text(place.address, color = SecondaryInk, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                            HorizontalDivider(color = OverlayCardBorder.copy(alpha = 0.7f))
                        }
                    }
                }
            }

            if (showNoResults) {
                Text("No places found. Try a nearby landmark or move the pin.", color = SecondaryInk, fontSize = 12.sp)
            }

            // High-Contrast Segmented Map Layer Switcher Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = OverlayCardBg,
                    border = BorderStroke(1.dp, OverlayCardBorder),
                    shadowElevation = 6.dp
                ) {
                    Row(
                        modifier = Modifier.padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        MapLayerStyle.entries.forEach { style ->
                            val selected = layerStyle == style
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) AccentBlue else Color.Transparent)
                                    .clickable {
                                        layerStyle = style
                                        webViewRef?.evaluateJavascript("setLayer('${style.id}');", null)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = style.label,
                                    color = if (selected) Color.White else PrimaryInk,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }
        }

        mapViewport(Modifier.fillMaxWidth().weight(1f)) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = OverlayCardBg,
                border = BorderStroke(1.dp, OverlayCardBorder),
                shadowElevation = 6.dp
            ) {
                Column {
                    IconButton(
                        onClick = { webViewRef?.evaluateJavascript("map.zoomIn();", null) },
                        modifier = Modifier.size(44.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Zoom In", tint = PrimaryInk)
                    }
                    HorizontalDivider(modifier = Modifier.width(36.dp), color = OverlayCardBorder)
                    IconButton(
                        onClick = { webViewRef?.evaluateJavascript("map.zoomOut();", null) },
                        modifier = Modifier.size(44.dp)
                    ) {
                        Icon(Icons.Default.Remove, contentDescription = "Zoom Out", tint = PrimaryInk)
                    }
                }
            }

            if (userLat != null && userLon != null) {
                Surface(
                    shape = CircleShape,
                    color = OverlayCardBg,
                    border = BorderStroke(1.dp, OverlayCardBorder),
                    shadowElevation = 6.dp
                ) {
                    IconButton(
                        onClick = {
                            webViewRef?.let { map ->
                                isPanning = true
                                map.evaluateJavascript("flyPinTo($userLat, $userLon, 18);", null)
                            }
                        },
                        modifier = Modifier.size(46.dp)
                    ) {
                        Icon(Icons.Default.MyLocation, contentDescription = "Center on My Location", tint = AccentBlue)
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
            color = OverlayCardBg,
            border = BorderStroke(1.dp, OverlayCardBorder),
            shadowElevation = 14.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                OutlinedTextField(
                    value = pinName,
                    onValueChange = { enteredName = it },
                    label = { Text("Destination name for SMS") },
                    placeholder = { Text("Building or place name") },
                    maxLines = 2,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = PrimaryInk,
                        unfocusedTextColor = PrimaryInk,
                        focusedLabelColor = AccentBlue,
                        unfocusedLabelColor = SecondaryInk,
                        focusedPlaceholderColor = SecondaryInk,
                        unfocusedPlaceholderColor = SecondaryInk,
                        focusedBorderColor = AccentBlue,
                        unfocusedBorderColor = OverlayCardBorder,
                        cursorColor = AccentBlue
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = when {
                        !isPanning && enteredName == null && preferredPlace?.isSavedPlace == true -> "Saved place"
                        !isPanning && pinAddress.isNotBlank() -> "Nearby address: $pinAddress"
                        else -> "Drag the map or tap to move the pin"
                    },
                    color = SecondaryInk,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    "${LocationHelper.formatCoord(selectedLat)}, ${LocationHelper.formatCoord(selectedLon)}  •  ${radiusMeters.toInt()} m zone",
                    color = SecondaryInk,
                    fontSize = 12.sp
                )

                Button(
                    onClick = { onConfirm(selectedLat, selectedLon, pinName.trim(), pinAddress) },
                    enabled = !isPanning && !isMapLoading && LocationHelper.isValidLatLon(selectedLat, selectedLon),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ConfirmGreen,
                        contentColor = Color.White
                    )
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Use this pin",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

private fun buildLeafletHtml(
    initLat: Double,
    initLon: Double,
    userLat: Double?,
    userLon: Double?,
    userAccuracyMeters: Float?,
    radiusMeters: Float
): String {
    val initialZoom = when {
        initLat == 0.0 && initLon == 0.0 -> 2
        radiusMeters <= 200f -> 18
        radiusMeters <= 500f -> 16
        radiusMeters <= 1200f -> 15
        else -> 13
    }

    val initUserCall = if (userLat != null && userLon != null) {
        "updateUserLocation($userLat, $userLon, ${userAccuracyMeters ?: 0f});"
    } else ""

    return """
<!DOCTYPE html>
<html>
<head>
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline' https://cdn.jsdelivr.net; style-src 'unsafe-inline' https://cdn.jsdelivr.net; img-src data: https://tile.openstreetmap.org https://server.arcgisonline.com https://cdn.jsdelivr.net; base-uri 'none'; form-action 'none'" />
<link rel="stylesheet" href="https://cdn.jsdelivr.net/npm/leaflet@1.9.4/dist/leaflet.css" integrity="sha256-p4NxAoJBhIIN+hmNHrzRCf9tD/miZyoHS5obTRR9BMY=" crossorigin="anonymous" />
<script src="https://cdn.jsdelivr.net/npm/leaflet@1.9.4/dist/leaflet.js" integrity="sha256-20nQCchB9co0qIjJZRGuk2/Z9VM+kNiyxNV1lvTlZBo=" crossorigin="anonymous"></script>
<style>
  html, body {
    margin: 0;
    overflow: hidden;
    background: #e5e9f0;
  }
  #map { position: fixed; inset: 0; }
  .leaflet-control-attribution {
    background: rgba(255,255,255,0.85) !important;
    color: #334155 !important;
    font-size: 9px !important;
    border-radius: 6px 0 0 0;
  }
  #offline-banner {
    display: none;
    position: fixed;
    top: 12px;
    left: 16px;
    right: 16px;
    z-index: 9999;
    background: #fef2f2;
    color: #991b1b;
    border: 1px solid #fecaca;
    border-radius: 10px;
    padding: 10px 12px;
    font-family: sans-serif;
    font-size: 13px;
    font-weight: 600;
    text-align: center;
    box-shadow: 0 4px 12px rgba(0,0,0,0.12);
  }
</style>
</head>
<body>
<div id="offline-banner">Map tiles are loading slowly or offline. Check internet connection or switch to Street/Hybrid.</div>
<div id="map"></div>
<script>
  var map = L.map('map', {
    zoomControl: false,
    attributionControl: true
  }).setView([$initLat, $initLon], $initialZoom);
  new ResizeObserver(function() {
    map.invalidateSize();
  }).observe(document.getElementById('map'));

  var streetLayer = L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
    maxZoom: 20,
    maxNativeZoom: 19,
    attribution: '© <a href="https://www.openstreetmap.org/copyright">OpenStreetMap contributors</a>'
  });

  // Fall back to Esri street tiles if OpenStreetMap is unavailable.
  var esriStreetFallback = L.tileLayer('https://server.arcgisonline.com/ArcGIS/rest/services/World_Street_Map/MapServer/tile/{z}/{y}/{x}', {
    maxZoom: 19,
    attribution: '© Esri'
  });

  var satLayer = L.tileLayer('https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}', {
    maxZoom: 19,
    attribution: '© Esri Imagery'
  });

  var labelOverlay = L.tileLayer('https://server.arcgisonline.com/ArcGIS/rest/services/Reference/World_Boundaries_and_Places/MapServer/tile/{z}/{y}/{x}', {
    maxZoom: 19,
    opacity: 0.92
  });

  var roadOverlay = L.tileLayer('https://server.arcgisonline.com/ArcGIS/rest/services/Reference/World_Transportation/MapServer/tile/{z}/{y}/{x}', {
    maxZoom: 19,
    opacity: 0.85
  });

  var activeStyle = 'street';
  var tileErrors = 0;
  var tileLoaded = false;

  streetLayer.on('tileload', function() {
    tileLoaded = true;
    document.getElementById('offline-banner').style.display = 'none';
  });
  streetLayer.on('tileerror', function() {
    tileErrors++;
    if (tileErrors >= 6 && activeStyle === 'street' && !tileLoaded) {
      if (map.hasLayer(streetLayer)) map.removeLayer(streetLayer);
      if (!map.hasLayer(esriStreetFallback)) esriStreetFallback.addTo(map);
    }
  });
  esriStreetFallback.on('tileerror', function() {
    document.getElementById('offline-banner').style.display = 'block';
  });

  streetLayer.addTo(map);

  function clearLayers() {
    [streetLayer, esriStreetFallback, satLayer, roadOverlay, labelOverlay].forEach(function(l) {
      if (map.hasLayer(l)) map.removeLayer(l);
    });
  }

  function setLayer(mode) {
    activeStyle = mode;
    document.getElementById('offline-banner').style.display = 'none';
    clearLayers();
    if (mode === 'sat') {
      satLayer.addTo(map);
    } else if (mode === 'hybrid') {
      satLayer.addTo(map);
      roadOverlay.addTo(map);
      labelOverlay.addTo(map);
    } else {
      streetLayer.addTo(map);
    }
  }

  // Trigger zone circle always tracks screen center cleanly
  var radiusCircle = L.circle([$initLat, $initLon], {
    radius: $radiusMeters,
    color: '#047857',
    fillColor: '#10b981',
    fillOpacity: 0.05,
    weight: 2.5,
    dashArray: '6, 4'
  }).addTo(map);

  var userMarker = null;
  var userAccCircle = null;

  function updateUserLocation(lat, lon, accMeters) {
    if (!userMarker) {
      userMarker = L.circleMarker([lat, lon], {
        radius: 8,
        color: '#ffffff',
        weight: 3,
        fillColor: '#1d4ed8',
        fillOpacity: 1
      }).addTo(map);
    } else {
      userMarker.setLatLng([lat, lon]);
    }
    if (accMeters && accMeters > 0) {
      if (!userAccCircle) {
        userAccCircle = L.circle([lat, lon], {
          radius: accMeters,
          color: '#1d4ed8',
          fillColor: '#1d4ed8',
          fillOpacity: 0.12,
          weight: 1.5
        }).addTo(map);
      } else {
        userAccCircle.setLatLng([lat, lon]);
        userAccCircle.setRadius(accMeters);
      }
    }
  }

  $initUserCall

  function flyPinTo(lat, lon, targetZoom) {
    var z = targetZoom ? Math.max(map.getZoom(), targetZoom) : map.getZoom();
    map.setView([lat, lon], z, { animate: false });
  }

  map.on('movestart', function() {
    if (window.AndroidBridge) {
      window.AndroidBridge.onMapMoveStart();
    }
  });

  map.on('move', function() {
    var c = map.getCenter();
    radiusCircle.setLatLng(c);
    if (window.AndroidBridge) {
      window.AndroidBridge.onPinMoved(c.lat, c.lng, true);
    }
  });

  map.on('moveend', function() {
    var c = map.getCenter();
    radiusCircle.setLatLng(c);
    if (window.AndroidBridge) {
      window.AndroidBridge.onPinMoved(c.lat, c.lng, false);
    }
  });

  map.on('click', function(e) {
    flyPinTo(e.latlng.lat, e.latlng.lng, null);
  });
  if (window.AndroidBridge) window.AndroidBridge.onMapReady();
</script>
</body>
</html>
""".trimIndent()
}
