package com.example.routekeeper.ui.components

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.routekeeper.data.model.Coordinate
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.model.GpsBreadcrumb
import com.example.routekeeper.ui.theme.RouteTheme
import org.json.JSONArray
import org.json.JSONObject

/**
 * High-performance Leaflet.js interactive map component rendered via an optimized Android WebView.
 * Loads OpenStreetMap tiles and automatically initializes and renders:
 * - Delivery stop pins with sequence / paperwork drop badges and delivered checkmarks
 * - Current driver location (van / pulsing beacon)
 * - Planned road navigation path polyline
 * - Actual GPS driven breadcrumbs colored by driving speed telemetry
 * - Auto-fit bounds and Leaflet size invalidation to guarantee the map never renders blank.
 */
@Composable
fun LeafletRouteMapView(
    stops: List<DeliveryStop>,
    plannedPath: List<Coordinate> = emptyList(),
    actualTrack: List<GpsBreadcrumb> = emptyList(),
    activeNavigatingStopId: String? = null,
    isRecordingGps: Boolean = false,
    mapTitle: String = "LIVE LEAFLET ROUTE MAP",
    modifier: Modifier = Modifier,
    onSelectStop: (DeliveryStop) -> Unit = {}
) {
    val colors = RouteTheme.colors
    var isFullscreen by remember { mutableStateOf(false) }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("leaflet_route_map_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
        border = BorderStroke(1.dp, colors.borderSubtle)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Header Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Map,
                        contentDescription = null,
                        tint = colors.brandPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = mapTitle,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = colors.brandPrimary,
                        letterSpacing = 0.5.sp
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = colors.accentContainer
                    ) {
                        Text(
                            text = "${stops.count { it.latitude != null }} drops · ${actualTrack.size} GPS",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.onAccentContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }

                    IconButton(
                        onClick = { isFullscreen = true },
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(colors.cardSurfaceVariant)
                            .testTag("leaflet_fullscreen_toggle_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Fullscreen,
                            contentDescription = "Expand Fullscreen Leaflet Map",
                            tint = colors.brandPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Embedded Map Container
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(300.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.canvasBg)
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(12.dp))
            ) {
                LeafletWebViewViewport(
                    stops = stops,
                    plannedPath = plannedPath,
                    actualTrack = actualTrack,
                    activeNavigatingStopId = activeNavigatingStopId,
                    isRecordingGps = isRecordingGps,
                    isDarkTheme = colors.isDark,
                    onSelectStop = onSelectStop
                )
            }
        }
    }

    if (isFullscreen) {
        Dialog(
            onDismissRequest = { isFullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("leaflet_fullscreen_dialog"),
                color = colors.canvasBg
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    LeafletWebViewViewport(
                        stops = stops,
                        plannedPath = plannedPath,
                        actualTrack = actualTrack,
                        activeNavigatingStopId = activeNavigatingStopId,
                        isRecordingGps = isRecordingGps,
                        isDarkTheme = colors.isDark,
                        onSelectStop = { stop ->
                            isFullscreen = false
                            onSelectStop(stop)
                        }
                    )

                    // Close Fullscreen Button
                    IconButton(
                        onClick = { isFullscreen = false },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(16.dp)
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(colors.cardSurface.copy(alpha = 0.94f))
                            .border(1.dp, colors.borderSubtle, CircleShape)
                            .testTag("close_leaflet_fullscreen_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close Fullscreen",
                            tint = colors.brandPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LeafletWebViewViewport(
    stops: List<DeliveryStop>,
    plannedPath: List<Coordinate>,
    actualTrack: List<GpsBreadcrumb>,
    activeNavigatingStopId: String?,
    isRecordingGps: Boolean,
    isDarkTheme: Boolean,
    modifier: Modifier = Modifier,
    onSelectStop: (DeliveryStop) -> Unit = {}
) {
    val context = LocalContext.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var isMapLoaded by remember { mutableStateOf(false) }

    // Generate JSON payload representing current driver and delivery coordinates
    val (stopsJson, driverJson, plannedPathJson, trackJson) = remember(
        stops,
        plannedPath,
        actualTrack,
        activeNavigatingStopId,
        isRecordingGps
    ) {
        buildLeafletJsonPayload(
            stops = stops,
            plannedPath = plannedPath,
            actualTrack = actualTrack,
            activeNavigatingStopId = activeNavigatingStopId,
            isRecordingGps = isRecordingGps
        )
    }

    val initialHtml = remember(isDarkTheme) {
        buildLeafletHtmlTemplate(isDark = isDarkTheme)
    }

    // Push dynamic updates to the Leaflet map instance without reloading the HTML page
    LaunchedEffect(isMapLoaded, stopsJson, driverJson, plannedPathJson, trackJson) {
        if (isMapLoaded) {
            webViewRef?.let { wv ->
                val js = "if (window.updateMapData) { window.updateMapData($stopsJson, $driverJson, $plannedPathJson, $trackJson); }"
                wv.evaluateJavascript(js, null)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.destroy()
            webViewRef = null
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        loadWithOverviewMode = true
                        useWideViewPort = true
                        allowFileAccess = true
                        allowContentAccess = true
                        mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                        cacheMode = WebSettings.LOAD_DEFAULT
                    }
                    webChromeClient = WebChromeClient()
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            isMapLoaded = true
                            // Trigger initial map data injection and size invalidation
                            val js = "if (window.initLeafletMap) { window.initLeafletMap($stopsJson, $driverJson, $plannedPathJson, $trackJson); }"
                            view?.evaluateJavascript(js, null)
                        }

                        override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                            super.onReceivedError(view, request, error)
                        }
                    }

                    // Expose safe JS Interface for stop selection clicks
                    addJavascriptInterface(object {
                        @android.webkit.JavascriptInterface
                        fun onStopClicked(stopId: String) {
                            val target = stops.find { it.id == stopId }
                            if (target != null) {
                                viewTreeObserver?.let {
                                    post { onSelectStop(target) }
                                }
                            }
                        }
                    }, "AndroidBridge")

                    loadDataWithBaseURL(
                        "https://routekeeper.local/",
                        initialHtml,
                        "text/html",
                        "UTF-8",
                        null
                    )
                    webViewRef = this
                }
            },
            update = { wv ->
                webViewRef = wv
            }
        )

        // Loading overlay until Leaflet finishes initializing
        if (!isMapLoaded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(if (isDarkTheme) Color(0xFF111827) else Color(0xFFF8FAFC)),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = Color(0xFF285C4F)
                    )
                    Text(
                        text = "Loading Leaflet street map...",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isDarkTheme) Color(0xFFE5E7EB) else Color(0xFF374151)
                    )
                }
            }
        }

        // Floating Action Controls: Fit All, Center Driver, Zoom In, Zoom Out
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FloatingMapButton(
                icon = Icons.Default.CenterFocusStrong,
                contentDescription = "Fit All Stops",
                onClick = {
                    webViewRef?.evaluateJavascript("if (window.fitAllRouteBounds) { window.fitAllRouteBounds(); }", null)
                }
            )

            FloatingMapButton(
                icon = Icons.Default.MyLocation,
                contentDescription = "Center on Driver Location",
                onClick = {
                    webViewRef?.evaluateJavascript("if (window.centerOnDriver) { window.centerOnDriver(); }", null)
                }
            )

            FloatingMapButton(
                icon = Icons.Default.Add,
                contentDescription = "Zoom In",
                onClick = {
                    webViewRef?.evaluateJavascript("if (window.map) { window.map.zoomIn(); }", null)
                }
            )

            FloatingMapButton(
                icon = Icons.Default.Remove,
                contentDescription = "Zoom Out",
                onClick = {
                    webViewRef?.evaluateJavascript("if (window.map) { window.map.zoomOut(); }", null)
                }
            )
        }
    }
}

