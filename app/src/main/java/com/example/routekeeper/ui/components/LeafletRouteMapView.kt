package com.example.routekeeper.ui.components

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.example.routekeeper.data.model.Coordinate
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.model.GpsBreadcrumb
import com.example.routekeeper.data.model.QuietWaitStop
import com.example.routekeeper.data.model.TrafficLevel
import com.example.routekeeper.data.model.TrafficRouteSegment
import com.example.routekeeper.ui.theme.RouteTheme
import org.json.JSONArray
import org.json.JSONObject

/**
 * High-performance Leaflet.js interactive map component rendered via an optimized Android WebView.
 * Inlines bundled Leaflet CSS/JS from assets so initialization is immediate and offline-safe,
 * sets a compliant User-Agent for OpenStreetMap tiles with automatic CartoDB failover,
 * and uses ResizeObserver + invalidateSize(true) so the map never renders blank.
 */
@Composable
fun LeafletRouteMapView(
    stops: List<DeliveryStop>,
    plannedPath: List<Coordinate> = emptyList(),
    trafficSegments: List<TrafficRouteSegment> = emptyList(),
    actualTrack: List<GpsBreadcrumb> = emptyList(),
    activeNavigatingStopId: String? = null,
    selectedStopId: String? = null,
    startStop: DeliveryStop? = null,
    endStop: DeliveryStop? = null,
    waitStops: List<QuietWaitStop> = emptyList(),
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
                            .size(48.dp)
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

            // Embedded Map Container (unmounted while fullscreen dialog is active to avoid dual-WebView compositor issues)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(300.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.canvasBg)
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(12.dp))
            ) {
                if (!isFullscreen) {
                    LeafletWebViewViewport(
                        stops = stops,
                        plannedPath = plannedPath,
                        trafficSegments = trafficSegments,
                        actualTrack = actualTrack,
                        activeNavigatingStopId = activeNavigatingStopId,
                        selectedStopId = selectedStopId,
                        startStop = startStop,
                        endStop = endStop,
                        waitStops = waitStops,
                        isRecordingGps = isRecordingGps,
                        isDarkTheme = colors.isDark,
                        onSelectStop = onSelectStop
                    )
                }
            }
        }
    }

    if (isFullscreen) {
        Dialog(
            onDismissRequest = { isFullscreen = false },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false
            )
        ) {
            val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
            SideEffect {
                dialogWindow?.let { win ->
                    win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    win.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
                    win.setDimAmount(0f)
                }
            }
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
                        trafficSegments = trafficSegments,
                        actualTrack = actualTrack,
                        activeNavigatingStopId = activeNavigatingStopId,
                        selectedStopId = selectedStopId,
                        startStop = startStop,
                        endStop = endStop,
                        waitStops = waitStops,
                        isRecordingGps = isRecordingGps,
                        isDarkTheme = colors.isDark,
                        modifier = Modifier.fillMaxSize(),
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
                            .statusBarsPadding()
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
    trafficSegments: List<TrafficRouteSegment> = emptyList(),
    actualTrack: List<GpsBreadcrumb>,
    activeNavigatingStopId: String?,
    selectedStopId: String? = null,
    startStop: DeliveryStop? = null,
    endStop: DeliveryStop? = null,
    waitStops: List<QuietWaitStop> = emptyList(),
    isRecordingGps: Boolean,
    isDarkTheme: Boolean,
    modifier: Modifier = Modifier,
    onSelectStop: (DeliveryStop) -> Unit = {}
) {
    val context = LocalContext.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var isMapLoaded by remember { mutableStateOf(false) }

    val latestStops by rememberUpdatedState(stops)
    val latestOnSelectStop by rememberUpdatedState(onSelectStop)

    val (leafletCss, leafletJs) = remember {
        val css = runCatching {
            context.assets.open("leaflet/leaflet.css").bufferedReader().use { it.readText() }
        }.getOrDefault("")
        val js = runCatching {
            context.assets.open("leaflet/leaflet.js").bufferedReader().use { it.readText() }
        }.getOrDefault("")
        css to js
    }

    // Generate JSON payload representing current driver, depot, layby, and delivery coordinates
    val payload = remember(
        stops,
        plannedPath,
        trafficSegments,
        actualTrack,
        activeNavigatingStopId,
        selectedStopId,
        startStop,
        endStop,
        waitStops,
        isRecordingGps
    ) {
        buildLeafletJsonPayload(
            stops = stops,
            plannedPath = plannedPath,
            trafficSegments = trafficSegments,
            actualTrack = actualTrack,
            activeNavigatingStopId = activeNavigatingStopId,
            selectedStopId = selectedStopId,
            startStop = startStop,
            endStop = endStop,
            waitStops = waitStops,
            isRecordingGps = isRecordingGps
        )
    }

    val initialHtml = remember(isDarkTheme, leafletCss, leafletJs) {
        buildLeafletHtmlTemplate(
            isDark = isDarkTheme,
            inlineLeafletCss = leafletCss,
            inlineLeafletJs = leafletJs
        )
    }

    // Push dynamic updates to the Leaflet map instance without reloading the HTML page
    LaunchedEffect(
        isMapLoaded,
        payload
    ) {
        if (isMapLoaded) {
            webViewRef?.let { wv ->
                val js = "if (window.updateMapData) { window.updateMapData(${payload.stopsJson}, ${payload.driverJson}, ${payload.plannedPathJson}, ${payload.trackJson}, ${payload.depotsJson}, ${payload.trafficJson}, ${payload.waitStopsJson}); }"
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

    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged {
                if (isMapLoaded && it.width > 0 && it.height > 0) {
                    webViewRef?.evaluateJavascript("if (window.map) { window.map.invalidateSize(true); }", null)
                }
            }
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    setBackgroundColor(if (isDarkTheme) AndroidColor.parseColor("#111827") else AndroidColor.parseColor("#F8FAFC"))
                    setOnTouchListener { v, event ->
                        when (event.actionMasked) {
                            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                                v.parent?.requestDisallowInterceptTouchEvent(true)
                            }
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                v.parent?.requestDisallowInterceptTouchEvent(false)
                            }
                        }
                        false
                    }
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        allowFileAccess = true
                        allowContentAccess = true
                        mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                        cacheMode = WebSettings.LOAD_DEFAULT
                        // Compliant non-webview User-Agent so OpenStreetMap & Carto tile servers accept requests
                        userAgentString = "RouteKeeper-Android/1.0 (+https://routekeeper.app)"
                    }
                    webChromeClient = WebChromeClient()
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            isMapLoaded = true
                            val js = "if (window.initLeafletMap) { window.initLeafletMap(${payload.stopsJson}, ${payload.driverJson}, ${payload.plannedPathJson}, ${payload.trackJson}, ${payload.depotsJson}, ${payload.trafficJson}, ${payload.waitStopsJson}); }"
                            view?.evaluateJavascript(js, null)
                        }

                        override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                            super.onReceivedError(view, request, error)
                        }
                    }

                    // Expose safe JS Interface for stop selection clicks using latest state
                    addJavascriptInterface(object {
                        @android.webkit.JavascriptInterface
                        fun onStopClicked(stopId: String) {
                            mainHandler.post {
                                val target = latestStops.find { it.id == stopId }
                                if (target != null) {
                                    latestOnSelectStop(target)
                                }
                            }
                        }
                    }, "AndroidBridge")

                    loadDataWithBaseURL(
                        "https://routekeeper.app/",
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
                .navigationBarsPadding()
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
        modifier = Modifier.size(40.dp),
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

internal data class LeafletPayload(
    val stopsJson: String,
    val driverJson: String,
    val plannedPathJson: String,
    val trackJson: String,
    val depotsJson: String,
    val trafficJson: String,
    val waitStopsJson: String
)

internal fun buildLeafletJsonPayload(
    stops: List<DeliveryStop>,
    plannedPath: List<Coordinate>,
    trafficSegments: List<TrafficRouteSegment> = emptyList(),
    actualTrack: List<GpsBreadcrumb>,
    activeNavigatingStopId: String?,
    selectedStopId: String? = null,
    startStop: DeliveryStop? = null,
    endStop: DeliveryStop? = null,
    waitStops: List<QuietWaitStop> = emptyList(),
    isRecordingGps: Boolean
): LeafletPayload {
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
            obj.put("isSelected", st.id == selectedStopId)
            obj.put("isRolledOrder", st.isRolledOrder)
            val timeStr = st.timeWindow?.let { "${it.startTime}-${it.endTime}" } ?: ""
            obj.put("timeSlot", timeStr)
            stopsArray.put(obj)
        }
    }

    val depotsObj = JSONObject()
    if (startStop != null && startStop.latitude != null && startStop.longitude != null) {
        val sObj = JSONObject()
        sObj.put("name", startStop.name.ifBlank { "Start Depot" })
        sObj.put("address", startStop.address)
        sObj.put("lat", startStop.latitude)
        sObj.put("lon", startStop.longitude)
        depotsObj.put("start", sObj)
    }
    if (endStop != null && endStop.latitude != null && endStop.longitude != null) {
        val eObj = JSONObject()
        eObj.put("name", endStop.name.ifBlank { "Return Depot" })
        eObj.put("address", endStop.address)
        eObj.put("lat", endStop.latitude)
        eObj.put("lon", endStop.longitude)
        depotsObj.put("end", eObj)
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
        val firstCoord = startStop?.takeIf { it.latitude != null && it.longitude != null }
            ?: stops.firstOrNull { it.latitude != null && it.longitude != null }
        if (firstCoord != null) {
            driverObj.put("lat", firstCoord.latitude)
            driverObj.put("lon", firstCoord.longitude)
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
        if (startStop?.latitude != null && startStop.longitude != null) {
            pathArray.put(JSONArray().apply {
                put(startStop.latitude)
                put(startStop.longitude)
            })
        }
        stops.filter { it.latitude != null && it.longitude != null }.forEach { st ->
            pathArray.put(JSONArray().apply {
                put(st.latitude!!)
                put(st.longitude!!)
            })
        }
        if (endStop?.latitude != null && endStop.longitude != null) {
            pathArray.put(JSONArray().apply {
                put(endStop.latitude)
                put(endStop.longitude)
            })
        }
    }

    val trafficArray = JSONArray()
    trafficSegments.forEach { seg ->
        val obj = JSONObject()
        obj.put("sLat", seg.startLat)
        obj.put("sLon", seg.startLon)
        obj.put("eLat", seg.endLat)
        obj.put("eLon", seg.endLon)
        obj.put(
            "color",
            when (seg.trafficLevel) {
                TrafficLevel.CLEAR -> "#16A34A"
                TrafficLevel.MODERATE -> "#F59E0B"
                TrafficLevel.BUSY -> "#EF4444"
                TrafficLevel.SEVERE -> "#8B0000"
            }
        )
        trafficArray.put(obj)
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

    val waitStopsArray = JSONArray()
    waitStops.forEachIndexed { idx, w ->
        val obj = JSONObject()
        obj.put("id", w.id)
        obj.put("name", w.name)
        obj.put("address", w.address)
        obj.put("lat", w.latitude)
        obj.put("lon", w.longitude)
        obj.put("timeLabel", "${w.suggestedArrivalTime}-${w.departureTime}")
        obj.put("durationMin", w.waitDurationMinutes)
        obj.put("reason", w.reason)
        obj.put("badge", "L${idx + 1}")
        waitStopsArray.put(obj)
    }

    return LeafletPayload(
        stopsJson = stopsArray.toString(),
        driverJson = driverObj.toString(),
        plannedPathJson = pathArray.toString(),
        trackJson = trackArray.toString(),
        depotsJson = depotsObj.toString(),
        trafficJson = trafficArray.toString(),
        waitStopsJson = waitStopsArray.toString()
    )
}

internal fun buildLeafletHtmlTemplate(
    isDark: Boolean,
    inlineLeafletCss: String = "",
    inlineLeafletJs: String = ""
): String {
    val bgColor = if (isDark) "#111827" else "#F8FAFC"
    val popupBg = if (isDark) "#1F2937" else "#FFFFFF"
    val popupText = if (isDark) "#F9FAFB" else "#111827"
    val popupMuted = if (isDark) "#9CA3AF" else "#4B5563"

    val cssBlock = if (inlineLeafletCss.isNotBlank()) {
        "<style>\n$inlineLeafletCss\n</style>"
    } else {
        """<link rel="stylesheet" href="https://unpkg.com/leaflet@1.9.4/dist/leaflet.css" />"""
    }

    val jsBlock = if (inlineLeafletJs.isNotBlank()) {
        "<script>\n$inlineLeafletJs\n</script>"
    } else {
        """<script src="https://unpkg.com/leaflet@1.9.4/dist/leaflet.js"></script>"""
    }

    val fallbackCartoUrl = if (isDark) {
        "https://{s}.basemaps.cartocdn.com/dark_all/{z}/{x}/{y}{r}.png"
    } else {
        "https://{s}.basemaps.cartocdn.com/rastertiles/voyager/{z}/{x}/{y}{r}.png"
    }

    return """
<!DOCTYPE html>
<html>
<head>
    <meta charset="utf-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
    $cssBlock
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
        .stop-rolled {
            background: linear-gradient(135deg, #B45309, #F59E0B);
            border-color: #FEF3C7;
        }
        .stop-delivered {
            background: linear-gradient(135deg, #059669, #10B981);
        }
        .stop-navigating {
            background: linear-gradient(135deg, #1D4ED8, #3B82F6);
            border-color: #93C5FD;
            animation: pulse-nav 1.6s infinite;
        }
        .stop-selected {
            box-shadow: 0 0 0 4px rgba(245, 158, 11, 0.55), 0 3px 8px rgba(0,0,0,0.6);
            transform: scale(1.16);
        }
        .depot-pin {
            display: flex;
            align-items: center;
            justify-content: center;
            border-radius: 8px;
            color: #ffffff;
            font-weight: 900;
            font-size: 11px;
            width: 28px;
            height: 28px;
            border: 2px solid #ffffff;
            box-shadow: 0 3px 8px rgba(0,0,0,0.5);
        }
        .depot-start {
            background: linear-gradient(135deg, #0F766E, #14B8A6);
        }
        .depot-end {
            background: linear-gradient(135deg, #4338CA, #6366F1);
        }
        .layby-pin {
            display: flex;
            align-items: center;
            justify-content: center;
            border-radius: 8px;
            background: linear-gradient(135deg, #B45309, #D97706);
            color: #ffffff;
            font-weight: 900;
            font-size: 11px;
            width: 26px;
            height: 26px;
            border: 2px solid #FEF3C7;
            box-shadow: 0 3px 8px rgba(0,0,0,0.45);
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
            margin-right: 4px;
        }
        .popup-rolled {
            display: inline-block;
            font-size: 10px;
            font-weight: 800;
            padding: 2px 7px;
            border-radius: 6px;
            background: #FEF3C7;
            color: #92400E;
        }
    </style>
</head>
<body>
    <div id="map"></div>

    $jsBlock

    <script>
        var map = null;
        var baseTileLayer = null;
        var tileErrorCount = 0;
        var usingFallbackTiles = false;
        var markersGroup = null;
        var depotGroup = null;
        var laybyGroup = null;
        var plannedPolyline = null;
        var trafficGroup = null;
        var trackGroup = null;
        var driverMarker = null;
        var routeBounds = null;
        var hasAutoFitted = false;

        function attachTileLayerWithFailover() {
            if (!map) return;
            if (baseTileLayer) {
                map.removeLayer(baseTileLayer);
            }
            var osmLayer = L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
                maxZoom: 19,
                crossOrigin: true,
                attribution: '&copy; OpenStreetMap'
            });
            osmLayer.on('tileerror', function() {
                tileErrorCount++;
                if (!usingFallbackTiles && tileErrorCount >= 2) {
                    usingFallbackTiles = true;
                    map.removeLayer(osmLayer);
                    baseTileLayer = L.tileLayer('$fallbackCartoUrl', {
                        maxZoom: 19,
                        subdomains: 'abcd',
                        crossOrigin: true,
                        attribution: '&copy; OpenStreetMap &copy; CARTO'
                    }).addTo(map);
                }
            });
            baseTileLayer = osmLayer.addTo(map);
        }

        function initLeafletMap(stops, driver, plannedPath, track, depots, trafficSegs, waitStops) {
            if (typeof L === 'undefined') {
                setTimeout(function() { initLeafletMap(stops, driver, plannedPath, track, depots, trafficSegs, waitStops); }, 150);
                return;
            }

            if (!map) {
                map = L.map('map', {
                    zoomControl: false,
                    attributionControl: false
                });

                attachTileLayerWithFailover();

                trafficGroup = L.layerGroup().addTo(map);
                depotGroup = L.layerGroup().addTo(map);
                laybyGroup = L.layerGroup().addTo(map);
                markersGroup = L.layerGroup().addTo(map);
                trackGroup = L.layerGroup().addTo(map);

                L.control.attribution({ position: 'bottomleft', prefix: 'Leaflet · OpenStreetMap' }).addTo(map);

                if (typeof ResizeObserver !== 'undefined') {
                    var ro = new ResizeObserver(function() {
                        if (map) {
                            map.invalidateSize(true);
                        }
                    });
                    ro.observe(document.getElementById('map'));
                }
            }

            updateMapData(stops, driver, plannedPath, track, depots, trafficSegs, waitStops);

            setTimeout(function() {
                if (map) {
                    map.invalidateSize(true);
                    if (routeBounds && routeBounds.isValid()) {
                        map.fitBounds(routeBounds, { padding: [35, 35], maxZoom: 16 });
                    }
                }
            }, 150);
            setTimeout(function() {
                if (map) { map.invalidateSize(true); }
            }, 550);
        }

        function updateMapData(stops, driver, plannedPath, track, depots, trafficSegs, waitStops) {
            if (!map || typeof L === 'undefined') return;

            var allLatLngs = [];

            // 1. Render Start / End Depot Markers
            if (depotGroup) depotGroup.clearLayers();
            if (depots) {
                if (depots.start && depots.start.lat && depots.start.lon) {
                    var sPt = L.latLng(depots.start.lat, depots.start.lon);
                    allLatLngs.push(sPt);
                    var sIcon = L.divIcon({
                        className: 'depot-pin-wrapper',
                        html: '<div class="depot-pin depot-start">S</div>',
                        iconSize: [28, 28],
                        iconAnchor: [14, 14]
                    });
                    var sMarker = L.marker(sPt, { icon: sIcon, zIndexOffset: 300 });
                    sMarker.bindPopup('<div class="popup-card"><div class="popup-title">Start: ' + (depots.start.name || 'Depot') + '</div><div class="popup-addr">' + (depots.start.address || '') + '</div></div>');
                    depotGroup.addLayer(sMarker);
                }
                if (depots.end && depots.end.lat && depots.end.lon) {
                    var ePt = L.latLng(depots.end.lat, depots.end.lon);
                    allLatLngs.push(ePt);
                    var eIcon = L.divIcon({
                        className: 'depot-pin-wrapper',
                        html: '<div class="depot-pin depot-end">E</div>',
                        iconSize: [28, 28],
                        iconAnchor: [14, 14]
                    });
                    var eMarker = L.marker(ePt, { icon: eIcon, zIndexOffset: 300 });
                    eMarker.bindPopup('<div class="popup-card"><div class="popup-title">End: ' + (depots.end.name || 'Return') + '</div><div class="popup-addr">' + (depots.end.address || '') + '</div></div>');
                    depotGroup.addLayer(eMarker);
                }
            }

            // 1b. Render Quiet Layby / Rest Break Markers
            if (laybyGroup) laybyGroup.clearLayers();
            if (waitStops && waitStops.length > 0) {
                waitStops.forEach(function(w) {
                    if (w.lat && w.lon) {
                        var wPt = L.latLng(w.lat, w.lon);
                        allLatLngs.push(wPt);
                        var wIcon = L.divIcon({
                            className: 'layby-pin-wrapper',
                            html: '<div class="layby-pin">☕</div>',
                            iconSize: [26, 26],
                            iconAnchor: [13, 13]
                        });
                        var wMarker = L.marker(wPt, { icon: wIcon, zIndexOffset: 350 });
                        wMarker.bindPopup(
                            '<div class="popup-card">' +
                            '<div class="popup-title" style="color:#D97706;">☕ ' + (w.name || 'Quiet Layby') + '</div>' +
                            '<div class="popup-addr">' + (w.address || '') + '<br/>' + (w.reason || '') + '</div>' +
                            '<span class="popup-rolled">' + (w.timeLabel || '') + ' (' + (w.durationMin || 15) + ' min)</span>' +
                            '</div>'
                        );
                        laybyGroup.addLayer(wMarker);
                    }
                });
            }

            // 2. Render Planned Road Route or Traffic-Colored Road Segments
            if (plannedPolyline) {
                map.removeLayer(plannedPolyline);
                plannedPolyline = null;
            }
            if (trafficGroup) trafficGroup.clearLayers();

            if (trafficSegs && trafficSegs.length > 0) {
                var runPoints = [];
                var runColor = null;
                function flushTrafficRun() {
                    if (runPoints.length >= 2 && runColor) {
                        trafficGroup.addLayer(L.polyline(runPoints, {
                            color: runColor,
                            weight: 5,
                            opacity: 1.0,
                            lineCap: 'round',
                            lineJoin: 'round',
                            smoothFactor: 1.0
                        }));
                    }
                }
                trafficSegs.forEach(function(seg) {
                    var p1 = L.latLng(seg.sLat, seg.sLon);
                    var p2 = L.latLng(seg.eLat, seg.eLon);
                    allLatLngs.push(p1);
                    allLatLngs.push(p2);
                    var segColor = seg.color || '#16A34A';
                    var isContiguous = false;
                    if (runPoints.length > 0) {
                        var lastPt = runPoints[runPoints.length - 1];
                        isContiguous = Math.abs(lastPt.lat - p1.lat) <= 1e-5 && Math.abs(lastPt.lng - p1.lng) <= 1e-5;
                    }
                    if (runColor === segColor && isContiguous) {
                        runPoints.push(p2);
                    } else {
                        flushTrafficRun();
                        runColor = segColor;
                        runPoints = [p1, p2];
                    }
                });
                flushTrafficRun();
            } else if (plannedPath && plannedPath.length >= 2) {
                var polyPoints = [];
                plannedPath.forEach(function(p) {
                    var pt = L.latLng(p[0], p[1]);
                    polyPoints.push(pt);
                    allLatLngs.push(pt);
                });
                plannedPolyline = L.polyline(polyPoints, {
                    color: '#2563EB',
                    weight: 4.5,
                    opacity: 0.92,
                    lineCap: 'round',
                    lineJoin: 'round',
                    smoothFactor: 1.0
                }).addTo(map);
            }

            // 3. Render Actual Driven GPS Track (colored by speed)
            if (trackGroup) trackGroup.clearLayers();
            if (track && track.length >= 2) {
                var trackPoints = [];
                var trackColor = null;
                function flushTrackRun() {
                    if (trackPoints.length >= 2 && trackColor) {
                        trackGroup.addLayer(L.polyline(trackPoints, {
                            color: trackColor,
                            weight: 5,
                            opacity: 1.0,
                            lineCap: 'round',
                            lineJoin: 'round',
                            smoothFactor: 1.0
                        }));
                    }
                }
                for (var i = 0; i < track.length - 1; i++) {
                    var a = track[i];
                    var b = track[i+1];
                    var segSpeed = Math.max(a.speed || 0, b.speed || 0);
                    var segLimit = Math.max(a.limit || 30, b.limit || 30);
                    var segColor = '#10B981';
                    if (a.speeding || b.speeding || segSpeed > segLimit) {
                        segColor = '#EF4444';
                    } else if (segSpeed >= segLimit * 0.85) {
                        segColor = '#F59E0B';
                    }
                    if (trackColor === segColor && trackPoints.length > 0) {
                        trackPoints.push([b.lat, b.lon]);
                    } else {
                        flushTrackRun();
                        trackColor = segColor;
                        trackPoints = [[a.lat, a.lon], [b.lat, b.lon]];
                    }
                    allLatLngs.push(L.latLng(a.lat, a.lon));
                }
                flushTrackRun();
                var lastTrackPt = track[track.length - 1];
                allLatLngs.push(L.latLng(lastTrackPt.lat, lastTrackPt.lon));
            }

            // 4. Render Delivery Stop Markers
            if (markersGroup) markersGroup.clearLayers();
            var selectedStopLatLng = null;
            if (stops && stops.length > 0) {
                stops.forEach(function(s) {
                    if (s.lat && s.lon) {
                        var latLng = L.latLng(s.lat, s.lon);
                        allLatLngs.push(latLng);
                        if (s.isSelected) {
                            selectedStopLatLng = latLng;
                        }

                        var pinClass = s.delivered
                            ? 'stop-delivered'
                            : (s.isNavigating ? 'stop-navigating' : (s.isRolledOrder ? 'stop-rolled' : 'stop-pending'));
                        if (s.isSelected) {
                            pinClass += ' stop-selected';
                        }
                        var badgeText = s.delivered ? '✓' : (s.dropNum ? s.dropNum : s.stopNum);

                        var icon = L.divIcon({
                            className: 'custom-pin-wrapper',
                            html: '<div class="stop-pin ' + pinClass + '" style="width: 26px; height: 26px;">' + badgeText + '</div>',
                            iconSize: [26, 26],
                            iconAnchor: [13, 13]
                        });

                        var marker = L.marker(latLng, { icon: icon, zIndexOffset: s.isSelected ? 700 : 400 });
                        var popupContent = '<div class="popup-card">' +
                            '<div class="popup-title">#' + s.stopNum + ' ' + (s.name || 'Customer') + (s.dropNum ? ' (Drop #' + s.dropNum + ')' : '') + '</div>' +
                            '<div class="popup-addr">' + (s.address || '') + '</div>' +
                            (s.isRolledOrder ? '<span class="popup-rolled">ROLLED ORDER</span>' : '') +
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

            // 5. Render Live Driver Location Van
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

            // 6. Fit bounds on first load or when focus shifts to selected stop
            if (allLatLngs.length > 0) {
                routeBounds = L.latLngBounds(allLatLngs);
                if (selectedStopLatLng) {
                    map.setView(selectedStopLatLng, Math.max(map.getZoom() || 15, 15));
                } else if (!hasAutoFitted && routeBounds.isValid()) {
                    hasAutoFitted = true;
                    map.fitBounds(routeBounds, { padding: [35, 35], maxZoom: 16 });
                }
            } else if (!hasAutoFitted) {
                hasAutoFitted = true;
                map.setView([51.5074, -0.1278], 12);
            }
        }

        function fitAllRouteBounds() {
            if (map && routeBounds && routeBounds.isValid()) {
                map.invalidateSize(true);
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

        window.addEventListener('resize', function() {
            if (map) map.invalidateSize(true);
        });
    </script>
</body>
</html>
    """.trimIndent()
}
