package com.example.routekeeper.ui.components

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.service.RoutingService
import com.example.routekeeper.ui.theme.RouteTheme
import kotlinx.coroutines.launch

/**
 * Interactive Dialog to add a delivery stop to a route manually or extra rolled orders
 * Supports:
 * - Address typing with automatic geocoding
 * - Tap-on-map Leaflet pin picker with reverse geocoding
 * - Delivery timeslot selection (presets + custom)
 * - Rolled Order toggle for failed stops from earlier drivers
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

    // Map pin state
    var isMapPickerOpen by remember { mutableStateOf(false) }
    var pinnedLat by remember { mutableStateOf<Double?>(null) }
    var pinnedLon by remember { mutableStateOf<Double?>(null) }
    var isReverseGeocoding by remember { mutableStateOf(false) }

    // Timeslot state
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
                .fillMaxWidth(0.95f)
                .heightIn(max = 700.dp)
                .clip(RoundedCornerShape(20.dp))
                .testTag("add_delivery_dialog"),
            color = colors.cardSurface,
            tonalElevation = 6.dp,
            border = BorderStroke(1.dp, colors.borderSubtle)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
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
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(if (isRolledOrder) Color(0xFFF59E0B).copy(alpha = 0.2f) else colors.brandPrimary.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isRolledOrder) Icons.Default.Replay else Icons.Default.AddLocationAlt,
                                contentDescription = null,
                                tint = if (isRolledOrder) Color(0xFFD97706) else colors.brandPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = if (isRolledOrder) "Add Rolled Order" else "Add Delivery Stop",
                                style = MaterialTheme.typography.titleMedium,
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
                        modifier = Modifier.size(36.dp).testTag("add_delivery_close_button")
                    ) {
                        Icon(imageVector = Icons.Default.Close, contentDescription = "Close", tint = colors.textMuted)
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Scrollable Form
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Rolled Order Toggle Card
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isRolledOrder) Color(0xFFFEF3C7) else colors.canvasBg
                        ),
                        border = BorderStroke(
                            1.dp,
                            if (isRolledOrder) Color(0xFFF59E0B) else colors.borderSubtle
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.LocalShipping,
                                    contentDescription = null,
                                    tint = if (isRolledOrder) Color(0xFFB45309) else colors.textMuted,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = "Mark as Rolled Order",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        color = if (isRolledOrder) Color(0xFF92400E) else colors.textPrimary
                                    )
                                    Text(
                                        text = "Failed drop carried over from earlier driver; planned into route with 'Rolled Order' badge",
                                        fontSize = 11.sp,
                                        color = if (isRolledOrder) Color(0xFFB45309) else colors.textMuted,
                                        lineHeight = 14.sp
                                    )
                                }
                            }

                            Switch(
                                checked = isRolledOrder,
                                onCheckedChange = { isRolledOrder = it },
                                modifier = Modifier.testTag("add_delivery_rolled_switch"),
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = Color(0xFFD97706)
                                )
                            )
                        }
                    }

                    // Customer / Stop Name
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        modifier = Modifier.fillMaxWidth().testTag("add_delivery_name_input"),
                        label = { Text("Customer or Stop Name (Optional)") },
                        placeholder = { Text(if (isRolledOrder) "e.g. Rolled Customer" else "e.g. Sarah Jenkins") },
                        leadingIcon = {
                            Icon(Icons.Default.Person, contentDescription = null, tint = colors.brandPrimary, modifier = Modifier.size(18.dp))
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.brandPrimary,
                            unfocusedBorderColor = colors.borderSubtle
                        )
                    )

                    // Address / Postcode Input + Map Pin Trigger
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = address,
                            onValueChange = {
                                address = it
                                // Reset pinned lat/lon if user manually modifies address
                                if (pinnedLat != null) {
                                    pinnedLat = null
                                    pinnedLon = null
                                }
                            },
                            modifier = Modifier.fillMaxWidth().testTag("add_delivery_address_input"),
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
                            shape = RoundedCornerShape(10.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = colors.brandPrimary,
                                unfocusedBorderColor = colors.borderSubtle
                            )
                        )

                        // Map Pin Drop Trigger Button
                        OutlinedButton(
                            onClick = { isMapPickerOpen = !isMapPickerOpen },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                                .testTag("add_delivery_map_pick_button"),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, if (pinnedLat != null) colors.deliveredAccent else colors.borderSubtle),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (pinnedLat != null) colors.deliveredAccent.copy(alpha = 0.1f) else colors.canvasBg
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

                        // Embedded Interactive Map Picker
                        AnimatedVisibility(visible = isMapPickerOpen) {
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(220.dp)
                                    .padding(vertical = 4.dp),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.5.dp, colors.brandPrimary)
                            ) {
                                Box(modifier = Modifier.fillMaxSize()) {
                                    InteractiveMapPinPicker(
                                        initialLat = pinnedLat ?: 51.5074,
                                        initialLon = pinnedLon ?: -0.1278,
                                        onPinPlaced = { lat, lon ->
                                            pinnedLat = lat
                                            pinnedLon = lon
                                            // Reverse geocode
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

                                    // Floating Instruction Badge
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopCenter)
                                            .padding(8.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(colors.cardSurface.copy(alpha = 0.92f))
                                            .padding(horizontal = 10.dp, vertical = 4.dp)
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

                    // Timeslot Section
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.AccessTime, contentDescription = null, tint = colors.brandPrimary, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "DELIVERY TIMESLOT (BOOKED WINDOW)",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.textMuted
                            )
                        }

                        // Presets Row
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            timePresets.forEach { (label, _) ->
                                val selected = selectedPresetLabel == label
                                FilterChip(
                                    selected = selected,
                                    onClick = { selectedPresetLabel = label },
                                    label = { Text(label, fontSize = 11.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal) },
                                    modifier = Modifier.height(34.dp).testTag("timeslot_chip_${label.replace(" ", "_").replace(":", "_").replace("-", "_")}"),
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = colors.brandPrimary,
                                        selectedLabelColor = Color.White
                                    )
                                )
                            }
                        }

                        // Custom Start / End Time fields if "Custom"
                        if (selectedPresetLabel == "Custom") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedTextField(
                                    value = customStartTime,
                                    onValueChange = { customStartTime = it },
                                    modifier = Modifier.weight(1f).testTag("custom_timeslot_start_input"),
                                    label = { Text("Slot Start (HH:MM)") },
                                    placeholder = { Text("09:00") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(8.dp)
                                )
                                OutlinedTextField(
                                    value = customEndTime,
                                    onValueChange = { customEndTime = it },
                                    modifier = Modifier.weight(1f).testTag("custom_timeslot_end_input"),
                                    label = { Text("Slot End (HH:MM)") },
                                    placeholder = { Text("10:00") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(8.dp)
                                )
                            }
                        }
                    }

                    // Optional Notes & Phone
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = phone,
                            onValueChange = { phone = it },
                            modifier = Modifier.weight(1f).testTag("add_delivery_phone_input"),
                            label = { Text("Phone (Optional)") },
                            placeholder = { Text("07123 456789") },
                            leadingIcon = {
                                Icon(Icons.Default.Phone, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(16.dp))
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(8.dp)
                        )
                        OutlinedTextField(
                            value = notes,
                            onValueChange = { notes = it },
                            modifier = Modifier.weight(1.3f).testTag("add_delivery_notes_input"),
                            label = { Text("Notes (Optional)") },
                            placeholder = { Text("Gate code / Porch") },
                            leadingIcon = {
                                Icon(Icons.Default.Notes, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(16.dp))
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(8.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                // Bottom Action Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f).height(48.dp).testTag("add_delivery_cancel_button"),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, colors.borderSubtle)
                    ) {
                        Text("Cancel", color = colors.textMuted)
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
                        modifier = Modifier.weight(1.4f).height(48.dp).testTag("add_delivery_confirm_button"),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isRolledOrder) Color(0xFFD97706) else colors.brandPrimary,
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
    onPinPlaced: (lat: Double, lon: Double) -> Unit
) {
    val context = LocalContext.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    val bridge = remember {
        object {
            @JavascriptInterface
            fun onPinDropped(lat: Double, lon: Double) {
                onPinPlaced(lat, lon)
            }
        }
    }

    val htmlContent = remember(initialLat, initialLon) {
        """
        <!DOCTYPE html>
        <html>
        <head>
            <meta charset="utf-8" />
            <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
            <link rel="stylesheet" href="file:///android_asset/leaflet/leaflet.css" onerror="this.onerror=null;this.href='https://unpkg.com/leaflet@1.9.4/dist/leaflet.css';" />
            <script src="file:///android_asset/leaflet/leaflet.js" onerror="this.onerror=null;this.src='https://unpkg.com/leaflet@1.9.4/dist/leaflet.js';"></script>
            <style>
                html, body, #map { margin: 0; padding: 0; width: 100%; height: 100%; background: #0f172a; }
                .pin-pulse {
                    width: 28px; height: 28px; background: #ef4444; border-radius: 50%;
                    border: 3px solid #ffffff; box-shadow: 0 0 12px rgba(239,68,68,0.9);
                    display: flex; align-items: center; justify-content: center;
                    color: white; font-size: 14px; font-weight: bold;
                }
            </style>
        </head>
        <body>
            <div id="map"></div>
            <script>
                var map = L.map('map', { zoomControl: false }).setView([$initialLat, $initialLon], 14);
                L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
                    maxZoom: 19,
                    attribution: '&copy; OpenStreetMap'
                }).addTo(map);

                var activeMarker = null;

                function placePin(lat, lon) {
                    if (activeMarker) {
                        map.removeLayer(activeMarker);
                    }
                    var icon = L.divIcon({
                        className: '',
                        html: '<div class="pin-pulse">📍</div>',
                        iconSize: [28, 28],
                        iconAnchor: [14, 28]
                    });
                    activeMarker = L.marker([lat, lon], { icon: icon }).addTo(map);
                }

                placePin($initialLat, $initialLon);

                map.on('click', function(e) {
                    placePin(e.latlng.lat, e.latlng.lng);
                    if (window.AndroidBridge && window.AndroidBridge.onPinDropped) {
                        window.AndroidBridge.onPinDropped(e.latlng.lat, e.latlng.lng);
                    }
                });

                setTimeout(function() { map.invalidateSize(true); }, 200);
            </script>
        </body>
        </html>
        """.trimIndent()
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.destroy()
            webViewRef = null
        }
    }

    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = true
                    cacheMode = WebSettings.LOAD_DEFAULT
                }
                addJavascriptInterface(bridge, "AndroidBridge")
                webViewClient = WebViewClient()
                loadDataWithBaseURL("file:///android_asset/leaflet/", htmlContent, "text/html", "UTF-8", null)
                webViewRef = this
            }
        },
        modifier = Modifier.fillMaxSize().testTag("map_pin_picker_webview")
    )
}