@Composable
private fun FloatingMapButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.size(38.dp),
        shape = CircleShape,
        color = Color(0xFF1E293B).copy(alpha = 0.92f),
        border = BorderStroke(1.dp, Color(0xFF475569)),
        shadowElevation = 3.dp
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = Color.White,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

internal fun buildLeafletJsonPayload(
    stops: List<DeliveryStop>,
    plannedPath: List<Coordinate>,
    actualTrack: List<GpsBreadcrumb>,
    activeNavigatingStopId: String?,
    isRecordingGps: Boolean
): Array<String> {
    val stopsArray = JSONArray()
    stops.forEachIndexed { idx, st ->
        if (st.latitude != null && st.longitude != null) {
            val obj = JSONObject()
            obj.put("id", st.id)
            obj.put("name", st.name)
            obj.put("address", st.address)
            obj.put("lat", st.latitude)
            obj.put("lon", st.longitude)
            obj.put("delivered", st.delivered)
            obj.put("stopNum", idx + 1)
            obj.put("dropNum", st.dropNumber ?: "")
            obj.put("orderId", st.orderId ?: "")
            obj.put("isNavigating", st.id == activeNavigatingStopId)
            val timeStr = st.timeWindow?.let { "${it.startTime}-${it.endTime}" } ?: ""
            obj.put("timeSlot", timeStr)
            stopsArray.put(obj)
        }
    }

    val driverObj = JSONObject()
    val lastCrumb = actualTrack.lastOrNull()
    if (lastCrumb != null) {
        driverObj.put("lat", lastCrumb.latitude)
        driverObj.put("lon", lastCrumb.longitude)
        driverObj.put("speedMph", lastCrumb.speedMph)
        driverObj.put("speedLimitMph", lastCrumb.speedLimitMph)
        driverObj.put("isSpeeding", lastCrumb.isSpeeding)
        driverObj.put("isRecording", isRecordingGps)
        driverObj.put("hasDriver", true)
    } else {
        val firstStop = stops.firstOrNull { it.latitude != null && it.longitude != null }
        if (firstStop != null) {
            driverObj.put("lat", firstStop.latitude)
            driverObj.put("lon", firstStop.longitude)
            driverObj.put("speedMph", 0f)
            driverObj.put("speedLimitMph", 30f)
            driverObj.put("isSpeeding", false)
            driverObj.put("isRecording", false)
            driverObj.put("hasDriver", false)
        } else {
            driverObj.put("hasDriver", false)
        }
    }

    val pathArray = JSONArray()
    if (plannedPath.size >= 2) {
        plannedPath.forEach { c ->
            val pt = JSONArray()
            pt.put(c.latitude)
            pt.put(c.longitude)
            pathArray.put(pt)
        }
    } else {
        stops.filter { it.latitude != null && it.longitude != null }.forEach { st ->
            val pt = JSONArray()
            pt.put(st.latitude!!)
            pt.put(st.longitude!!)
            pathArray.put(pt)
        }
    }

    val trackArray = JSONArray()
    actualTrack.forEach { b ->
        val obj = JSONObject()
        obj.put("lat", b.latitude)
        obj.put("lon", b.longitude)
        obj.put("speed", b.speedMph)
        obj.put("limit", b.speedLimitMph)
        obj.put("speeding", b.isSpeeding)
        trackArray.put(obj)
    }

    return arrayOf(
        stopsArray.toString(),
        driverObj.toString(),
        pathArray.toString(),
        trackArray.toString()
    )
}

