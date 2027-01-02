package com.example.myapplication

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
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
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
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
import org.json.JSONArray

private enum class MapLayerStyle(val id: String, val label: String) {
    STREET("street", "Map"),
    HYBRID("hybrid", "Hybrid"),
    SATELLITE("sat", "Satellite")
}

private val AccentGreen = Color(0xFF047857)
private val ConfirmGreen = Color(0xFF16A34A)

/**
 * Full-screen map pin picker (Leaflet with OpenStreetMap and Esri).
 * Features a fixed centered crosshair pin (pan-to-place + tap-to-jump), built-in search bar,
 * high-contrast floating controls, and live reverse-geocoded address preview.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun MapPickerDialog(
    initialLat: Double,
    initialLon: Double,
    initialName: String,
    initialAddress: String,
    userLat: Double?,
    userLon: Double?,
    userAccuracyMeters: Float? = null,
    radiusMeters: Float,
    findSavedPlaceNearPin: (lat: Double, lon: Double) -> PlaceResult?,
    savedPlaces: List<PlaceResult>,
    onSavePlace: (Double, Double, String, String) -> Unit,
    onResolveAddress: suspend (lat: Double, lon: Double) -> Pair<String, String>? = { _, _ -> null },
    onSearchPlaces: suspend (String, Boolean, MapPoint, Boolean) -> List<PlaceResult>,
    offlinePlacesInstalled: Boolean,
    importingOfflinePlaces: Boolean,
    onImportOfflinePlaces: (Uri) -> Unit,
    onSearchInMaps: (String) -> Unit,
    onPinDirections: (Double, Double) -> Unit,
    onPreviewRoute: suspend (Double, Double, RouteMode) -> RoutePreview,
    onConfirm: (lat: Double, lon: Double, name: String, address: String) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme

    var selectedLat by remember { mutableDoubleStateOf(initialLat) }
    var selectedLon by remember { mutableDoubleStateOf(initialLon) }
    var isPanning by remember { mutableStateOf(false) }
    var layerStyle by remember { mutableStateOf(MapLayerStyle.STREET) }
    var isMapLoading by remember { mutableStateOf(true) }
    var mapLoadTimedOut by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var routeMode by remember { mutableStateOf<RouteMode?>(null) }
    var routePreview by remember { mutableStateOf<RoutePreview?>(null) }
    var routeRetry by remember { mutableIntStateOf(0) }

    var searchPin by remember { mutableStateOf<PlaceResult?>(null) }
    var offlineOnly by remember { mutableStateOf(false) }
    var offlineSearchPin by remember { mutableStateOf(false) }
    val offlineFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportOfflinePlaces(uri)
    }
    var nearbyPin by remember { mutableStateOf<PlaceResult?>(null) }
    var enteredName by remember { mutableStateOf<String?>(null) }
    var replacement by remember { mutableStateOf<PlaceResult?>(null) }
    replacement?.let { place ->
        AlertDialog(
            onDismissRequest = { replacement = null },
            title = { Text("Move saved place?") },
            text = { Text("“${place.name}” is already saved. Replace its location with this pin?") },
            confirmButton = {
                TextButton(onClick = {
                    onSavePlace(place.latitude, place.longitude, place.name, place.address)
                    replacement = null
                }) { Text("Replace") }
            },
            dismissButton = { TextButton(onClick = { replacement = null }) { Text("Cancel") } }
        )
    }
    val pin = MapPinLogic.resolve(
        selectedLat = selectedLat,
        selectedLon = selectedLon,
        initialLat = initialLat,
        initialLon = initialLon,
        initialName = initialName,
        initialAddress = initialAddress,
        enteredName = enteredName,
        searchPin = searchPin,
        offlineSearchPin = offlineSearchPin,
        savedPlace = findSavedPlaceNearPin(selectedLat, selectedLon),
        nearbyPin = nearbyPin
    )
    val preferredPlace = pin.preferredPlace
    val pinName = pin.name
    val pinAddress = pin.address
    val activeRouteMode = routeMode

    fun closeRoutePreview() {
        routeMode = null
        routePreview = null
        webViewRef?.evaluateJavascript("endRoutePreview();", null)
    }

    LaunchedEffect(activeRouteMode, routeRetry) {
        val mode = activeRouteMode ?: return@LaunchedEffect
        routePreview = null
        webViewRef?.evaluateJavascript("clearRouteLine();", null)
        val result = onPreviewRoute(selectedLat, selectedLon, mode)
        if (result is RoutePreview.Found) {
            webViewRef?.evaluateJavascript("showRouteLine(${result.route.leafletPath()});", null)
        }
        routePreview = result
    }

    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<PlaceResult>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }
    var showNoResults by remember { mutableStateOf(false) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    fun selectPlace(place: PlaceResult) {
        focusManager.clearFocus()
        searchJob?.cancel()
        isSearching = false
        searchResults = emptyList()
        showNoResults = false
        searchPin = place
        offlineSearchPin = offlineOnly
        enteredName = null
        selectedLat = place.latitude
        selectedLon = place.longitude
        isPanning = false
        webViewRef?.evaluateJavascript("flyPinTo(${place.latitude}, ${place.longitude}, 17);", null)
    }

    LaunchedEffect(webViewRef, isMapLoading, searchResults) {
        if (!isMapLoading) {
            val markers = JSONArray(searchResults.mapIndexed { index, place ->
                listOf(place.latitude, place.longitude, place.name, index)
            })
            webViewRef?.evaluateJavascript("setSearchPlaces($markers);", null)
        }
    }

    var submitted by remember { mutableStateOf(false) }
    fun startSearch(query: String, explicit: Boolean) {
        if (query.isEmpty()) return
        submitted = explicit
        searchJob?.cancel()
        searchResults = emptyList()
        showNoResults = false
        isSearching = true
        searchJob = scope.launch {
            try {
                val matches = onSearchPlaces(query, offlineOnly, MapPoint(selectedLat, selectedLon), explicit)
                if (!currentCoroutineContext().isActive) return@launch
                searchResults = matches
                showNoResults = matches.isEmpty() && (explicit || offlineOnly)
            } finally {
                if (currentCoroutineContext().isActive) isSearching = false
            }
        }
    }

    fun search() {
        val query = searchQuery.trim()
        if (query.isEmpty()) return
        focusManager.clearFocus()
        startSearch(query, explicit = true)
    }

    // Live suggestions while typing, matching the home-screen search behavior.
    LaunchedEffect(searchQuery, offlineOnly) {
        val query = searchQuery.trim()
        if (query.length < 2) return@LaunchedEffect
        delay(350L)
        if (!submitted && !isSearching && searchResults.isEmpty() && !showNoResults) startSearch(query, explicit = false)
    }

    LaunchedEffect(userLat, userLon, userAccuracyMeters, isMapLoading) {
        if (!isMapLoading && userLat != null && userLon != null) {
            val accVal = userAccuracyMeters ?: 0f
            webViewRef?.evaluateJavascript("updateUserLocation($userLat, $userLon, $accVal);", null)
        }
    }

    LaunchedEffect(webViewRef, isMapLoading, savedPlaces) {
        if (!isMapLoading) {
            val labels = JSONArray(savedPlaces.asReversed().map { listOf(it.latitude, it.longitude, it.name) })
            webViewRef?.evaluateJavascript("setSavedPlaces($labels);", null)
        }
    }

    LaunchedEffect(isMapLoading) {
        if (isMapLoading) {
            delay(8_000L)
            mapLoadTimedOut = true
        }
    }

    // Debounced live address lookup when pin settles
    LaunchedEffect(selectedLat, selectedLon, isPanning, preferredPlace, offlineOnly) {
        val lat = selectedLat
        val lon = selectedLon
        if (offlineOnly || isPanning || preferredPlace?.address?.isNotBlank() == true || !LocationHelper.isValidLatLon(lat, lon)) {
            return@LaunchedEffect
        }
        delay(1_000L)
        val (name, address) = onResolveAddress(lat, lon) ?: return@LaunchedEffect
        nearbyPin = PlaceResult(name, address, lat, lon)
    }

    BackHandler(onBack = {
        if (routeMode != null) {
            closeRoutePreview()
        } else if (isSearching || searchResults.isNotEmpty() || showNoResults) {
            searchJob?.cancel()
            isSearching = false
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
                    initLat = selectedLat,
                    initLon = selectedLon,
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
                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                            val file = when (request.url.toString()) {
                                "https://appassets.androidplatform.net/leaflet.js" -> "leaflet.js"
                                "https://appassets.androidplatform.net/leaflet.css" -> "leaflet.css"
                                else -> return null
                            }
                            val type = if (file.endsWith(".js")) "application/javascript" else "text/css"
                            return WebResourceResponse(type, "UTF-8", ctx.assets.open("leaflet/$file"))
                        }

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
                            fun onResultTap(index: Int, lat: Double, lon: Double) {
                                post {
                                    val place = searchResults.getOrNull(index) ?: return@post
                                    if (routeMode == null && place.latitude == lat && place.longitude == lon) {
                                        selectPlace(place)
                                    }
                                }
                            }

                            @JavascriptInterface
                            fun onMapReady() {
                                post { isMapLoading = false }
                            }

                            @JavascriptInterface
                            fun onMapMoveStart() {
                                post { if (routeMode == null) isPanning = true }
                            }

                            @JavascriptInterface
                            fun onPinSettled(lat: Double, lon: Double) {
                                post {
                                    if (routeMode != null || !LocationHelper.isValidLatLon(lat, lon)) return@post
                                    if (LocationHelper.distanceMeters(selectedLat, selectedLon, lat, lon) > 1f) {
                                        enteredName = null
                                    }
                                    selectedLat = lat
                                    selectedLon = lon
                                    isPanning = false
                                }
                            }
                        },
                        "AndroidBridge"
                    )
                    loadDataWithBaseURL("https://appassets.androidplatform.net/", htmlContent, "text/html", "UTF-8", null)
                    webViewRef = this
                }
            },
            modifier = Modifier.fillMaxSize(),
            onRelease = { view ->
                if (webViewRef === view) webViewRef = null
                view.stopLoading()
                view.destroy()
            }
        )
        // Centered sharp target crosshair + teardrop pin (pan-to-place UX: finger never obscures target!)
        if (!isMapLoading && activeRouteMode == null) Box(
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

        // Destination name bubble above the pin so the place name stays visible on the map.
        if (!isMapLoading && activeRouteMode == null && pinName.isNotBlank()) Box(
            modifier = Modifier.align(Alignment.Center),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .offset(y = (-54).dp)
                    .widthIn(max = 290.dp),
                shape = RoundedCornerShape(999.dp),
                color = colors.surface.copy(alpha = 0.96f),
                border = BorderStroke(1.dp, colors.outlineVariant),
                shadowElevation = 6.dp
            ) {
                Text(
                    text = pinName,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    color = colors.onSurface,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (isMapLoading) {
            Surface(
                modifier = Modifier.align(Alignment.Center),
                shape = RoundedCornerShape(14.dp),
                color = colors.surface,
                shadowElevation = 6.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (!mapLoadTimedOut) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.5.dp)
                    }
                    Text(
                        when {
                            !mapLoadTimedOut -> "Loading map…"
                            else -> "Map unavailable. Check your connection or use Current."
                        },
                        color = colors.onSurface,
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
        modifier = Modifier.fillMaxSize().background(colors.surface).statusBarsPadding().navigationBarsPadding().imePadding()
    ) {
        if (activeRouteMode == null) Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = colors.surface,
                border = BorderStroke(1.dp, colors.outlineVariant),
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
                            tint = colors.onSurface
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
                                text = when {
                                    offlineOnly && offlinePlacesInstalled -> "Name, country or #GeoNames ID"
                                    offlineOnly -> "Saved or township place"
                                    else -> "Search places or addresses"
                                },
                                color = colors.onSurfaceVariant,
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
                                submitted = false
                                isSearching = false
                                searchResults = emptyList()
                                showNoResults = false
                            },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = colors.onSurface,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            cursorBrush = SolidColor(colors.primary),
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
                            color = colors.primary
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                searchJob?.cancel()
                                isSearching = false
                                searchQuery = ""
                                searchResults = emptyList()
                                showNoResults = false
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Clear", tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        }
                        if (!isSearching || !submitted) IconButton(
                            onClick = { search() },
                            modifier = Modifier.size(38.dp)
                        ) {
                            Icon(Icons.Default.Search, contentDescription = "Search", tint = colors.primary)
                        }
                    } else {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = null,
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.padding(end = 10.dp)
                        )
                    }
                }
            }

            // Dropdown search results
            AnimatedVisibility(visible = searchResults.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.surface,
                    border = BorderStroke(1.dp, colors.outlineVariant),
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
                                    .clickable(enabled = !isMapLoading) { selectPlace(place) }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (LocationHelper.isValidLatLon(selectedLat, selectedLon)) {
                                    val meters = LocationHelper.distanceMeters(selectedLat, selectedLon, place.latitude, place.longitude)
                                    Text(LocationHelper.formatDistance(meters), color = colors.primary, fontSize = 12.sp)
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    val title = if (place.isApproximateArea) "${place.name} (area match)" else place.name
                                    Text(title, color = colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (place.address.isNotBlank()) {
                                        Text(place.address, color = colors.onSurfaceVariant, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                            HorizontalDivider(color = colors.outlineVariant)
                        }
                    }
                }
            }

            if (showNoResults) {
                if (offlineOnly) {
                    Text(
                        "No local matches. Try another name or turn off Offline names.",
                        style = MaterialTheme.typography.bodySmall
                    )
                } else {
                    PlaceSearchFallback(query = searchQuery, onSearchInMaps = { onSearchInMaps(searchQuery) })
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = offlineOnly,
                    onClick = {
                        searchJob?.cancel()
                        isSearching = false
                        searchResults = emptyList()
                        showNoResults = false
                        offlineOnly = !offlineOnly
                        submitted = false
                    },
                    label = { Text("Offline names") }
                )
                if (searchQuery.isNotBlank() && !offlineOnly) TextButton(
                    enabled = !isPanning && !isSearching,
                    onClick = { search() }
                ) { Text("Search this area") }
                else TextButton(
                    enabled = !importingOfflinePlaces,
                    onClick = { offlineFilePicker.launch(arrayOf("*/*")) }
                ) {
                    Text(when {
                        importingOfflinePlaces -> "Importing places…"
                        offlinePlacesInstalled -> "Replace index"
                        else -> "Import places"
                    })
                }
            }

            // High-Contrast Segmented Map Layer Switcher Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.surface,
                    border = BorderStroke(1.dp, colors.outlineVariant),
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
                                    .background(if (selected) colors.primary else Color.Transparent)
                                    .clickable {
                                        layerStyle = style
                                        webViewRef?.evaluateJavascript("setLayer('${style.id}');", null)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = style.label,
                                    color = if (selected) colors.onPrimary else colors.onSurface,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = ::closeRoutePreview) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to pin")
                }
                Text("Route preview", style = MaterialTheme.typography.titleMedium)
            }
        }

        mapViewport(Modifier.fillMaxWidth().weight(1f)) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colors.surface,
                border = BorderStroke(1.dp, colors.outlineVariant),
                shadowElevation = 6.dp
            ) {
                Column {
                    IconButton(
                        onClick = {
                            webViewRef?.evaluateJavascript("zoomPickerBy(1);", null)
                        },
                        modifier = Modifier.size(44.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Zoom In", tint = colors.onSurface)
                    }
                    HorizontalDivider(modifier = Modifier.width(36.dp), color = colors.outlineVariant)
                    IconButton(
                        onClick = {
                            webViewRef?.evaluateJavascript("zoomPickerBy(-1);", null)
                        },
                        modifier = Modifier.size(44.dp)
                    ) {
                        Icon(Icons.Default.Remove, contentDescription = "Zoom Out", tint = colors.onSurface)
                    }
                }
            }

            if (activeRouteMode == null && userLat != null && userLon != null) {
                Surface(
                    shape = CircleShape,
                    color = colors.surface,
                    border = BorderStroke(1.dp, colors.outlineVariant),
                    shadowElevation = 6.dp
                ) {
                    IconButton(
                        onClick = {
                            webViewRef?.evaluateJavascript("flyPinTo($userLat, $userLon, 18);", null)
                        },
                        modifier = Modifier.size(46.dp)
                    ) {
                        Icon(Icons.Default.MyLocation, contentDescription = "Center on My Location", tint = colors.primary)
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
            color = colors.surface,
            border = BorderStroke(1.dp, colors.outlineVariant),
            shadowElevation = 14.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (activeRouteMode != null) {
                RoutePreviewPanel(
                    mode = activeRouteMode,
                    preview = routePreview,
                    destinationName = pinName,
                    onModeSelected = {
                        if (routeMode != it) {
                            routePreview = null
                            routeMode = it
                        }
                    },
                    onRetry = {
                        routePreview = null
                        routeRetry++
                    }
                )
            } else Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val pinReady = !isPanning && !isMapLoading && LocationHelper.isValidLatLon(selectedLat, selectedLon)
                val name = pinName.trim()
                val existing = savedPlaces.firstOrNull { it.name.equals(name, ignoreCase = true) }
                val alreadySaved = existing != null &&
                    LocationHelper.distanceMeters(selectedLat, selectedLon, existing.latitude, existing.longitude) <= 1f
                OutlinedTextField(
                    value = pinName,
                    onValueChange = { enteredName = it },
                    label = { Text("Destination name for SMS") },
                    placeholder = { Text("Building or place name") },
                    trailingIcon = {
                        IconButton(
                            enabled = pinReady && !alreadySaved && !LocationHelper.needsPinName(name),
                            onClick = {
                                focusManager.clearFocus()
                                if (existing == null) onSavePlace(selectedLat, selectedLon, name, pinAddress)
                                else replacement = PlaceResult(name, pinAddress, selectedLat, selectedLon)
                            }
                        ) {
                            if (alreadySaved) Icon(Icons.Default.Bookmark, "Saved on this phone")
                            else Icon(Icons.Default.BookmarkBorder, "Save place on this phone")
                        }
                    },
                    maxLines = 2,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = when {
                        !isPanning && alreadySaved -> "Saved on this phone"
                        !isPanning && pinAddress.isNotBlank() -> "Nearby address: $pinAddress"
                        else -> "Drag the map or tap to move the pin"
                    },
                    color = colors.onSurfaceVariant,
                    fontSize = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${LocationHelper.formatCoord(selectedLat)}, ${LocationHelper.formatCoord(selectedLon)}  •  ${radiusMeters.toInt()} m zone",
                        modifier = Modifier.weight(1f),
                        color = colors.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                    TextButton(
                        enabled = pinReady,
                        onClick = {
                            focusManager.clearFocus()
                            onSearchInMaps("$selectedLat,$selectedLon")
                        }
                    ) {
                        Text("Google Maps")
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (BuildConfig.ROUTING_URL.isBlank()) OutlinedButton(
                        onClick = { onPinDirections(selectedLat, selectedLon) },
                        enabled = pinReady,
                        modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) { Text("Directions") }
                    else OutlinedButton(
                        onClick = {
                            val map = webViewRef ?: return@OutlinedButton
                            focusManager.clearFocus()
                            searchJob?.cancel()
                            isSearching = false
                            searchResults = emptyList()
                            showNoResults = false
                            map.evaluateJavascript("beginRoutePreview($selectedLat, $selectedLon);", null)
                            routeMode = RouteMode.Drive
                        },
                        enabled = pinReady,
                        modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) { Text("Preview route") }
                    Button(
                        onClick = { onConfirm(selectedLat, selectedLon, pinName.trim(), pinAddress) },
                        enabled = pinReady,
                        modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Use this pin")
                    }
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
    val labels = JSONArray(TownshipPlaces.mapLabels.map {
        listOf(it.latitude, it.longitude, it.name.substringBefore(','))
    }).toString().replace("<", "\\u003c")

    return """
<!DOCTYPE html>
<html>
<head>
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline' 'self'; style-src 'unsafe-inline' 'self'; img-src data: https://tile.openstreetmap.org https://server.arcgisonline.com; base-uri 'none'; form-action 'none'" />
<link rel="stylesheet" href="/leaflet.css" />
<script src="/leaflet.js"></script>
<style>
  html, body {
    margin: 0;
    overflow: hidden;
    background: #e5e9f0;
  }
  #map { position: fixed; inset: 0; }
  .township-label {
    background: rgba(255,255,255,.94); color: #065f46; border: 1px solid #86bcae;
    border-radius: 7px; padding: 3px 6px; font: 600 12px/16px sans-serif;
    white-space: nowrap; box-shadow: 0 1px 4px #0003;
  }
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
<div id="offline-banner">Map imagery unavailable. Saved places and local labels still work.</div>
<div id="map"></div>
<script>
  var map = L.map('map', {
    zoomControl: false,
    attributionControl: true
  }).setView([$initLat, $initLon], $initialZoom);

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

  var selectedPin = L.latLng($initLat, $initLon);
  var adjustingViewport = false;
  var pinMoving = false;
  var draggingPin = false;
  var settleTimer = null;
  var previewPin = null;
  var previewZoom = null;
  var routeLine = null;

  function alignToPin(zoom) {
    adjustingViewport = true;
    try {
      map.setView(selectedPin, zoom, { animate: false });
      radiusCircle.setLatLng(selectedPin);
    } finally {
      adjustingViewport = false;
    }
  }

  function reportSettledPin() {
    if (window.AndroidBridge) {
      window.AndroidBridge.onPinSettled(selectedPin.lat, selectedPin.lng);
    }
  }

  function flyPinTo(lat, lon, targetZoom) {
    if (previewPin) return;
    clearTimeout(settleTimer);
    pinMoving = false;
    selectedPin = map.wrapLatLng(L.latLng(lat, lon));
    var zoom = targetZoom ? Math.max(map.getZoom(), targetZoom) : map.getZoom();
    alignToPin(zoom);
    reportSettledPin();
  }

  function zoomPickerBy(delta) {
    var zoom = Math.max(map.getMinZoom(), Math.min(map.getMaxZoom(), map.getZoom() + delta));
    if (previewPin || pinMoving) {
      map.setZoom(zoom);
    } else {
      alignToPin(zoom);
    }
  }

  function beginRoutePreview(lat, lon) {
    previewZoom = map.getZoom();
    previewPin = L.circleMarker([lat, lon], {
      radius: 8, fillColor: '#dc2626', fillOpacity: 1, color: '#ffffff', weight: 3
    }).addTo(map);
  }

  function clearRouteLine() {
    if (routeLine) routeLine.remove();
    routeLine = null;
  }

  function showRouteLine(points) {
    if (!previewPin) return;
    clearRouteLine();
    routeLine = L.layerGroup([
      L.polyline(points, { color: '#ffffff', weight: 8, opacity: 0.9 }),
      L.polyline(points, { color: '#2864dc', weight: 5 })
    ]).addTo(map);
    previewPin.bringToFront();
    var bounds = L.latLngBounds(points);
    bounds.extend(previewPin.getLatLng());
    map.fitBounds(bounds, { padding: [24, 24], maxZoom: 17, animate: false });
  }

  function endRoutePreview() {
    if (!previewPin) return;
    clearRouteLine();
    previewPin.remove();
    previewPin = null;
    alignToPin(previewZoom);
  }

  function startPinMove() {
    if (pinMoving) return;
    pinMoving = true;
    if (window.AndroidBridge) window.AndroidBridge.onMapMoveStart();
  }

  function schedulePinSettle() {
    clearTimeout(settleTimer);
    if (draggingPin || !pinMoving) return;
    settleTimer = setTimeout(function() {
      selectedPin = map.wrapLatLng(map.getCenter());
      pinMoving = false;
      radiusCircle.setLatLng(selectedPin);
      reportSettledPin();
    }, 160);
  }

  var townshipPlaces = $labels;
  var searchPlaces = [];
  function setSearchPlaces(places) {
    searchPlaces = places;
    drawTownshipLabels();
  }
  var savedPlaces = [];
  function setSavedPlaces(places) {
    savedPlaces = places;
    drawTownshipLabels();
  }
  var townshipLayer = L.layerGroup().addTo(map);
  function drawTownshipLabels() {
    townshipLayer.clearLayers();
    if (previewPin) return;
    var bounds = map.getBounds(), center = map.getCenter(), boxes = [];
    var visible = searchPlaces.concat(map.getZoom() >= 13 ? savedPlaces : [],
      map.getZoom() >= 14 ? townshipPlaces : []);
    visible.filter(function(p) { return bounds.contains([p[0], p[1]]); })
      .sort(function(a,b) {
        return Number(searchPlaces.includes(b)) - Number(searchPlaces.includes(a)) ||
          Number(savedPlaces.includes(b)) - Number(savedPlaces.includes(a)) ||
          center.distanceTo([a[0],a[1]]) - center.distanceTo([b[0],b[1]]);
      })
      .forEach(function(p) {
        var point = L.latLng(p[0], p[1]);
        var saved = savedPlaces.includes(p);
        // The center pin already has its own Compose label.
        var result = p.length === 4;
        if (!result && center.distanceTo(point) <= (saved ? 25 : 18)) return;
        var xy = map.latLngToContainerPoint(point);
        var label = (saved ? '★ ' : '') + (p[2].length > 32 ? p[2].slice(0,31) + '…' : p[2]);
        var width = label.length * 7 + 18;
        var crowded = boxes.some(function(b) {
          return Math.abs(xy.x - b.x) < (width + b.width)/2 && Math.abs(xy.y - b.y) < 30;
        });
        var text = document.createElement('span');
        text.textContent = label;
        var marker = L.circleMarker(point, {
          radius:result ? 8 : 4, color:'#fff', weight:2, fillColor:result ? '#2563eb' : saved ? '#b45309' : '#047857', fillOpacity:1,
          bubblingMouseEvents:false
        }).addTo(townshipLayer);
        function selectPlace() {
          if (result) window.AndroidBridge.onResultTap(p[3], p[0], p[1]);
          else flyPinTo(p[0], p[1], 17);
        }
        marker.on('click', selectPlace);
        if (result) marker.bringToFront();
        if (crowded) return;
        boxes.push({x:xy.x, y:xy.y, width:width});
        if (result) text.style.color = '#1d4ed8';
        marker.bindTooltip(text, {
          permanent:true, interactive:true, direction:'top', offset:[0,-4], className:'township-label'
        });
        L.DomEvent.on(marker.getTooltip().getElement(), 'click', function(event) {
          L.DomEvent.stop(event);
          selectPlace();
        });
      });
  }
  map.on('moveend', drawTownshipLabels);
  drawTownshipLabels();

  map.on('dragstart', function() {
    if (previewPin) return;
    draggingPin = true;
    startPinMove();
    clearTimeout(settleTimer);
  });

  map.on('dragend', function() {
    draggingPin = false;
    if (!previewPin) schedulePinSettle();
  });

  map.on('zoomstart', function() {
    if (!adjustingViewport && !previewPin) startPinMove();
  });

  map.getContainer().addEventListener('keydown', function(event) {
    if (!previewPin && ['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown'].includes(event.key)) {
      startPinMove();
      schedulePinSettle();
    }
  }, true);

  map.on('move', function() {
    if (adjustingViewport || previewPin || !pinMoving) return;
    radiusCircle.setLatLng(map.getCenter());
    schedulePinSettle();
  });

  map.on('moveend', function() {
    if (!adjustingViewport && !previewPin) schedulePinSettle();
  });

  map.on('click', function(e) {
    flyPinTo(e.latlng.lat, e.latlng.lng, null);
  });

  // Leaflet emits move events on resize. Keep the exact pin when Compose changes the viewport.
  new ResizeObserver(function() {
    adjustingViewport = true;
    try {
      map.invalidateSize({ animate: false });
    } finally {
      adjustingViewport = false;
    }
    if (!previewPin && !pinMoving) alignToPin(map.getZoom());
  }).observe(document.getElementById('map'));

  if (window.AndroidBridge) window.AndroidBridge.onMapReady();
</script>
</body>
</html>
""".trimIndent()
}
