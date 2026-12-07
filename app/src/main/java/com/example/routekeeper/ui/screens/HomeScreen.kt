package com.example.routekeeper.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.routekeeper.data.service.RoutingService
import com.example.routekeeper.ui.components.AddDeliveryDialog
import com.example.routekeeper.ui.components.UniformCard
import com.example.routekeeper.ui.components.UniformStatusPill
import com.example.routekeeper.ui.theme.RouteTheme
import com.example.routekeeper.ui.util.rememberRouteHapticController
import com.example.routekeeper.ui.viewmodel.RouteViewModel

@Composable
fun HomeScreen(
    viewModel: RouteViewModel,
    onNavigateToRoute: () -> Unit,
    onNavigateToImport: () -> Unit,
    onNavigateToHistory: () -> Unit,
    onSaveRoute: () -> Unit = { viewModel.saveDraftToHistory() }
) {
    val activeDraft by viewModel.activeDraft.collectAsState()
    val savedRoutes by viewModel.savedRoutes.collectAsState()
    val paceStats by viewModel.paceStats.collectAsState()
    val colors = RouteTheme.colors
    val haptics = rememberRouteHapticController()
    var showAddDeliveryModal by remember { mutableStateOf(false) }

    val pdfPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importSharedPdfUri(uri)
        }
    }

    val activeInProgressDraft = activeDraft?.takeIf { draft ->
        draft.stops.any { !it.delivered }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvasBg)
            .testTag("home_screen_scroll"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // App Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "RouteKeeper",
                        style = MaterialTheme.typography.headlineLarge,
                        fontSize = 27.sp,
                        color = colors.brandPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Delivery Route Planner & Stop Tracker",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textMuted
                    )
                }

                IconButton(
                    onClick = {
                        if (activeDraft != null) onNavigateToRoute() else onNavigateToImport()
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(colors.heroCardBg)
                ) {
                    Icon(
                        imageVector = Icons.Default.Navigation,
                        contentDescription = "Open Route",
                        tint = colors.accent,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        // Hero Card: Active Route (matching Home screenshot) OR Start New Route
        item {
            if (activeInProgressDraft != null) {
                val draft = activeInProgressDraft
                val nextStopIndex = draft.stops.indexOfFirst { !it.delivered }
                val nextStop = if (nextStopIndex >= 0) draft.stops[nextStopIndex] else null

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("active_route_card"),
                    shape = RoundedCornerShape(20.dp),
                    color = colors.heroCardBg,
                    shadowElevation = 3.dp
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(colors.heroCardBg, colors.heroCardContainer)
                                )
                            )
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "ACTIVE ROUTE",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.9.sp,
                                color = colors.onHeroPrimary.copy(alpha = 0.9f)
                            )
                            UniformStatusPill(
                                text = "${paceStats.stopsPerHour} stops/hr pace",
                                containerColor = colors.accent,
                                contentColor = colors.onAccent
                            )
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = draft.name,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.onHeroPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${draft.stops.size} Stops · ${RoutingService.formatDistance(draft.distanceMeters)} · Finish ~${paceStats.projectedFinishTime}",
                                fontSize = 13.sp,
                                color = colors.onHeroMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (nextStop != null) {
                            val nextRouteNum = "${nextStopIndex + 1}"
                            val origDrop = nextStop.dropNumber ?: nextStop.sourceSequence.takeIf { it > 0 }?.toString()
                            val paperworkRef = buildList {
                                if (!origDrop.isNullOrBlank()) add("Drop #$origDrop")
                                if (!nextStop.orderId.isNullOrBlank()) add("Order #${nextStop.orderId}")
                            }.joinToString(" · ")
                            val nextEtaText = nextStop.estimatedArrival ?: draft.departureStartTime

                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("active_route_next_stop_panel"),
                                shape = RoundedCornerShape(14.dp),
                                color = Color.Black.copy(alpha = 0.22f),
                                border = BorderStroke(1.dp, colors.onHeroPrimary.copy(alpha = 0.14f))
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "NEXT STOP",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = colors.onHeroPrimary,
                                            letterSpacing = 0.7.sp
                                        )
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            UniformStatusPill(
                                                text = "ETA $nextEtaText",
                                                containerColor = colors.accent,
                                                contentColor = colors.onAccent,
                                                modifier = Modifier.testTag("active_route_next_stop_eta")
                                            )
                                            Surface(
                                                onClick = {
                                                    haptics.onMarkDoneClick(nextStop.delivered)
                                                    viewModel.markStopDelivered(nextStop.id)
                                                },
                                                shape = CircleShape,
                                                color = colors.deliveredAccent,
                                                modifier = Modifier
                                                    .size(32.dp)
                                                    .testTag("home_active_card_mark_done_button")
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        imageVector = Icons.Default.Check,
                                                        contentDescription = "Mark Next Stop Delivered",
                                                        tint = colors.onDelivered,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    Text(
                                        text = buildString {
                                            append("#$nextRouteNum · ${nextStop.name}")
                                            if (nextStop.address.isNotBlank()) append(" · ${nextStop.address}")
                                            if (paperworkRef.isNotBlank()) append("\n$paperworkRef")
                                        },
                                        fontSize = 13.sp,
                                        lineHeight = 18.sp,
                                        color = colors.onHeroMuted,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )

                                    nextStop.timeWindow?.let { win ->
                                        Surface(
                                            shape = CircleShape,
                                            color = colors.onHeroPrimary.copy(alpha = 0.14f),
                                            modifier = Modifier.testTag("home_next_stop_timeslot")
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.AccessTime,
                                                    contentDescription = "Requested timeslot",
                                                    tint = colors.accent,
                                                    modifier = Modifier.size(13.dp)
                                                )
                                                Text(
                                                    text = "Requested ${win.label ?: "${win.startTime} - ${win.endTime}"}",
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = colors.onHeroPrimary
                                                )
                                            }
                                        }
                                    }

                                    LinearProgressIndicator(
                                        progress = { paceStats.percentComplete },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                            .clip(CircleShape),
                                        color = colors.onHeroPrimary,
                                        trackColor = colors.onHeroPrimary.copy(alpha = 0.2f)
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = onNavigateToRoute,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("continue_route_button"),
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.accent,
                                    contentColor = colors.onAccent
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp)
                            ) {
                                Text(
                                    text = "Open Route",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    maxLines = 1
                                )
                            }

                            OutlinedButton(
                                onClick = onSaveRoute,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("home_save_route_button"),
                                shape = CircleShape,
                                border = BorderStroke(1.2.dp, colors.onHeroPrimary.copy(alpha = 0.72f)),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = Color.Transparent,
                                    contentColor = colors.onHeroPrimary
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp)
                            ) {
                                Text(
                                    text = "Save",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            } else {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("start_new_route_card"),
                    shape = RoundedCornerShape(20.dp),
                    color = colors.heroCardBg,
                    shadowElevation = 3.dp
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(colors.heroCardBg, colors.heroCardContainer)
                                )
                            )
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "START A NEW ROUTE",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.9.sp,
                                color = colors.onHeroPrimary.copy(alpha = 0.9f)
                            )
                            UniformStatusPill(
                                text = "Ready",
                                containerColor = colors.accent,
                                contentColor = colors.onAccent
                            )
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "Plan Today's Deliveries",
                                fontSize = 21.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.onHeroPrimary
                            )
                            Text(
                                text = "Upload a PDF route sheet, snap sheet photos, or drop pins manually.",
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                color = colors.onHeroMuted
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = { pdfPickerLauncher.launch(arrayOf("application/pdf")) },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("home_import_new_route_pdf_button"),
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.accent,
                                    contentColor = colors.onAccent
                                ),
                                contentPadding = PaddingValues(horizontal = 10.dp)
                            ) {
                                Icon(imageVector = Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Upload PDF", fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
                            }

                            OutlinedButton(
                                onClick = { viewModel.openCameraCaptureDialog() },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("home_import_route_camera_button"),
                                shape = CircleShape,
                                border = BorderStroke(1.2.dp, colors.onHeroPrimary.copy(alpha = 0.72f)),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onHeroPrimary),
                                contentPadding = PaddingValues(horizontal = 10.dp)
                            ) {
                                Icon(imageVector = Icons.Default.PhotoCamera, contentDescription = null, tint = colors.accent, modifier = Modifier.size(17.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Camera Scan", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }

        // Quick Actions Section (3 crisp tiles matching screenshot)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Quick actions",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    HomeQuickActionTile(
                        title = "Upload\nPDF",
                        icon = Icons.Default.PictureAsPdf,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("action_import_manifest"),
                        onClick = { pdfPickerLauncher.launch(arrayOf("application/pdf")) }
                    )
                    HomeQuickActionTile(
                        title = "Camera\nScan",
                        icon = Icons.Default.PhotoCamera,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("home_quick_camera_scan_button"),
                        onClick = { viewModel.openCameraCaptureDialog() }
                    )
                    HomeQuickActionTile(
                        title = "Add Stop",
                        icon = Icons.Default.AddLocationAlt,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("home_create_custom_route_button"),
                        onClick = {
                            showAddDeliveryModal = true
                        }
                    )
                }
            }
        }

        // Recent Completed Routes Section
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Recent Completed Routes",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(CircleShape)
                        .clickable { onNavigateToHistory() }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Text(
                        text = "See All",
                        fontSize = 12.5.sp,
                        color = colors.brandPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        if (savedRoutes.isEmpty()) {
            item {
                UniformCard(
                    modifier = Modifier.testTag("home_empty_recent_routes_card"),
                    contentPadding = PaddingValues(16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(colors.accentContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.History,
                                contentDescription = null,
                                tint = colors.onAccentContainer,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        Text(
                            text = "Completed and saved routes appear here for quick replay.",
                            fontSize = 13.sp,
                            color = colors.textMuted,
                            lineHeight = 18.sp
                        )
                    }
                }
            }
        } else {
            items(savedRoutes.take(3), key = { it.id }) { route ->
                val deliveredCount = route.stops.count { it.delivered }
                UniformCard(
                    modifier = Modifier.clickable {
                        viewModel.loadSavedRouteAsActive(route)
                        onNavigateToRoute()
                    },
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = route.name,
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "$deliveredCount/${route.stops.size} stops · ${route.savedAt}",
                                fontSize = 12.sp,
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(modifier = Modifier.width(10.dp))
                        UniformStatusPill(
                            text = RoutingService.formatDistance(route.distanceMeters),
                            containerColor = colors.accentContainer,
                            contentColor = colors.onAccentContainer
                        )
                    }
                }
            }
        }
    }

    if (showAddDeliveryModal) {
        AddDeliveryDialog(
            initialIsRolledOrder = false,
            existingStopsCount = 0,
            onDismiss = { showAddDeliveryModal = false },
            onConfirmAdd = { name, addr, phone, sTime, eTime, notes, isRolled, lat, lon ->
                val routeTitle = name.trim().ifBlank { addr.trim() }
                    .takeIf { it.isNotBlank() }
                    ?.let { label -> "Single Drop: ${label.take(26)}" }
                viewModel.createEmptyCustomRoute(routeName = routeTitle)
                viewModel.addDeliveryStop(
                    name = name,
                    address = addr,
                    phone = phone,
                    timeslotStart = sTime,
                    timeslotEnd = eTime,
                    notes = notes,
                    isRolledOrder = isRolled,
                    latitude = lat,
                    longitude = lon
                )
                showAddDeliveryModal = false
                onNavigateToRoute()
            }
        )
    }
}

@Composable
private fun HomeQuickActionTile(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = RouteTheme.colors
    Surface(
        onClick = onClick,
        modifier = modifier
            .heightIn(min = 84.dp)
            .defaultMinSize(minHeight = 84.dp),
        shape = RoundedCornerShape(16.dp),
        color = colors.cardSurface,
        border = BorderStroke(1.dp, colors.borderSubtle),
        shadowElevation = 1.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(colors.accentContainer.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colors.brandPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = title,
                fontSize = 13.5.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
                textAlign = TextAlign.Center,
                maxLines = 2
            )
        }
    }
}
