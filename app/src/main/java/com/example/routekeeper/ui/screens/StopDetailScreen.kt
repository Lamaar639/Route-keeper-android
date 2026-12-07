package com.example.routekeeper.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.model.GeocodeStatus
import com.example.routekeeper.data.model.RoutingMode
import com.example.routekeeper.ui.components.StopLocationMapCard
import com.example.routekeeper.ui.components.UniformCard
import com.example.routekeeper.ui.components.UniformCleanSubHeader
import com.example.routekeeper.ui.components.UniformStatusPill
import com.example.routekeeper.ui.theme.RouteTheme
import com.example.routekeeper.ui.util.rememberRouteHapticController
import com.example.routekeeper.ui.viewmodel.RouteViewModel

@Composable
fun StopDetailScreen(
    stop: DeliveryStop,
    viewModel: RouteViewModel,
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val draft by viewModel.activeDraft.collectAsState()
    val isBatterySaverActive by viewModel.isBatterySaverActive.collectAsState()
    val liveStop = draft?.stops?.find { it.id == stop.id } ?: stop
    val colors = RouteTheme.colors
    val haptics = rememberRouteHapticController()

    var isEditingAddress by remember { mutableStateOf(false) }
    var editedAddressText by remember(liveStop.address) { mutableStateOf(liveStop.address) }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        val granted = perms[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            viewModel.startNavigationTrackingForStop(liveStop)
        }
        viewModel.launchExternalNavigation(context, liveStop)
    }

    fun navigateWithAutoGps() {
        if (viewModel.hasLocationPermission()) {
            viewModel.startNavigationTrackingForStop(liveStop)
            viewModel.launchExternalNavigation(context, liveStop)
        } else {
            val permsToRequest = buildList {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }.toTypedArray()
            locationPermissionLauncher.launch(permsToRequest)
        }
    }

    val routeOrder = draft?.stops?.indexOfFirst { it.id == liveStop.id }?.takeIf { it >= 0 }?.plus(1)
    val origDrop = liveStop.dropNumber ?: liveStop.sourceSequence.takeIf { it > 0 }?.toString()
    val paperworkLine = buildList {
        if (!origDrop.isNullOrBlank()) add("Paperwork Drop #$origDrop")
        if (!liveStop.orderId.isNullOrBlank()) add("Order #${liveStop.orderId}")
    }.joinToString(" · ").ifEmpty { "Delivery Package" }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvasBg)
            .testTag("stop_detail_screen"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Clean SubHeader (matches Screenshot 5)
        item {
            UniformCleanSubHeader(
                title = if (routeOrder != null) "Route Stop #$routeOrder" else "Stop ${origDrop ?: liveStop.sourceSequence}",
                subtitle = paperworkLine,
                onNavigateBack = onNavigateBack
            )
        }

        // Delivery Location Map with Single Floating Locate / Navigate Pill
        item {
            StopLocationMapCard(
                stop = liveStop,
                allStops = draft?.stops ?: listOf(liveStop),
                plannedPath = draft?.path ?: emptyList(),
                trafficSegments = draft?.trafficSegments ?: emptyList(),
                routingMode = draft?.routingMode ?: RoutingMode.NOT_PLANNED,
                lowDetailMap = isBatterySaverActive,
                onRetryLocate = { viewModel.updateStopAddress(liveStop.id, liveStop.address) },
                onNavigateStop = { navigateWithAutoGps() }
            )
        }

        // Consolidated Customer & Delivery Card (matches Screenshot 5)
        item {
            UniformCard(
                cornerRadius = 18.dp,
                contentPadding = PaddingValues(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Header: Customer Name + PENDING/DELIVERED Pill + Optional Rolled Order Pill
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = liveStop.name,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp)
                        )
                        UniformStatusPill(
                            text = if (liveStop.delivered) "DELIVERED" else "PENDING",
                            containerColor = if (liveStop.delivered) colors.deliveredBg else colors.accent,
                            contentColor = if (liveStop.delivered) colors.deliveredAccent else colors.onAccent
                        )
                    }

                    if (liveStop.isRolledOrder) {
                        UniformStatusPill(
                            text = "ROLLED ORDER (ADDED DELIVERY)",
                            containerColor = colors.warningBg,
                            contentColor = colors.warningText,
                            borderColor = colors.warningAccent,
                            leadingIcon = Icons.Default.Replay,
                            modifier = Modifier.testTag("stop_detail_rolled_order_badge")
                        )
                    }

                    // Phone + Call Customer + Navigate Pills Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val hasCallablePhone = liveStop.phone.isNotBlank() && liveStop.phone != "N/A"
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Phone,
                                contentDescription = null,
                                tint = colors.textMuted,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = liveStop.phone.ifBlank { "No phone" },
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                if (hasCallablePhone) {
                                    runCatching {
                                        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${liveStop.phone}"))
                                        context.startActivity(intent)
                                    }
                                }
                            },
                            enabled = hasCallablePhone,
                            shape = CircleShape,
                            border = BorderStroke(1.2.dp, if (hasCallablePhone) colors.brandPrimary else colors.borderSubtle),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                        ) {
                            Text(
                                text = "Call Customer",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (hasCallablePhone) colors.brandPrimary else colors.textMuted
                            )
                        }

                        Button(
                            onClick = { navigateWithAutoGps() },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.navAccent,
                                contentColor = colors.onDelivered
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 44.dp)
                                .testTag("stop_detail_navigate_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Navigation,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Navigate", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    HorizontalDivider(color = colors.borderSubtle)

                    // Delivery Address Row with Inline Edit
                    if (isEditingAddress) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = editedAddressText,
                                onValueChange = { editedAddressText = it },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        viewModel.updateStopAddress(liveStop.id, editedAddressText)
                                        isEditingAddress = false
                                    },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.brandPrimary,
                                        contentColor = colors.onBrandPrimary
                                    ),
                                    modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                                ) {
                                    Text("Save & Pin", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                                }
                                OutlinedButton(
                                    onClick = { isEditingAddress = false },
                                    shape = CircleShape,
                                    modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                                ) {
                                    Text("Cancel", color = colors.textPrimary, fontSize = 12.5.sp)
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.LocationOn,
                                contentDescription = null,
                                tint = colors.textMuted,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = liveStop.address,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary
                                )
                                if (liveStop.geocodeStatus == GeocodeStatus.NOT_FOUND && liveStop.latitude == null) {
                                    Text(
                                        text = liveStop.geocodeError ?: "Pin unverified — tap Edit",
                                        fontSize = 11.5.sp,
                                        color = colors.dangerText
                                    )
                                }
                            }
                            IconButton(
                                onClick = { isEditingAddress = true },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = "Edit Address",
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    // Time Slot + ETA Pill
                    val timeLabel = liveStop.timeWindow?.let { win ->
                        "${win.label ?: "${win.startTime} - ${win.endTime}"} · ETA ${liveStop.estimatedArrival ?: "--:--"}"
                    } ?: "ETA ${liveStop.estimatedArrival ?: "09:00"}"

                    Surface(
                        shape = CircleShape,
                        color = colors.cardSurfaceVariant
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AccessTime,
                                contentDescription = null,
                                tint = colors.textMuted,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = timeLabel,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                            if (liveStop.windowStatus == "late") {
                                Text(
                                    text = "· Late",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.warningText
                                )
                            } else if (liveStop.windowStatus == "on-time") {
                                Text(
                                    text = "· On-time",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.deliveredAccent
                                )
                            }
                        }
                    }

                    // Notes & Dwell Surface
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = colors.cardSurfaceVariant
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            val noteBody = liveStop.notes?.takeIf { it.isNotBlank() }
                                ?: if (liveStop.delivered) {
                                    "Completed${liveStop.deliveredAt?.let { " at $it" } ?: ""}"
                                } else {
                                    "No special handover notes"
                                }
                            Text(
                                text = noteBody,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.textPrimary
                            )
                            Text(
                                text = "Service dwell: %.1f min".format(liveStop.serviceTimeMinutes),
                                fontSize = 11.5.sp,
                                color = colors.textMuted
                            )
                        }
                    }

                    // Bottom Full-Width Emerald CTA
                    Button(
                        onClick = {
                            haptics.onMarkDoneClick(liveStop.delivered)
                            viewModel.markStopDelivered(liveStop.id)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("stop_detail_complete_button"),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (liveStop.delivered) colors.deliveredBg else colors.deliveredAccent,
                            contentColor = if (liveStop.delivered) colors.deliveredAccent else colors.onDelivered
                        ),
                        border = if (liveStop.delivered) BorderStroke(1.2.dp, colors.deliveredAccent) else null
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (liveStop.delivered) "Done ✓ (Tap to Reopen)" else "Mark as Delivered",
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                    }
                }
            }
        }
    }
}
