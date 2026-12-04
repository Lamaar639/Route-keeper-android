package com.example.routekeeper.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.routekeeper.data.model.Coordinate
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.model.GeocodeStatus
import com.example.routekeeper.data.model.RoutingMode
import com.example.routekeeper.data.service.OsmTileLoader
import com.example.routekeeper.ui.components.InteractiveMapViewport
import com.example.routekeeper.ui.theme.RouteTheme
import com.example.routekeeper.ui.theme.RouteThemePalette
import com.example.routekeeper.ui.viewmodel.LiveImportPhase
import com.example.routekeeper.ui.viewmodel.RouteViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveImportScreen(
    viewModel: RouteViewModel,
    onCancel: () -> Unit,
    onContinueToReview: () -> Unit
) {
    val state by viewModel.liveImportState.collectAsState()
    val isBatterySaverActive by viewModel.isBatterySaverActive.collectAsState()
    val colors = RouteTheme.colors

    var isMapFullscreen by remember { mutableStateOf(false) }
    var selectedStopId by remember { mutableStateOf<String?>(null) }
    var hasUserMovedCamera by remember { mutableStateOf(false) }
    var fittedCoordCount by remember { mutableIntStateOf(0) }
    var viewportSize by remember { mutableStateOf(IntSize(800, 500)) }
    var centerCoord by remember { mutableStateOf(Coordinate(51.5074, -0.1278)) }
    var zoomLevel by remember { mutableFloatStateOf(11.8f) }

    val pinnedStops = remember(state.stops) {
        state.stops.filter { it.latitude != null && it.longitude != null }
    }
    val pinnedCoords = remember(pinnedCoordsKey(pinnedStops)) {
        pinnedStops.map { Coordinate(it.latitude!!, it.longitude!!) }
    }
    val totalStops = state.stops.size
    val resolvedStops = state.stops.count { it.geocodeStatus != GeocodeStatus.PENDING }
    val slotCount = state.stops.count { it.timeWindow != null }
    val phoneCount = state.stops.count { it.phone.isNotBlank() && it.phone != "N/A" }

    // Reset camera tracking whenever a fresh scan starts (e.g. "Add More Photos & Re-scan")
    LaunchedEffect(state.phase, state.sourceName) {
        if (state.phase == LiveImportPhase.READING_PDF) {
            fittedCoordCount = 0
            hasUserMovedCamera = false
        }
    }

    // Auto-fit live map bounds as new pins land (until user drags/zooms manually)
    LaunchedEffect(pinnedCoords.size, viewportSize, hasUserMovedCamera) {
        if (!hasUserMovedCamera && pinnedCoords.isNotEmpty() && pinnedCoords.size > fittedCoordCount &&
            viewportSize.width > 0 && viewportSize.height > 0
        ) {
            val (fitCenter, fitZoom) = OsmTileLoader.computeFitCamera(
                coords = pinnedCoords,
                viewportWidthPx = viewportSize.width.toFloat(),
                viewportHeightPx = viewportSize.height.toFloat()
            )
            centerCoord = fitCenter
            zoomLevel = fitZoom
            fittedCoordCount = pinnedCoords.size
        }
    }

    val listState = rememberLazyListState()

    val phaseBadgeText = when (state.phase) {
        LiveImportPhase.IDLE, LiveImportPhase.READING_PDF -> if (state.isPhotoImport) "Scanning Photos" else "Reading PDF"
        LiveImportPhase.DECODING_STOPS -> "Decoding"
        LiveImportPhase.GEOCODING_PINS -> "Placing Pins"
        LiveImportPhase.COMPLETED -> "Pins Ready"
        LiveImportPhase.ERROR -> if (state.isPhotoImport) "Check Photos" else "Check File"
    }

    val progressFraction = when (state.phase) {
        LiveImportPhase.IDLE -> 0.05f
        LiveImportPhase.READING_PDF -> 0.14f
        LiveImportPhase.DECODING_STOPS -> 0.30f
        LiveImportPhase.GEOCODING_PINS -> {
            if (totalStops > 0) 0.32f + (0.65f * resolvedStops.toFloat() / totalStops.toFloat())
            else 0.5f
        }
        LiveImportPhase.COMPLETED -> 1f
        LiveImportPhase.ERROR -> 1f
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvasBg)
            .testTag("live_import_screen")
    ) {
        // Header Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                IconButton(
                    onClick = {
                        viewModel.cancelLiveImport()
                        onCancel()
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(colors.cardSurface)
                        .border(1.dp, colors.borderSubtle, CircleShape)
                        .testTag("live_import_cancel_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Cancel PDF Import",
                        tint = colors.brandPrimary
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.sourceName.ifBlank { if (state.isPhotoImport) "Route Photos" else "Route Sheet PDF" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = buildString {
                            val unit = if (state.isPhotoImport) "photo(s)" else "page(s)"
                            if (state.pageCount > 0) append("${state.pageCount} $unit · ")
                            append(if (totalStops > 0) "$totalStops deliveries" else if (state.isPhotoImport) "Scanning photos..." else "Scanning route sheet...")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                        maxLines = 1
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = when (state.phase) {
                    LiveImportPhase.COMPLETED -> colors.deliveredBg
                    LiveImportPhase.ERROR -> colors.dangerBg
                    else -> colors.accentContainer
                },
                border = BorderStroke(
                    1.dp,
                    when (state.phase) {
                        LiveImportPhase.COMPLETED -> colors.deliveredAccent.copy(alpha = 0.45f)
                        LiveImportPhase.ERROR -> colors.dangerBorder
                        else -> colors.brandPrimary.copy(alpha = 0.25f)
                    }
                )
            ) {
                Text(
                    text = phaseBadgeText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = when (state.phase) {
                        LiveImportPhase.COMPLETED -> colors.deliveredAccent
                        LiveImportPhase.ERROR -> colors.dangerText
                        else -> colors.onAccentContainer
                    },
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }

        // Scrollable / Live Content
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("live_import_list"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Live Status & Progress Card
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("live_import_progress_card"),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = colors.heroCardBg),
                    border = BorderStroke(1.dp, colors.accent.copy(alpha = 0.28f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(colors.heroCardBg, colors.heroCardContainer)
                                )
                            )
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                when (state.phase) {
                                    LiveImportPhase.COMPLETED -> Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "Complete",
                                        tint = colors.deliveredAccent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    LiveImportPhase.ERROR -> Icon(
                                        imageVector = Icons.Default.Warning,
                                        contentDescription = "Import Error",
                                        tint = colors.dangerAccent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    else -> CircularProgressIndicator(
                                        color = colors.accent,
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.4.dp
                                    )
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = state.statusMessage.ifBlank { "Reading manifest..." },
                                    color = colors.onHeroPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        LinearProgressIndicator(
                            progress = { progressFraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = if (state.phase == LiveImportPhase.ERROR) colors.dangerAccent else colors.accent,
                            trackColor = colors.onHeroMuted.copy(alpha = 0.2f)
                        )

                        if (totalStops > 0) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                LiveTelemetryBadge(
                                    icon = Icons.Default.LocationOn,
                                    label = "${pinnedStops.size}/$totalStops Pinned",
                                    colors = colors
                                )
                                LiveTelemetryBadge(
                                    icon = Icons.Default.AccessTime,
                                    label = "$slotCount Time Slots",
                                    colors = colors
                                )
                                LiveTelemetryBadge(
                                    icon = Icons.Default.Phone,
                                    label = "$phoneCount Phones",
                                    colors = colors
                                )
                                state.extractedDeparture?.let { dep ->
                                    LiveTelemetryBadge(
                                        icon = Icons.Default.Schedule,
                                        label = "Dispatch $dep",
                                        colors = colors
                                    )
                                }
                            }
                        }

                        state.verification?.takeIf { it.summaryLabel.isNotBlank() }?.let { verification ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("live_import_verification_banner"),
                                shape = RoundedCornerShape(10.dp),
                                color = if (verification.isVerifiedMatch) {
                                    colors.deliveredBg.copy(alpha = 0.22f)
                                } else {
                                    colors.warningBg.copy(alpha = 0.26f)
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (verification.isVerifiedMatch) {
                                        colors.deliveredAccent.copy(alpha = 0.6f)
                                    } else {
                                        colors.warningAccent.copy(alpha = 0.75f)
                                    }
                                )
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = if (verification.isVerifiedMatch) Icons.Default.CheckCircle else Icons.Default.Warning,
                                        contentDescription = null,
                                        tint = if (verification.isVerifiedMatch) colors.deliveredAccent else colors.warningAccent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = verification.summaryLabel,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.onHeroPrimary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Live Pin-Dropping Map Viewport
            if (state.phase != LiveImportPhase.ERROR) {
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(252.dp)
                            .testTag("live_import_map_card"),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
                        border = BorderStroke(1.dp, colors.borderSubtle)
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            InteractiveMapViewport(
                                stops = state.stops,
                                plannedPath = emptyList(),
                                trafficSegments = emptyList(),
                                routingMode = RoutingMode.NOT_PLANNED,
                                isFetchingRoadRoute = false,
                                actualTrack = emptyList(),
                                activeNavigatingStopId = null,
                                selectedStopId = selectedStopId,
                                centerCoord = centerCoord,
                                zoomLevel = zoomLevel,
                                isFullscreen = false,
                                lowDetailMap = isBatterySaverActive,
                                pulsingStopId = state.latestPinnedStopId,
                                showBottomRoutingStatus = false,
                                onUpdateCamera = { newCenter, newZoom ->
                                    hasUserMovedCamera = true
                                    centerCoord = newCenter
                                    zoomLevel = newZoom
                                },
                                onFitAll = {
                                    if (pinnedCoords.isNotEmpty()) {
                                        val (fitCenter, fitZoom) = OsmTileLoader.computeFitCamera(
                                            coords = pinnedCoords,
                                            viewportWidthPx = viewportSize.width.toFloat(),
                                            viewportHeightPx = viewportSize.height.toFloat()
                                        )
                                        hasUserMovedCamera = false
                                        fittedCoordCount = pinnedCoords.size
                                        centerCoord = fitCenter
                                        zoomLevel = fitZoom
                                    }
                                },
                                onToggleFullscreen = { isMapFullscreen = true },
                                onSelectStop = { stop ->
                                    selectedStopId = stop?.id
                                    if (stop?.latitude != null && stop.longitude != null) {
                                        hasUserMovedCamera = true
                                        centerCoord = Coordinate(stop.latitude, stop.longitude)
                                        zoomLevel = zoomLevel.coerceAtLeast(15.2f)
                                    }
                                },
                                onRetryRoadRoute = {},
                                onSizeChanged = { viewportSize = it }
                            )

                            if (pinnedStops.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .padding(16.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(colors.cardSurface.copy(alpha = 0.92f))
                                        .border(1.dp, colors.borderSubtle, RoundedCornerShape(12.dp))
                                        .padding(horizontal = 14.dp, vertical = 10.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        CircularProgressIndicator(
                                            color = colors.brandPrimary,
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = if (state.phase == LiveImportPhase.READING_PDF) {
                                                "Reading customer manifest..."
                                            } else {
                                                "Geolocating addresses to drop pins..."
                                            },
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.textPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Error Card when PDF contains no readable stops
            if (state.phase == LiveImportPhase.ERROR) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = colors.dangerBg),
                        border = BorderStroke(1.dp, colors.dangerBorder)
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = if (state.isPhotoImport) Icons.Default.PhotoCamera else Icons.Default.PictureAsPdf,
                                    contentDescription = null,
                                    tint = colors.dangerAccent,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (state.isPhotoImport) {
                                        "Couldn't read deliveries from photos"
                                    } else {
                                        "Couldn't read deliveries from PDF"
                                    },
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.dangerText
                                )
                            }
                            Text(
                                text = state.errorMessage ?: "Try another route sheet or paste stop text manually.",
                                fontSize = 13.sp,
                                color = colors.textPrimary
                            )
                        }
                    }
                }
            }

            // Decoded Deliveries Section Header
            if (state.stops.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "DECODED DELIVERIES (${state.stops.size})",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMuted,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        )
                        Text(
                            text = "Tap pinned stop to focus map",
                            fontSize = 11.sp,
                            color = colors.textMuted
                        )
                    }
                }

                itemsIndexed(
                    items = state.stops,
                    key = { index, stop -> "${index}_${stop.id}" }
                ) { index, stop ->
                    AnimatedVisibility(visible = true, enter = fadeIn()) {
                        LiveImportStopCard(
                            index = index,
                            stop = stop,
                            isSelected = stop.id == selectedStopId,
                            isLatestPinned = stop.id == state.latestPinnedStopId,
                            colors = colors,
                            onTapCard = {
                                selectedStopId = stop.id
                                if (stop.latitude != null && stop.longitude != null) {
                                    hasUserMovedCamera = true
                                    centerCoord = Coordinate(stop.latitude, stop.longitude)
                                    zoomLevel = zoomLevel.coerceAtLeast(15.5f)
                                }
                            },
                            onRetryLocate = { viewModel.retryLiveImportPin(stop.id) }
                        )
                    }
                }
            }
        }

        // Sticky Bottom Action Bar
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = colors.cardSurface,
            tonalElevation = 3.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(color = colors.borderSubtle)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    if (state.phase == LiveImportPhase.ERROR) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (state.isPhotoImport) {
                                OutlinedButton(
                                    onClick = { viewModel.openCameraCaptureDialog() },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("live_import_add_more_photos_button"),
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, colors.brandPrimary)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PhotoCamera,
                                        contentDescription = null,
                                        tint = colors.brandPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Take / Select Photos",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = colors.brandPrimary
                                    )
                                }
                            }
                            Button(
                                onClick = {
                                    viewModel.cancelLiveImport()
                                    onCancel()
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .testTag("live_import_error_back_button"),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.brandPrimary,
                                    contentColor = colors.onBrandPrimary
                                )
                            ) {
                                Text("Back to Import", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            }
                        }
                    } else {
                        val canContinue = state.stops.isNotEmpty() &&
                            state.phase != LiveImportPhase.READING_PDF &&
                            state.phase != LiveImportPhase.DECODING_STOPS
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (state.isPhotoImport && canContinue) {
                                OutlinedButton(
                                    onClick = { viewModel.openCameraCaptureDialog() },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(44.dp)
                                        .testTag("live_import_add_more_photos_button"),
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, colors.borderSubtle)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PhotoCamera,
                                        contentDescription = null,
                                        tint = colors.brandPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Add More Photos & Re-scan",
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                        color = colors.brandPrimary
                                    )
                                }
                            }
                            Button(
                                onClick = {
                                    if (viewModel.finalizeLiveImportToReview()) {
                                        onContinueToReview()
                                    }
                                },
                                enabled = canContinue,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .testTag("live_import_continue_button"),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (state.phase == LiveImportPhase.COMPLETED) colors.deliveredAccent else colors.brandPrimary,
                                    contentColor = if (state.phase == LiveImportPhase.COMPLETED) colors.onDelivered else colors.onBrandPrimary,
                                    disabledContainerColor = colors.cardSurfaceVariant,
                                    disabledContentColor = colors.textMuted
                                )
                            ) {
                                Text(
                                    text = when {
                                        state.phase == LiveImportPhase.COMPLETED ->
                                            "Continue to Schedule (${state.stops.size} Stops)"
                                        canContinue ->
                                            "Continue · Locate in Background ($resolvedStops/${state.stops.size})"
                                        else ->
                                            "Decoding Route Sheet..."
                                    },
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                                if (canContinue) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Fullscreen Live Map Dialog
    if (isMapFullscreen) {
        Dialog(
            onDismissRequest = { isMapFullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(modifier = Modifier.fillMaxSize(), color = colors.canvasBg) {
                var fullSize by remember { mutableStateOf(IntSize(1080, 1920)) }
                InteractiveMapViewport(
                    stops = state.stops,
                    plannedPath = emptyList(),
                    trafficSegments = emptyList(),
                    routingMode = RoutingMode.NOT_PLANNED,
                    isFetchingRoadRoute = false,
                    actualTrack = emptyList(),
                    activeNavigatingStopId = null,
                    selectedStopId = selectedStopId,
                    centerCoord = centerCoord,
                    zoomLevel = zoomLevel,
                    isFullscreen = true,
                    lowDetailMap = isBatterySaverActive,
                    pulsingStopId = state.latestPinnedStopId,
                    showBottomRoutingStatus = false,
                    onUpdateCamera = { newCenter, newZoom ->
                        hasUserMovedCamera = true
                        centerCoord = newCenter
                        zoomLevel = newZoom
                    },
                    onFitAll = {
                        if (pinnedCoords.isNotEmpty()) {
                            val (fitCenter, fitZoom) = OsmTileLoader.computeFitCamera(
                                coords = pinnedCoords,
                                viewportWidthPx = fullSize.width.toFloat(),
                                viewportHeightPx = fullSize.height.toFloat()
                            )
                            hasUserMovedCamera = false
                            fittedCoordCount = pinnedCoords.size
                            centerCoord = fitCenter
                            zoomLevel = fitZoom
                        }
                    },
                    onToggleFullscreen = { isMapFullscreen = false },
                    onSelectStop = { stop -> selectedStopId = stop?.id },
                    onRetryRoadRoute = {},
                    onSizeChanged = { fullSize = it }
                )
            }
        }
    }
}

private fun pinnedCoordsKey(stops: List<DeliveryStop>): String =
    stops.joinToString("|") { "${it.id}:${it.latitude}:${it.longitude}" }

@Composable
private fun LiveTelemetryBadge(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    colors: RouteThemePalette
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = colors.onHeroPrimary.copy(alpha = 0.12f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.onHeroPrimary
            )
        }
    }
}