internal fun buildLeafletHtmlTemplate(isDark: Boolean): String {
    val bgColor = if (isDark) "#111827" else "#F8FAFC"
    val popupBg = if (isDark) "#1F2937" else "#FFFFFF"
    val popupText = if (isDark) "#F9FAFB" else "#111827"
    val popupMuted = if (isDark) "#9CA3AF" else "#4B5563"

    return """
<!DOCTYPE html>
<html>
<head>
    <meta charset="utf-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
    <!-- Local Asset Leaflet CSS with unpkg fallback -->
    <link rel="stylesheet" href="file:///android_asset/leaflet/leaflet.css" />
    <link rel="stylesheet" href="https://unpkg.com/leaflet@1.9.4/dist/leaflet.css" />
    <style>
        html, body {
            margin: 0;
            padding: 0;
            width: 100%;
            height: 100%;
            overflow: hidden;
            background-color: $bgColor;
            font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Helvetica, Arial, sans-serif;
        }
        #map {
            width: 100%;
            height: 100%;
            position: absolute;
            top: 0;
            bottom: 0;
            left: 0;
            right: 0;
            background-color: $bgColor;
        }
        .stop-pin {
            display: flex;
            align-items: center;
            justify-content: center;
            border-radius: 50%;
            color: #ffffff;
            font-weight: 900;
            font-size: 11px;
            box-shadow: 0 3px 8px rgba(0,0,0,0.55);
            border: 2px solid #ffffff;
            text-align: center;
            cursor: pointer;
            transition: transform 0.15s ease-out;
        }
        .stop-pin:hover {
            transform: scale(1.15);
        }
        .stop-pending {
            background: linear-gradient(135deg, #1E453B, #285C4F);
        }
        .stop-delivered {
            background: linear-gradient(135deg, #059669, #10B981);
        }
        .stop-navigating {
            background: linear-gradient(135deg, #1D4ED8, #3B82F6);
            border-color: #93C5FD;
            animation: pulse-nav 1.6s infinite;
        }
        @keyframes pulse-nav {
            0% { box-shadow: 0 0 0 0 rgba(59, 130, 246, 0.7); }
            70% { box-shadow: 0 0 0 12px rgba(59, 130, 246, 0); }
            100% { box-shadow: 0 0 0 0 rgba(59, 130, 246, 0); }
        }
        .driver-van-marker {
            display: flex;
            align-items: center;
            justify-content: center;
            width: 36px;
            height: 36px;
            background: #2563EB;
            border-radius: 50%;
            border: 2.5px solid #ffffff;
            box-shadow: 0 0 12px rgba(37, 99, 235, 0.85);
            font-size: 18px;
            animation: pulse-van 2s infinite;
        }
        @keyframes pulse-van {
            0% { box-shadow: 0 0 0 0 rgba(37, 99, 235, 0.8); }
            70% { box-shadow: 0 0 0 14px rgba(37, 99, 235, 0); }
            100% { box-shadow: 0 0 0 0 rgba(37, 99, 235, 0); }
        }
        .leaflet-popup-content-wrapper {
            background: $popupBg !important;
            color: $popupText !important;
            border-radius: 12px !important;
            box-shadow: 0 4px 14px rgba(0,0,0,0.4) !important;
            padding: 4px !important;
        }
        .leaflet-popup-tip {
            background: $popupBg !important;
        }
        .popup-card {
            padding: 4px 6px;
        }
        .popup-title {
            font-weight: 800;
            font-size: 13px;
            color: #10B981;
            margin-bottom: 3px;
        }
        .popup-addr {
            font-size: 11px;
            color: $popupMuted;
            margin-bottom: 4px;
            line-height: 1.3;
        }
        .popup-pill {
            display: inline-block;
            font-size: 10px;
            font-weight: 700;
            padding: 2px 7px;
            border-radius: 6px;
            background: #E8F5B8;
            color: #1E453B;
        }
    </style>
</head>
<body>
    <div id="map"></div>

    <!-- Local Asset Leaflet JS with unpkg fallback -->
    <script src="file:///android_asset/leaflet/leaflet.js"></script>
    <script src="https://unpkg.com/leaflet@1.9.4/dist/leaflet.js"></script>

    <script>
        var map = null;
        var markersGroup = null;
        var plannedPolyline = null;
        var trackGroup = null;
        var driverMarker = null;
        var routeBounds = null;

        function initLeafletMap(stops, driver, plannedPath, track) {
            if (typeof L === 'undefined') {
                setTimeout(function() { initLeafletMap(stops, driver, plannedPath, track); }, 200);
                return;
            }

            if (!map) {
                map = L.map('map', {
                    zoomControl: false,
                    attributionControl: false
                });

                // Standard OpenStreetMap street tiles
                L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
                    maxZoom: 19,
                    attribution: '&copy; OpenStreetMap'
                }).addTo(map);

                markersGroup = L.layerGroup().addTo(map);
                trackGroup = L.layerGroup().addTo(map);

                // Leaflet attribution in bottom-left
                L.control.attribution({ position: 'bottomleft', prefix: 'Leaflet · OpenStreetMap' }).addTo(map);
            }

            updateMapData(stops, driver, plannedPath, track);

            // Double invalidation to prevent blank/grey canvas during view expansion
            setTimeout(function() {
                if (map) {
                    map.invalidateSize(true);
                    if (routeBounds && routeBounds.isValid()) {
                        map.fitBounds(routeBounds, { padding: [35, 35], maxZoom: 16 });
                    }
                }
            }, 180);
            setTimeout(function() {
                if (map) { map.invalidateSize(true); }
            }, 600);
        }

        function updateMapData(stops, driver, plannedPath, track) {
            if (!map || typeof L === 'undefined') return;

            var allLatLngs = [];

            // 1. Render Delivery Stop Markers
            if (markersGroup) markersGroup.clearLayers();
            if (stops && stops.length > 0) {
                stops.forEach(function(s) {
                    if (s.lat && s.lon) {
                        var latLng = L.latLng(s.lat, s.lon);
                        allLatLngs.push(latLng);

                        var pinClass = s.delivered ? 'stop-delivered' : (s.isNavigating ? 'stop-navigating' : 'stop-pending');
                        var badgeText = s.delivered ? '✓' : (s.dropNum ? s.dropNum : s.stopNum);

                        var icon = L.divIcon({
                            className: 'custom-pin-wrapper',
                            html: '<div class="stop-pin ' + pinClass + '" style="width: 26px; height: 26px;">' + badgeText + '</div>',
                            iconSize: [26, 26],
                            iconAnchor: [13, 13]
                        });

                        var marker = L.marker(latLng, { icon: icon });
                        var popupContent = '<div class="popup-card">' +
                            '<div class="popup-title">#' + s.stopNum + ' ' + (s.name || 'Customer') + (s.dropNum ? ' (Drop #' + s.dropNum + ')' : '') + '</div>' +
                            '<div class="popup-addr">' + (s.address || '') + '</div>' +
                            (s.timeSlot ? '<span class="popup-pill">' + s.timeSlot + '</span>' : '') +
                            '</div>';

                        marker.bindPopup(popupContent);
                        marker.on('click', function() {
                            if (window.AndroidBridge && window.AndroidBridge.onStopClicked) {
                                window.AndroidBridge.onStopClicked(s.id);
                            }
                        });
                        markersGroup.addLayer(marker);
                    }
                });
            }

            // 2. Render Planned Road Navigation Route
            if (plannedPolyline) {
                map.removeLayer(plannedPolyline);
                plannedPolyline = null;
            }
            if (plannedPath && plannedPath.length >= 2) {
                var polyPoints = [];
                plannedPath.forEach(function(p) {
                    var pt = L.latLng(p[0], p[1]);
                    polyPoints.push(pt);
                    allLatLngs.push(pt);
                });
                plannedPolyline = L.polyline(polyPoints, {
                    color: '#2563EB',
                    weight: 4.5,
                    opacity: 0.82,
                    dashArray: '8, 8'
                }).addTo(map);
            }

            // 3. Render Actual Driven GPS Track (colored by speed)
            if (trackGroup) trackGroup.clearLayers();
            if (track && track.length >= 2) {
                for (var i = 0; i < track.length - 1; i++) {
                    var a = track[i];
                    var b = track[i+1];
                    var segSpeed = Math.max(a.speed || 0, b.speed || 0);
                    var segLimit = Math.max(a.limit || 30, b.limit || 30);
                    var segColor = '#10B981'; // Green (clear)
                    if (a.speeding || b.speeding || segSpeed > segLimit) {
                        segColor = '#EF4444'; // Red (speeding)
                    } else if (segSpeed >= segLimit * 0.85) {
                        segColor = '#F59E0B'; // Amber (fast)
                    }
                    var segLine = L.polyline([[a.lat, a.lon], [b.lat, b.lon]], {
                        color: segColor,
                        weight: 5,
                        opacity: 0.95
                    });
                    trackGroup.addLayer(segLine);
                    allLatLngs.push(L.latLng(a.lat, a.lon));
                }
            }

            // 4. Render Live Driver Location Van
            if (driverMarker) {
                map.removeLayer(driverMarker);
                driverMarker = null;
            }
            if (driver && driver.hasDriver && driver.lat && driver.lon) {
                var driverPos = L.latLng(driver.lat, driver.lon);
                allLatLngs.push(driverPos);
                var driverIcon = L.divIcon({
                    className: 'driver-van-wrapper',
                    html: '<div class="driver-van-marker">🚚</div>',
                    iconSize: [36, 36],
                    iconAnchor: [18, 18]
                });
                driverMarker = L.marker(driverPos, { icon: driverIcon, zIndexOffset: 1000 }).addTo(map);
                driverMarker.bindPopup('<div class="popup-card"><div class="popup-title">🚚 Driver Live Location</div><div class="popup-addr">GPS Speed: ' + Math.round(driver.speedMph || 0) + ' mph</div></div>');
            }

            // 5. Fit bounds to contain all stops and driver position
            if (allLatLngs.length > 0) {
                routeBounds = L.latLngBounds(allLatLngs);
                if (routeBounds.isValid()) {
                    map.fitBounds(routeBounds, { padding: [35, 35], maxZoom: 16 });
                }
            } else {
                map.setView([51.5074, -0.1278], 12);
            }
        }

        function fitAllRouteBounds() {
            if (map && routeBounds && routeBounds.isValid()) {
                map.fitBounds(routeBounds, { padding: [35, 35], maxZoom: 16 });
            }
        }

        function centerOnDriver() {
            if (map && driverMarker) {
                map.setView(driverMarker.getLatLng(), 16);
                driverMarker.openPopup();
            } else if (map && routeBounds && routeBounds.isValid()) {
                map.fitBounds(routeBounds, { padding: [35, 35] });
            }
        }

        window.onload = function() {
            setTimeout(function() {
                if (map) map.invalidateSize(true);
            }, 300);
        };
    </script>
</body>
</html>
    """.trimIndent()
}
