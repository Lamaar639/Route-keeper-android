package com.example.routekeeper.ui.components

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.routekeeper.data.service.RoutingService
import com.example.routekeeper.ui.theme.RouteTheme
import kotlinx.coroutines.launch

/**
 * Interactive Dialog to add a delivery stop to a route manually or extra rolled orders.
 */
@Composable
fun AddDeliveryDialog(
    initialIsRolledOrder: Boolean = false,
    existingStopsCount: Int = 0,
    onDismiss: () -> Unit,
    onConfirmAdd: (
        name: String,
        address: String,
        phone: String,
        timeslotStart: String?,
        timeslotEnd: String?,
        notes: String,
        isRolledOrder: Boolean,
        latitude: Double?,
        longitude: Double?
    ) -> Unit
) {
    val colors = RouteTheme.colors
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var name by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var isRolledOrder by remember { mutableStateOf(initialIsRolledOrder) }

    var isMapPickerOpen by remember { mutableStateOf(false) }
    var pinnedLat by remember { mutableStateOf<Double?>(null) }
    var pinnedLon by remember { mutableStateOf<Double?>(null) }
    var isReverseGeocoding by remember { mutableStateOf(false) }

    val timePresets = listOf(
        "Anytime" to (null to null),
        "08:00 - 09:00" to ("08:00" to "09:00"),
        "09:00 - 10:00" to ("09:00" to "10:00"),
        "10:00 - 11:00" to ("10:00" to "11:00"),
        "11:00 - 12:00" to ("11:00" to "12:00"),
        "12:00 - 13:00" to ("12:00" to "13:00"),
        "13:00 - 14:00" to ("13:00" to "14:00"),
        "14:00 - 15:00" to ("14:00" to "15:00"),
        "15:00 - 16:00" to ("15:00" to "16:00"),
        "16:00 - 17:00" to ("16:00" to "17:00"),
        "Custom" to ("" to "")
    )
    var selectedPresetLabel by remember { mutableStateOf("Anytime") }
    var customStartTime by remember { mutableStateOf("09:00") }
    var customEndTime by remember { mutableStateOf("10:00") }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 720.dp)
                .clip(RoundedCornerShape(24.dp))
                .testTag("add_delivery_dialog"),
            color = colors.canvasBg,
            tonalElevation = 8.dp,
            border = BorderStroke(1.dp, colors.borderSubtle)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (isRolledOrder) colors.warningAccent else colors.heroCardBg
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isRolledOrder) Icons.Default.Replay else Icons.Default.AddLocationAlt,
                                contentDescription = null,
                                tint = if (isRolledOrder) Color.White else colors.onHeroPrimary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = if (isRolledOrder) "Add Rolled Order" else "Add Delivery Stop",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary
                            )
                            Text(
                                text = if (isRolledOrder) "Extra delivery from failed earlier driver" else "Stop #${existingStopsCount + 1}",
                                fontSize = 12.sp,
                                color = colors.textMuted
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("add_delivery_close_button")
                    ) {
                        Icon(imageVector = Icons.Default.Close, contentDescription = "Close", tint = colors.textPrimary)
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Scrollable Form
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Rolled Order Toggle Card
                    UniformCard(
                        cornerRadius = 18.dp,
                        containerColor = if (isRolledOrder) colors.warningBg else colors.cardSurface,
                        borderColor = if (isRolledOrder) colors.warningAccent else colors.borderSubtle,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        UniformSwitchRow(
                            label = "Mark as Rolled Order",
                            subtitle = "Failed drop carried over from earlier driver",
                            checked = isRolledOrder,
                            onCheckedChange = { isRolledOrder = it },
                            switchTestTag = "add_delivery_rolled_switch"
                        )
                    }

                    // Customer & Address Card
                    UniformCard(
                        cornerRadius = 18.dp,
                        contentPadding = PaddingValues(14.dp)
                    ) {
                        UniformSectionHeader("CUSTOMER & DESTINATION")
                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("add_delivery_name_input"),
                            label = { Text("Customer or Stop Name (Optional)") },
                            placeholder = { Text(if (isRolledOrder) "e.g. Rolled Customer" else "e.g. Sarah Jenkins") },
                            leadingIcon = {
                                Icon(Icons.Default.Person, contentDescription = null, tint = colors.brandPrimary, modifier = Modifier.size(18.dp))
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = colors.brandPrimary,
                                unfocusedBorderColor = colors.borderSubtle
                            )
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedTextField(
                            value = address,
                            onValueChange = {
                                address = it
                                if (pinnedLat != null) {
                                    pinnedLat = null
                                    pinnedLon = null
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("add_delivery_address_input"),
                            label = { Text("Delivery Address or Postcode *") },
                            placeholder = { Text("e.g. 14 High St, Manchester M1 1AA") },
                            leadingIcon = {
                                Icon(Icons.Default.LocationOn, contentDescription = null, tint = colors.brandPrimary, modifier = Modifier.size(18.dp))
                            },
                            trailingIcon = {
                                if (isReverseGeocoding) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.brandPrimary)
                                } else if (pinnedLat != null) {
                                    Icon(Icons.Default.Check, contentDescription = "Pinned", tint = colors.deliveredAccent, modifier = Modifier.size(18.dp))
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = colors.brandPrimary,
                                unfocusedBorderColor = colors.borderSubtle
                            )
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedButton(
                            onClick = { isMapPickerOpen = !isMapPickerOpen },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .testTag("add_delivery_map_pick_button"),
                            shape = CircleShape,
                            border = BorderStroke(1.dp, if (pinnedLat != null) colors.deliveredAccent else colors.borderSubtle),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (pinnedLat != null) colors.deliveredBg else colors.canvasBg
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Default.Map,
                                contentDescription = null,
                                tint = if (pinnedLat != null) colors.deliveredAccent else colors.brandPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (pinnedLat != null) {
                                    "Pin Set at %.4f, %.4f (Tap to Change)".format(pinnedLat, pinnedLon)
                                } else if (isMapPickerOpen) {
                                    "Hide Map Pin Picker"
                                } else {
                                    "Or Tap on Map to Place Pin"
                                },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (pinnedLat != null) colors.deliveredAccent else colors.brandPrimary
                            )
                        }

                        if (isMapPickerOpen) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(220.dp),
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.5.dp, colors.brandPrimary)
                            ) {
                                Box(modifier = Modifier.fillMaxSize()) {
                                    InteractiveMapPinPicker(
                                        initialLat = pinnedLat ?: 51.5074,
                                        initialLon = pinnedLon ?: -0.1278,
                                        isDarkTheme = colors.isDark,
                                        onPinPlaced = { lat, lon ->
                                            pinnedLat = lat
                                            pinnedLon = lon
                                            coroutineScope.launch {
                                                isReverseGeocoding = true
                                                try {
                                                    val resolved = RoutingService.reverseGeocode(lat, lon, context)
                                                    address = resolved
                                                } finally {
                                                    isReverseGeocoding = false
                                                }
                                            }
                                        }
                                    )

                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopCenter)
                                            .padding(8.dp)
                                            .clip(CircleShape)
                                            .background(colors.cardSurface.copy(alpha = 0.94f))
                                            .padding(horizontal = 12.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = "Tap anywhere on map to drop pin",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = colors.brandPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Timeslot Card
                    UniformCard(
                        cornerRadius = 18.dp,
                        contentPadding = PaddingValues(14.dp)
                    ) {
                        UniformSectionHeader("DELIVERY TIMESLOT (BOOKED WINDOW)")
                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            timePresets.forEach { (label, _) ->
                                UniformPillOption(
                                    label = label,
                                    selected = selectedPresetLabel == label,
                                    onClick = { selectedPresetLabel = label },
                                    modifier = Modifier.testTag(
                                        "timeslot_chip_${label.replace(" ", "_").replace(":", "_").replace("-", "_")}"
                                    )
                                )
                            }
                        }

                        if (selectedPresetLabel == "Custom") {
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedTextField(
                                    value = customStartTime,
                                    onValueChange = { customStartTime = it },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("custom_timeslot_start_input"),
                                    label = { Text("Slot Start (HH:MM)") },
                                    placeholder = { Text("09:00") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = colors.brandPrimary,
                                        unfocusedBorderColor = colors.borderSubtle
                                    )
                                )
                                OutlinedTextField(
                                    value = customEndTime,
                                    onValueChange = { customEndTime = it },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("custom_timeslot_end_input"),
                                    label = { Text("Slot End (HH:MM)") },
                                    placeholder = { Text("10:00") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = colors.brandPrimary,
                                        unfocusedBorderColor = colors.borderSubtle
                                    )
                                )
                            }
                        }
                    }

                    // Optional Notes & Phone Card
                    UniformCard(
                        cornerRadius = 18.dp,
                        contentPadding = PaddingValues(14.dp)
                    ) {
                        UniformSectionHeader("CONTACT & INSTRUCTIONS")
                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedTextField(
                                value = phone,
                                onValueChange = { phone = it },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("add_delivery_phone_input"),
                                label = { Text("Phone (Optional)") },
                                placeholder = { Text("07123 456789") },
                                leadingIcon = {
                                    Icon(Icons.Default.Phone, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(16.dp))
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = colors.brandPrimary,
                                    unfocusedBorderColor = colors.borderSubtle
                                )
                            )
                            OutlinedTextField(
                                value = notes,
                                onValueChange = { notes = it },
                                modifier = Modifier
                                    .weight(1.25f)
                                    .testTag("add_delivery_notes_input"),
                                label = { Text("Notes (Optional)") },
                                placeholder = { Text("Gate code / Porch") },
                                leadingIcon = {
                                    Icon(Icons.Default.Notes, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(16.dp))
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = colors.brandPrimary,
                                    unfocusedBorderColor = colors.borderSubtle
                                )
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Bottom Action Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("add_delivery_cancel_button"),
                        shape = CircleShape,
                        border = BorderStroke(1.dp, colors.borderSubtle),
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = colors.cardSurface)
                    ) {
                        Text("Cancel", color = colors.textMuted, fontWeight = FontWeight.SemiBold)
                    }

                    val canConfirm = address.isNotBlank() || pinnedLat != null
                    Button(
                        onClick = {
                            val (sTime, eTime) = if (selectedPresetLabel == "Custom") {
                                customStartTime.ifBlank { null } to customEndTime.ifBlank { null }
                            } else {
                                val found = timePresets.find { it.first == selectedPresetLabel }
                                found?.second ?: (null to null)
                            }
                            onConfirmAdd(
                                name,
                                address,
                                phone,
                                sTime,
                                eTime,
                                notes,
                                isRolledOrder,
                                pinnedLat,
                                pinnedLon
                            )
                        },
                        enabled = canConfirm,
                        modifier = Modifier
                            .weight(1.45f)
                            .height(50.dp)
                            .testTag("add_delivery_confirm_button"),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isRolledOrder) colors.warningAccent else colors.brandPrimary,
                            contentColor = Color.White
                        )
                    ) {
                        Icon(imageVector = Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isRolledOrder) "Add Rolled Order" else "Add Delivery",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
                }
            }
        }
    }
}