@Composable
private fun LiveImportStopCard(
    index: Int,
    stop: DeliveryStop,
    isSelected: Boolean,
    isLatestPinned: Boolean,
    colors: RouteThemePalette,
    onTapCard: () -> Unit,
    onRetryLocate: () -> Unit
) {
    val isPinned = stop.latitude != null && stop.longitude != null
    val isFailed = stop.geocodeStatus == GeocodeStatus.NOT_FOUND && !isPinned

    val borderColor = when {
        isSelected -> colors.brandPrimary
        isLatestPinned && isPinned -> colors.accent
        isFailed -> colors.dangerBorder
        else -> colors.borderSubtle
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onTapCard() }
            .testTag("live_import_stop_card_${stop.id}"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
        border = BorderStroke(if (isSelected || isLatestPinned) 1.8.dp else 1.dp, borderColor)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isPinned) colors.brandPrimary else colors.cardSurfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "${index + 1}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Black,
                            color = if (isPinned) colors.onBrandPrimary else colors.textMuted
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stop.name,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val dropMeta = buildList {
                            val origDrop = stop.dropNumber ?: stop.sourceSequence.takeIf { it > 0 }?.toString()
                            if (!origDrop.isNullOrBlank()) add("Drop #$origDrop")
                            if (!stop.orderId.isNullOrBlank()) add("Order #${stop.orderId}")
                        }.joinToString(" · ")
                        if (dropMeta.isNotEmpty()) {
                            Text(
                                text = dropMeta,
                                fontSize = 10.5.sp,
                                color = colors.textMuted
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                // Pin Status Pill
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = when {
                        isPinned -> colors.deliveredBg
                        isFailed -> colors.dangerBg
                        else -> colors.accentContainer
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        when {
                            isPinned -> {
                                Icon(
                                    imageVector = Icons.Default.LocationOn,
                                    contentDescription = "Pinned",
                                    tint = colors.deliveredAccent,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "Pinned ✓",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.deliveredAccent
                                )
                            }
                            isFailed -> {
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = "Needs Check",
                                    tint = colors.dangerAccent,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "Needs Check",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.dangerText
                                )
                            }
                            else -> {
                                CircularProgressIndicator(
                                    color = colors.onAccentContainer,
                                    modifier = Modifier.size(10.dp),
                                    strokeWidth = 1.6.dp
                                )
                                Text(
                                    text = "Locating...",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.onAccentContainer
                                )
                            }
                        }
                    }
                }
            }

            Text(
                text = stop.address,
                fontSize = 12.5.sp,
                color = colors.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    if (stop.timeWindow != null) {
                        Text(
                            text = "⏱ ${stop.timeWindow.label ?: "${stop.timeWindow.startTime}-${stop.timeWindow.endTime}"}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.slotCardAccent
                        )
                    }
                    if (stop.phone.isNotBlank() && stop.phone != "N/A") {
                        Text(
                            text = "📞 ${stop.phone}",
                            fontSize = 11.sp,
                            color = colors.textMuted
                        )
                    }
                }

                if (isFailed) {
                    OutlinedButton(
                        onClick = onRetryLocate,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, colors.brandPrimary),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.defaultMinSize(minHeight = 36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Retry Pin",
                            tint = colors.brandPrimary,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Retry", fontSize = 11.sp, color = colors.brandPrimary, fontWeight = FontWeight.Bold)
                    }
                } else if (isPinned && !stop.geocodedBy.isNullOrBlank()) {
                    Text(
                        text = stop.geocodedBy,
                        fontSize = 10.sp,
                        color = colors.textMuted
                    )
                }
            }
        }
    }
}
