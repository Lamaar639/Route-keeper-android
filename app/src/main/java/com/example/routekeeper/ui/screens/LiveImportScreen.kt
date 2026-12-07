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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import com.example.routekeeper.ui.components.UniformCard
import com.example.routekeeper.ui.components.UniformHeroTopBand
import com.example.routekeeper.ui.components.UniformSectionHeader
import com.example.routekeeper.ui.components.UniformStatusPill
import com.example.routekeeper.ui.theme.RouteTheme
import com.example.routekeeper.ui.theme.RouteThemePalette
import com.example.routekeeper.ui.viewmodel.LiveImportPhase
import com.example.routekeeper.ui.viewmodel.RouteViewModel
import kotlin.math.roundToInt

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

    LaunchedEffect(state.phase, state.sourceName) {
        if (state.phase == LiveImportPhase.READING_PDF) {
            fittedCoordCount = 0
            hasUserMovedCamera = false
        }
    }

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
        LiveImportPhase.IDLE, LiveImportPhase.READING_PDF -> if (state.isPhotoImport) "Scanning" else "Reading PDF"
        LiveImportPhase.DECODING_STOPS -> "Decoding"
        LiveImportPhase.GEOCODING_PINS -> "Placing Pins"
        LiveImportPhase.COMPLETED -> "Pins Ready"
        LiveImportPhase.ERROR -> if (state.isPhotoImport) "Check Photos" else "Check File"
    }

    val progressFraction = when (state.phase) {
        LiveImportPhase.IDLE -> 0.06f
        LiveImportPhase.READING_PDF -> 0.16f
        LiveImportPhase.DECODING_STOPS -> 0.34f
        LiveImportPhase.GEOCODING_PINS -> {
            if (totalStops > 0) 0.35f + (0.63f * resolvedStops.toFloat() / totalStops.toFloat())
            else 0.5f
        }
        LiveImportPhase.COMPLETED -> 1f
        LiveImportPhase.ERROR -> 1f
    }.coerceIn(0f, 1f)
    val percentText = "${(progressFraction * 100f).roundToInt()}%"

    val headerSubtitle = buildString {
        val unit = if (state.isPhotoImport) "photo(s)" else "page(s)"
        if (state.pageCount > 0) append("${state.pageCount} $unit · ")
        append(if (totalStops > 0) "$totalStops deliveries" else if (state.isPhotoImport) "Scanning photos..." else "Scanning route sheet...")
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvasBg)
            .testTag("live_import_screen")
    ) {
        // Deep-Pine Hero Band with floating white Verification & Progress Card (matches Screenshot 4)
        UniformHeroTopBand(
            title = state.sourceName.ifBlank { if (state.isPhotoImport) "Route Photos" else "route_manifest.pdf" },
            subtitle = headerSubtitle,
            onNavigateBack = {
                viewModel.cancelLiveImport()
                onCancel()
            },
            backContentDescription = "Cancel Import",
            backTestTag = "live_import_cancel_button",
            trailingActions = {
                UniformStatusPill(
                    text = phaseBadgeText,
                    containerColor = when (state.phase) {
                        LiveImportPhase.COMPLETED -> colors.deliveredAccent
                        LiveImportPhase.ERROR -> colors.dangerAccent
                        else -> colors.accent
                    },
                    contentColor = when (state.phase) {
                        LiveImportPhase.COMPLETED -> colors.onDelivered
                        LiveImportPhase.ERROR -> colors.onBrandPrimary
                        else -> colors.onAccent
                    }
                )
            },
            bottomContent = {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("live_import_progress_card"),
                    shape = RoundedCornerShape(16.dp),
                    color = colors.cardSurface,
                    shadowElevation = 2.dp
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            when (state.phase) {
                                LiveImportPhase.COMPLETED -> Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "Complete",
                                    tint = colors.deliveredAccent,
                                    modifier = Modifier.size(22.dp)
                                )
                                LiveImportPhase.ERROR -> Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = "Import Error",
                                    tint = colors.dangerAccent,
                                    modifier = Modifier.size(22.dp)
                                )
                                else -> CircularProgressIndicator(
                                    color = colors.brandPrimary,
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.4.dp
                                )
                            }

                            val summaryLine = state.verification?.summaryLabel?.takeIf { it.isNotBlank() }
                                ?: state.statusMessage.ifBlank { "Reading manifest..." }
                            Text(
                                text = summaryLine,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .let {
                                        if (state.verification?.summaryLabel?.isNotBlank() == true) {
                                            it.testTag("live_import_verification_banner")
                                        } else it
                                    }
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            LinearProgressIndicator(
                                progress = { progressFraction },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(7.dp)
                                    .clip(CircleShape),
                                color = if (state.phase == LiveImportPhase.ERROR) colors.dangerAccent else colors.deliveredAccent,
                                trackColor = colors.cardSurfaceVariant
                            )
                            Text(
                                text = percentText,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary
                            )
                        }

                        if (totalStops > 0) {
                            val slotCount = state.stops.count { it.timeWindow != null }
                            val phoneCount = state.stops.count { it.phone.isNotBlank() && it.phone != "N/A" }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                CompactStatTag(
                                    icon = Icons.Default.LocationOn,
                                    text = "${pinnedStops.size}/$totalStops pinned",
                                    colors = colors
                                )
                                if (slotCount > 0) {
                                    CompactStatTag(
                                        icon = Icons.Default.AccessTime,
                                        text = "$slotCount slots",
                                        colors = colors
                                    )
                                }
                                if (phoneCount > 0) {
                                    CompactStatTag(
                                        icon = Icons.Default.Phone,
                                        text = "$phoneCount phones",
                                        colors = colors
                                    )
                                }
                                state.extractedDeparture?.let { dep ->
                                    CompactStatTag(
                                        icon = Icons.Default.Schedule,
                                        text = "Start $dep",
                                        colors = colors
                                    )
                                }
                            }
                        }
                    }
                }
            }
        )

        // Full-bleed Live Pin Map directly under hero band (Screenshot 4)
        if (state.phase != LiveImportPhase.ERROR) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(234.dp)
                    .background(colors.cardSurfaceVariant)
                    .testTag("live_import_map_card")
            ) {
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
                    Surface(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(16.dp),
                        shape = CircleShape,
                        color = colors.cardSurface.copy(alpha = 0.94f),
                        border = BorderStroke(1.dp, colors.borderSubtle),
                        shadowElevation = 2.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                color = colors.brandPrimary,
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Text(
                                text = if (state.phase == LiveImportPhase.READING_PDF) {
                                    "Reading customer manifest..."
                                } else {
                                    "Geolocating addresses..."
                                },
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = colors.borderSubtle)
        }

        // Clean Drop Card List (Screenshot 4)
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("live_import_list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (state.phase == LiveImportPhase.ERROR) {
                item {
                    UniformCard(
                        containerColor = colors.dangerBg,
                        borderColor = colors.dangerBorder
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
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = state.errorMessage ?: "Try another route sheet or paste stop text manually.",
                            fontSize = 13.sp,
                            color = colors.textPrimary
                        )
                    }
                }
            }

            if (state.stops.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        UniformSectionHeader(text = "Decoded Deliveries (${state.stops.size})")
                        Text(
                            text = "Tap stop to focus map",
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

        // Pinned Pill Primary CTA Footer
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = colors.canvasBg
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(color = colors.borderSubtle)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (state.phase == LiveImportPhase.ERROR) {
                        if (state.isPhotoImport) {
                            OutlinedButton(
                                onClick = { viewModel.openCameraCaptureDialog() },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("live_import_add_more_photos_button"),
                                shape = CircleShape,
                                border = BorderStroke(1.2.dp, colors.brandPrimary)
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
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.brandPrimary,
                                contentColor = colors.onBrandPrimary
                            )
                        ) {
                            Text("Back to Import", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                    } else {
                        val canContinue = state.stops.isNotEmpty() &&
                            state.phase != LiveImportPhase.READING_PDF &&
                            state.phase != LiveImportPhase.DECODING_STOPS

                        if (state.isPhotoImport && canContinue) {
                            OutlinedButton(
                                onClick = { viewModel.openCameraCaptureDialog() },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(46.dp)
                                    .testTag("live_import_add_more_photos_button"),
                                shape = CircleShape,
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
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.brandPrimary,
                                contentColor = colors.onBrandPrimary,
                                disabledContainerColor = colors.cardSurfaceVariant,
                                disabledContentColor = colors.textMuted
                            )
                        ) {
                            Text(
                                text = when {
                                    state.phase == LiveImportPhase.COMPLETED ->
                                        "Continue to Pre-Route Review"
                                    canContinue ->
                                        "Continue · Locate in Background ($resolvedStops/${state.stops.size})"
                                    else ->
                                        "Decoding Route Sheet..."
                                },
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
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
private fun CompactStatTag(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    colors: RouteThemePalette
) {
    Surface(
        shape = CircleShape,
        color = colors.cardSurfaceVariant
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.brandPrimary,
                modifier = Modifier.size(12.dp)
            )
            Text(
                text = text,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary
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
        isLatestPinned && isPinned -> colors.deliveredAccent
        isFailed -> colors.dangerBorder
        else -> colors.borderSubtle
    }

    val origDrop = stop.dropNumber ?: stop.sourceSequence.takeIf { it > 0 }?.toString()
    val dropLabel = if (!origDrop.isNullOrBlank()) "Drop #$origDrop" else "Drop #${index + 1}"

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable { onTapCard() }
            .testTag("live_import_stop_card_${stop.id}"),
        shape = RoundedCornerShape(16.dp),
        color = colors.cardSurface,
        border = BorderStroke(if (isSelected || isLatestPinned) 1.6.dp else 1.dp, borderColor),
        shadowElevation = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = dropLabel,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textMuted
                )
                Text(
                    text = stop.name,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stop.address,
                    fontSize = 12.5.sp,
                    color = colors.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                when {
                    isPinned -> UniformStatusPill(
                        text = "Located",
                        containerColor = colors.deliveredAccent,
                        contentColor = colors.onDelivered
                    )
                    isFailed -> UniformStatusPill(
                        text = "Needs Check",
                        containerColor = colors.dangerBg,
                        contentColor = colors.dangerText,
                        borderColor = colors.dangerBorder
                    )
                    else -> UniformStatusPill(
                        text = "Locating...",
                        containerColor = colors.accentContainer,
                        contentColor = colors.onAccentContainer
                    )
                }

                if (isFailed) {
                    OutlinedButton(
                        onClick = onRetryLocate,
                        shape = CircleShape,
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
                } else if (stop.timeWindow != null) {
                    Surface(
                        shape = CircleShape,
                        color = colors.cardSurfaceVariant
                    ) {
                        Text(
                            text = stop.timeWindow.label ?: "${stop.timeWindow.startTime} - ${stop.timeWindow.endTime}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