/**
 * Lightweight interactive Leaflet map that lets the driver tap to drop a pin.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun InteractiveMapPinPicker(
    initialLat: Double,
    initialLon: Double,
    isDarkTheme: Boolean = false,
    onPinPlaced: (lat: Double, lon: Double) -> Unit
) {
    val context = LocalContext.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var isMapLoaded by remember { mutableStateOf(false) }
    val latestOnPinPlaced by rememberUpdatedState(onPinPlaced)
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val (leafletCss, leafletJs) = remember {
        val css = runCatching {
            context.assets.open("leaflet/leaflet.css").bufferedReader().use { it.readText() }
        }.getOrDefault("")
        val js = runCatching {
            context.assets.open("leaflet/leaflet.js").bufferedReader().use { it.readText() }
        }.getOrDefault("")
        css to js
    }

    val bridge = remember {
        object {
            @JavascriptInterface
            fun onPinDropped(lat: Double, lon: Double) {
                mainHandler.post {
                    latestOnPinPlaced(lat, lon)
                }
            }
        }
    }

    val bgHex = if (isDarkTheme) "#111827" else "#F8FAFC"
    val fallbackCartoUrl = if (isDarkTheme) {
        "https://{s}.basemaps.cartocdn.com/dark_all/{z}/{x}/{y}{r}.png"
    } else {
        "https://{s}.basemaps.cartocdn.com/rastertiles/voyager/{z}/{x}/{y}{r}.png"
    }

    val cssBlock = if (leafletCss.isNotBlank()) {
        "<style>\n$leafletCss\n</style>"
    } else {
        """<link rel="stylesheet" href="https://unpkg.com/leaflet@1.9.4/dist/leaflet.css" />"""
    }
    val jsBlock = if (leafletJs.isNotBlank()) {
        "<script>\n$leafletJs\n</script>"
    } else {
        """<script src="https://unpkg.com/leaflet@1.9.4/dist/leaflet.js"></script>"""
    }

    val htmlContent = remember(isDarkTheme, leafletCss, leafletJs) {
        """
        <!DOCTYPE html>
        <html>
        <head>
            <meta charset="utf-8" />
            <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
            $cssBlock
            <style>
                html, body {
                    margin: 0; padding: 0; width: 100%; height: 100%; overflow: hidden;
                    background-color: $bgHex;
                }
                #map {
                    position: absolute; top: 0; bottom: 0; left: 0; right: 0;
                    width: 100%; height: 100%;
                    background-color: $bgHex;
                }
                .pin-pulse {
                    width: 24px; height: 24px; background: #EF4444; border-radius: 50%;
                    border: 3px solid #FFFFFF; box-shadow: 0 2px 10px rgba(239,68,68,0.85);
                    display: flex; align-items: center; justify-content: center;
                }
                .pin-dot {
                    width: 8px; height: 8px; background: #FFFFFF; border-radius: 50%;
                }
            </style>
        </head>
        <body>
            <div id="map"></div>
            $jsBlock
            <script>
                var map = null;
                var activeMarker = null;
                var tileErrs = 0;
                var usingFallback = false;

                function placePin(lat, lon) {
                    if (!map || typeof L === 'undefined') return;
                    if (activeMarker) {
                        map.removeLayer(activeMarker);
                    }
                    var icon = L.divIcon({
                        className: 'pin-marker-wrapper',
                        html: '<div class="pin-pulse"><div class="pin-dot"></div></div>',
                        iconSize: [24, 24],
                        iconAnchor: [12, 12]
                    });
                    activeMarker = L.marker([lat, lon], { icon: icon }).addTo(map);
                }

                function initPinPickerMap(lat, lon) {
                    if (typeof L === 'undefined') {
                        setTimeout(function() { initPinPickerMap(lat, lon); }, 150);
                        return;
                    }
                    if (!map) {
                        map = L.map('map', {
                            zoomControl: true,
                            attributionControl: true
                        }).setView([lat, lon], 14);

                        var osmLayer = L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
                            maxZoom: 19,
                            crossOrigin: true,
                            attribution: '&copy; OpenStreetMap'
                        }).addTo(map);

                        osmLayer.on('tileerror', function() {
                            tileErrs++;
                            if (!usingFallback && tileErrs >= 2) {
                                usingFallback = true;
                                map.removeLayer(osmLayer);
                                L.tileLayer('$fallbackCartoUrl', {
                                    maxZoom: 19,
                                    subdomains: 'abcd',
                                    crossOrigin: true,
                                    attribution: '&copy; OpenStreetMap &copy; CARTO'
                                }).addTo(map);
                            }
                        });

                        map.on('click', function(e) {
                            placePin(e.latlng.lat, e.latlng.lng);
                            if (window.AndroidBridge && window.AndroidBridge.onPinDropped) {
                                window.AndroidBridge.onPinDropped(e.latlng.lat, e.latlng.lng);
                            }
                        });

                        if (typeof ResizeObserver !== 'undefined') {
                            new ResizeObserver(function() {
                                if (map) map.invalidateSize(true);
                            }).observe(document.getElementById('map'));
                        }
                    }

                    placePin(lat, lon);
                    setTimeout(function() { if (map) map.invalidateSize(true); }, 150);
                    setTimeout(function() { if (map) map.invalidateSize(true); }, 450);
                }

                window.addEventListener('resize', function() {
                    if (map) map.invalidateSize(true);
                });
            </script>
        </body>
        </html>
        """.trimIndent()
    }

    LaunchedEffect(isMapLoaded, initialLat, initialLon) {
        if (isMapLoaded) {
            webViewRef?.evaluateJavascript("if (window.placePin) { window.placePin($initialLat, $initialLon); }", null)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.destroy()
            webViewRef = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged {
                if (isMapLoaded && it.width > 0 && it.height > 0) {
                    webViewRef?.evaluateJavascript("if (window.map) { window.map.invalidateSize(true); }", null)
                }
            }
    ) {
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    setBackgroundColor(AndroidColor.parseColor(bgHex))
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
                        userAgentString = "RouteKeeper-Android/1.0 (+https://routekeeper.app)"
                    }
                    webChromeClient = WebChromeClient()
                    addJavascriptInterface(bridge, "AndroidBridge")
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            isMapLoaded = true
                            view?.evaluateJavascript(
                                "if (window.initPinPickerMap) { window.initPinPickerMap($initialLat, $initialLon); }",
                                null
                            )
                        }
                    }
                    loadDataWithBaseURL("https://routekeeper.app/", htmlContent, "text/html", "UTF-8", null)
                    webViewRef = this
                }
            },
            update = { wv ->
                webViewRef = wv
            },
            modifier = Modifier
                .fillMaxSize()
                .testTag("map_pin_picker_webview")
        )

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
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Color(0xFF285C4F)
                    )
                    Text(
                        text = "Loading street map...",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isDarkTheme) Color(0xFFE5E7EB) else Color(0xFF374151)
                    )
                }
            }
        }
    }
}
