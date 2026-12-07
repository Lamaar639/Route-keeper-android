package com.example.routekeeper.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warehouse
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.model.GeocodeStatus
import com.example.routekeeper.data.service.RoutingService
import com.example.routekeeper.ui.components.AddDeliveryDialog
import com.example.routekeeper.ui.components.HeroCircleActionButton
import com.example.routekeeper.ui.components.InteractiveRouteMapCard
import com.example.routekeeper.ui.components.LeafletWebViewViewport
import com.example.routekeeper.ui.components.SetStartEndPointDialog
import com.example.routekeeper.ui.components.UniformCard
import com.example.routekeeper.ui.components.UniformHeroTopBand
import com.example.routekeeper.ui.components.UniformPillOption
import com.example.routekeeper.ui.components.UniformStatusPill
import com.example.routekeeper.ui.theme.RouteTheme
import com.example.routekeeper.ui.util.rememberRouteHapticController
import com.example.routekeeper.ui.viewmodel.RouteViewModel

@Composable
fun ActiveRouteScreen(
    viewModel: RouteViewModel,
    onNavigateBack: () -> Unit,
    onNavigateToOptions: () -> Unit,
    onNavigateToDriverProgress: () -> Unit,
    onNavigateToStopDetail: (DeliveryStop) -> Unit,
    onSaveRoute: () -> Unit,
    onNavigateToImport: () -> Unit = {}
) {
    val context = LocalContext.current
    val draft by viewModel.activeDraft.collectAsState()
    val preferences by viewModel.preferences.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val gpsStatusMessage by viewModel.gpsStatusMessage.collectAsState()
    val isOptimizing by viewModel.isOptimizing.collectAsState()
    val optimizingStep by viewModel.optimizingStep.collectAsState()
    val isBackgroundGeocoding by viewModel.isBackgroundGeocoding.collectAsState()
    val backgroundGeocodeProgress by viewModel.backgroundGeocodeProgress.collectAsState()
    val isFetchingRoadRoute by viewModel.isFetchingRoadRoute.collectAsState()
    val isBatterySaverActive by viewModel.isBatterySaverActive.collectAsState()
    val filteredStops by viewModel.filteredStops.collectAsState()
    val colors = RouteTheme.colors
    val haptics = rememberRouteHapticController()

    // "deck" = Screenshot 6 split map + swipeable stop card carousel; "list" = full expanded vertical list + depots + traffic sheet
    var viewMode by remember { mutableStateOf("deck") }
    var pendingNavigationStop by remember { mutableStateOf<DeliveryStop?>(null) }
    var selectedMapStopId by remember { mutableStateOf<String?>(null) }
    var mapFocusToken by remember { mutableIntStateOf(0) }
    var showAddRolledModal by remember { mutableStateOf(false) }
    var showStartEndModal by remember { mutableStateOf<Boolean?>(null) }

    val deckListState = rememberLazyListState()

    LaunchedEffect(draft?.id) {
        selectedMapStopId = null
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        val granted = perms[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        val navStop = pendingNavigationStop
        pendingNavigationStop = null
        if (navStop != null) {
            if (granted) {
                viewModel.startNavigationTrackingForStop(navStop)
            }
            viewModel.launchExternalNavigation(context, navStop)
        } else if (granted) {
            viewModel.startRouteTracking()
        }
    }

    fun triggerNavigateWithAutoGps(stop: DeliveryStop) {
        if (viewModel.hasLocationPermission()) {
            viewModel.startNavigationTrackingForStop(stop)
            viewModel.launchExternalNavigation(context, stop)
        } else {
            pendingNavigationStop = stop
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

    if (draft == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.canvasBg)
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            UniformCard(contentPadding = PaddingValues(24.dp)) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Map,
                        contentDescription = null,
                        tint = colors.brandPrimary,
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        text = "No Route Loaded",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "Import a route PDF or manifest text to map deliveries and navigate stops.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textMuted,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Button(
                        onClick = onNavigateToImport,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("empty_route_import_button"),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.brandPrimary,
                            contentColor = colors.onBrandPrimary
                        )
                    ) {
                        Text("Import New Route", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        return
    }

    val activeDraft = draft!!
    val nextStopIndex = remember(activeDraft.stops) {
        activeDraft.stops.indexOfFirst { !it.delivered }
    }
    val nextStop = remember(activeDraft.stops, nextStopIndex) {
        activeDraft.stops.getOrNull(nextStopIndex)
    }
    val nextStopId = nextStop?.id

    // Scroll horizontal stop deck cleanly whenever user taps a map pin or active stop changes
    LaunchedEffect(selectedMapStopId, nextStopId, filteredStops.size) {
        val targetId = selectedMapStopId ?: nextStopId ?: return@LaunchedEffect
        val idx = filteredStops.indexOfFirst { it.id == targetId }
        if (idx >= 0) {
            deckListState.animateScrollToItem(idx)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvasBg)
    ) {
        // 1. Deep-Pine Top Chrome Band (Screenshot 6)
        UniformHeroTopBand(
            title = "",
            onNavigateBack = onNavigateBack,
            backContentDescription = "Back to Home",
            backTestTag = "route_back_button",
            trailingActions = {
                HeroCircleActionButton(
                    icon = Icons.Default.Movie,
                    contentDescription = "Export Animated Video",
                    testTag = "route_video_export_button",
                    onClick = { viewModel.openVideoExportDialog() }
                )
                HeroCircleActionButton(
                    icon = Icons.Default.Tune,
                    contentDescription = "Route Options",
                    testTag = "route_options_button",
                    onClick = onNavigateToOptions
                )
                HeroCircleActionButton(
                    icon = Icons.Default.Bookmark,
                    contentDescription = "Save Route",
                    highlighted = true,
                    testTag = "save_route_button",
                    onClick = onSaveRoute
                )
            },
            bottomContent = {
                Text(
                    text = activeDraft.name,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.onHeroPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${activeDraft.stops.size} stops · ${RoutingService.formatDistance(activeDraft.distanceMeters)} · ${RoutingService.formatDuration(activeDraft.durationSeconds)}",
                    fontSize = 13.sp,
                    color = colors.onHeroMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (isOptimizing || isBackgroundGeocoding) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("route_optimizing_banner"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            color = colors.accent,
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp
                        )
                        Text(
                            text = if (isOptimizing) {
                                optimizingStep.ifBlank { "Optimizing route..." }
                            } else {
                                backgroundGeocodeProgress ?: "Locating stops..."
                            },
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                            .height(3.dp)
                            .clip(CircleShape),
                        color = colors.accent,
                        trackColor = colors.onHeroPrimary.copy(alpha = 0.2f)
                    )
                }
            }
        )

        // 2. Compact Rounded Dark GPS Recording Telemetry Strip (Screenshot 6)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .testTag("driver_pace_hud"),
            shape = RoundedCornerShape(16.dp),
            color = colors.heroCardBg,
            shadowElevation = 2.dp
        ) {
            val lastCrumb = activeDraft.actualTrack.lastOrNull()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.FiberManualRecord,
                        contentDescription = null,
                        tint = when {
                            activeDraft.isRecordingGps -> colors.dangerAccent
                            activeDraft.isTrackCombined -> colors.deliveredAccent
                            else -> colors.accent
                        },
                        modifier = Modifier.size(16.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val gpsTitle = when {
                            activeDraft.isRecordingGps -> "BACKGROUND GPS RECORDING (${preferences.gpsIntervalSeconds}s)"
                            activeDraft.isAutoResumeStandby -> "AUTO-WATCH GPS STANDBY"
                            activeDraft.isTrackCombined -> "GPS TRACK COMPLETE"
                            else -> "GPS TRACK READY"
                        }
                        Text(
                            text = gpsTitle,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.onHeroPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val speedSuffix = if (lastCrumb != null) {
                            if (preferences.useKmh) " · ${lastCrumb.speedKmh.toInt()} km/h"
                            else " · ${lastCrumb.speedMph.toInt()} mph"
                        } else ""
                        val detailLine = buildString {
                            append("${activeDraft.actualTrack.size} pts")
                            if (nextStop != null) {
                                append(" · Next: ${nextStop.name}")
                            } else if (gpsStatusMessage.isNotBlank()) {
                                append(" · $gpsStatusMessage")
                            }
                            append(speedSuffix)
                        }
                        Text(
                            text = detailLine,
                            fontSize = 11.5.sp,
                            color = colors.onHeroMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        onClick = {
                            if (activeDraft.isRecordingGps) {
                                viewModel.stopRouteTracking()
                            } else if (viewModel.hasLocationPermission()) {
                                viewModel.startRouteTracking()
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
                        },
                        shape = CircleShape,
                        color = if (activeDraft.isRecordingGps) colors.dangerAccent else colors.accent,
                        modifier = Modifier.testTag("start_route_gps_button")
                    ) {
                        Text(
                            text = if (activeDraft.isRecordingGps) "Stop GPS" else "Start GPS",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (activeDraft.isRecordingGps) colors.onDelivered else colors.onAccent,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                        )
                    }

                    Surface(
                        onClick = onNavigateToDriverProgress,
                        shape = CircleShape,
                        color = colors.cardSurface,
                        modifier = Modifier.testTag("open_driver_progress_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Analytics,
                                contentDescription = null,
                                tint = colors.brandPrimary,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "Driver Progress",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary
                            )
                        }
                    }
                }
            }
        }

        // 3. Split Map + Swipeable Stop Deck (Screenshot 6) OR Expanded Full Stop List
        val isDeckMode = viewMode == "deck" && searchQuery.isBlank()

        if (isDeckMode) {
            // Map fills remaining upper viewport cleanly
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("route_map_canvas_card")
            ) {
                LeafletWebViewViewport(
                    stops = activeDraft.stops,
                    plannedPath = activeDraft.path,
                    trafficSegments = activeDraft.trafficSegments,
                    actualTrack = activeDraft.actualTrack,
                    activeNavigatingStopId = activeDraft.activeNavigatingStopId,
                    selectedStopId = selectedMapStopId ?: nextStopId,
                    startStop = activeDraft.startStop,
                    endStop = activeDraft.endStop,
                    waitStops = activeDraft.waitStops,
                    isRecordingGps = activeDraft.isRecordingGps,
                    isDarkTheme = colors.isDark,
                    modifier = Modifier.fillMaxSize(),
                    onSelectStop = { stop ->
                        selectedMapStopId = stop.id
                    }
                )

                if (isFetchingRoadRoute) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp),
                        shape = CircleShape,
                        color = colors.cardSurface.copy(alpha = 0.94f),
                        border = BorderStroke(1.dp, colors.borderSubtle),
                        shadowElevation = 2.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            CircularProgressIndicator(
                                color = colors.brandPrimary,
                                modifier = Modifier.size(12.dp),
                                strokeWidth = 2.dp
                            )
                            Text(
                                text = "Updating route...",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.brandPrimary
                            )
                        }
                    }
                }
            }

            // Bottom Curved Sheet Container (Screenshot 6)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                color = colors.canvasBg,
                shadowElevation = 8.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Drag / Expand Handle
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .clip(CircleShape)
                            .clickable { viewMode = "list" }
                            .padding(horizontal = 24.dp, vertical = 4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(36.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(colors.borderSubtle)
                        )
                    }

                    // Route Filter Pills Row (matches Screenshot 6)
                    RouteActionFilterRow(
                        activeDraft = activeDraft,
                        isDeckMode = true,
                        stopsCount = filteredStops.size,
                        onToggleMode = { viewMode = "list" },
                        onSelectAlternative = { id -> viewModel.selectAlternative(id) },
                        onOpenAddDrop = { showAddRolledModal = true },
                        onOpenDepots = { showStartEndModal = true }
                    )

                    // Rounded Pill Search Bar
                    PillSearchInput(
                        query = searchQuery,
                        onQueryChange = { viewModel.setSearchQuery(it) },
                        modifier = Modifier.padding(horizontal = 14.dp)
                    )

                    // Horizontal Swipeable Stop Deck
                    if (filteredStops.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 18.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "All drops completed or none match search",
                                fontSize = 13.sp,
                                color = colors.textMuted
                            )
                        }
                    } else {
                        LazyRow(
                            state = deckListState,
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            itemsIndexed(filteredStops, key = { _, stop -> stop.id }) { index, stop ->
                                val routeOrderIndex = activeDraft.stops.indexOfFirst { it.id == stop.id }
                                    .let { if (it >= 0) it else index }
                                val isNavigatingNow = activeDraft.isRecordingGps && activeDraft.activeNavigatingStopId == stop.id
                                DeckStopCard(
                                    stop = stop,
                                    stopOrderNumber = routeOrderIndex + 1,
                                    isNextStop = stop.id == nextStopId,
                                    isNavigatingNow = isNavigatingNow,
                                    onTapCard = { onNavigateToStopDetail(stop) },
                                    onNavigate = { triggerNavigateWithAutoGps(stop) },
                                    onToggleDelivered = {
                                        haptics.onMarkDoneClick(stop.delivered)
                                        viewModel.markStopDelivered(stop.id)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // Expanded All-Stops List + Map Sheet Mode
            Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
                Spacer(modifier = Modifier.height(2.dp))
                RouteActionFilterRow(
                    activeDraft = activeDraft,
                    isDeckMode = false,
                    stopsCount = filteredStops.size,
                    onToggleMode = { viewMode = "deck" },
                    onSelectAlternative = { id -> viewModel.selectAlternative(id) },
                    onOpenAddDrop = { showAddRolledModal = true },
                    onOpenDepots = { showStartEndModal = true }
                )

                Spacer(modifier = Modifier.height(8.dp))
                PillSearchInput(
                    query = searchQuery,
                    onQueryChange = { viewModel.setSearchQuery(it) },
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("active_route_scroll"),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Quick Start / End Point Controls
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("active_route_start_end_bar"),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { showStartEndModal = true },
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 44.dp)
                                    .testTag("active_set_start_point_button"),
                                shape = CircleShape,
                                border = BorderStroke(1.dp, colors.borderSubtle),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Warehouse,
                                    contentDescription = null,
                                    tint = colors.brandPrimary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = activeDraft.startStop?.let { "Start: ${it.name.take(12)}" } ?: "+ Start Depot",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            OutlinedButton(
                                onClick = { showStartEndModal = false },
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 44.dp)
                                    .testTag("active_set_end_point_button"),
                                shape = CircleShape,
                                border = BorderStroke(1.dp, colors.borderSubtle),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Home,
                                    contentDescription = null,
                                    tint = colors.brandPrimary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = activeDraft.endStop?.let { "End: ${it.name.take(12)}" } ?: "+ End Return",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    // Interactive Map & Traffic Overview Card when browsing full list
                    item {
                        InteractiveRouteMapCard(
                            routeId = activeDraft.id,
                            stops = activeDraft.stops,
                            plannedPath = activeDraft.path,
                            trafficSegments = activeDraft.trafficSegments,
                            routeSteps = activeDraft.routeSteps,
                            routingMode = activeDraft.routingMode,
                            trafficSummary = activeDraft.trafficSummary,
                            isFetchingRoadRoute = isFetchingRoadRoute,
                            actualTrack = activeDraft.actualTrack,
                            activeNavigatingStopId = activeDraft.activeNavigatingStopId,
                            selectedStopId = selectedMapStopId,
                            focusRequestToken = mapFocusToken,
                            lowDetailMap = isBatterySaverActive,
                            startStop = activeDraft.startStop,
                            endStop = activeDraft.endStop,
                            waitStops = activeDraft.waitStops,
                            isRecordingGps = activeDraft.isRecordingGps,
                            onSelectStop = { stop -> selectedMapStopId = stop?.id },
                            onOpenStopDetail = { stop -> onNavigateToStopDetail(stop) },
                            onNavigateStop = { stop -> triggerNavigateWithAutoGps(stop) },
                            onToggleDelivered = { stop ->
                                haptics.onMarkDoneClick(stop.delivered)
                                viewModel.markStopDelivered(stop.id)
                            },
                            onRetryRoadRoute = { viewModel.refreshRoadNavigationForCurrentDraft() }
                        )
                    }

                    val startPoint = activeDraft.startStop
                    if (startPoint != null && (searchQuery.isBlank() ||
                            startPoint.name.contains(searchQuery, ignoreCase = true) ||
                            startPoint.address.contains(searchQuery, ignoreCase = true))
                    ) {
                        item(key = "route_start_depot_${startPoint.id}") {
                            DepotEndpointRowCard(
                                depot = startPoint,
                                isStart = true,
                                timeLabel = "Depart ${activeDraft.departureStartTime}",
                                onEdit = { showStartEndModal = true },
                                onNavigate = { triggerNavigateWithAutoGps(startPoint) }
                            )
                        }
                    }

                    itemsIndexed(filteredStops, key = { _, stop -> stop.id }) { index, stop ->
                        val routeOrderIndex = activeDraft.stops.indexOfFirst { it.id == stop.id }
                            .let { if (it >= 0) it else index }
                        val isCurrentlyNavigating = activeDraft.isRecordingGps && activeDraft.activeNavigatingStopId == stop.id
                        StopRowCard(
                            stop = stop,
                            index = routeOrderIndex,
                            isNextStop = stop.id == nextStopId,
                            isNavigatingNow = isCurrentlyNavigating,
                            isMapFocused = selectedMapStopId == stop.id,
                            showFocusOnMapButton = stop.latitude != null && stop.longitude != null,
                            onFocusOnMap = {
                                selectedMapStopId = stop.id
                                mapFocusToken++
                            },
                            onTapCard = { onNavigateToStopDetail(stop) },
                            onToggleDelivered = {
                                haptics.onMarkDoneClick(stop.delivered)
                                viewModel.markStopDelivered(stop.id)
                            },
                            onCallCustomer = {
                                if (stop.phone.isNotBlank() && stop.phone != "N/A") {
                                    runCatching {
                                        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${stop.phone}"))
                                        context.startActivity(intent)
                                    }
                                }
                            },
                            onNavigateToLocation = { triggerNavigateWithAutoGps(stop) }
                        )
                    }

                    val endPoint = activeDraft.endStop
                    if (endPoint != null && (searchQuery.isBlank() ||
                            endPoint.name.contains(searchQuery, ignoreCase = true) ||
                            endPoint.address.contains(searchQuery, ignoreCase = true))
                    ) {
                        item(key = "route_end_depot_${endPoint.id}") {
                            val returnEta = remember(activeDraft.stops, endPoint, activeDraft.departureStartTime, activeDraft.defaultDwellMinutes, activeDraft.startStop) {
                                RoutingService.calculateEndReturnEta(
                                    stops = activeDraft.stops,
                                    endStop = endPoint,
                                    departureStartTime = activeDraft.departureStartTime,
                                    defaultDwellMinutes = activeDraft.defaultDwellMinutes,
                                    startStop = activeDraft.startStop
                                )
                            }
                            DepotEndpointRowCard(
                                depot = endPoint,
                                isStart = false,
                                timeLabel = returnEta?.let { "ETA $it" } ?: "Return End",
                                onEdit = { showStartEndModal = false },
                                onNavigate = { triggerNavigateWithAutoGps(endPoint) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddRolledModal) {
        AddDeliveryDialog(
            initialIsRolledOrder = true,
            existingStopsCount = activeDraft.stops.size,
            onDismiss = { showAddRolledModal = false },
            onConfirmAdd = { name, addr, phone, sTime, eTime, notes, isRolled, lat, lon ->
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
                showAddRolledModal = false
            }
        )
    }

    showStartEndModal?.let { isStart ->
        SetStartEndPointDialog(
            isStart = isStart,
            currentStop = if (isStart) activeDraft.startStop else activeDraft.endStop,
            otherStop = if (isStart) activeDraft.endStop else activeDraft.startStop,
            onDismiss = { showStartEndModal = null },
            onClear = {
                if (isStart) viewModel.clearStartPoint() else viewModel.clearEndPoint()
                showStartEndModal = null
            },
            onConfirm = { name, addr ->
                if (isStart) {
                    viewModel.setStartPoint(name, addr)
                } else {
                    viewModel.setEndPoint(name, addr)
                }
                showStartEndModal = null
            }
        )
    }
}

@Composable
private fun RouteActionFilterRow(
    activeDraft: com.example.routekeeper.data.model.RouteDraft,
    isDeckMode: Boolean,
    stopsCount: Int,
    onToggleMode: () -> Unit,
    onSelectAlternative: (String) -> Unit,
    onOpenAddDrop: () -> Unit,
    onOpenDepots: () -> Unit
) {
    val colors = RouteTheme.colors
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        item {
            IconButton(
                onClick = onOpenDepots,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(colors.cardSurface)
            ) {
                Icon(
                    imageVector = Icons.Default.Tune,
                    contentDescription = "Depot Start/End",
                    tint = colors.brandPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        items(activeDraft.alternativeRoutes, key = { it.id }) { opt ->
            val selected = activeDraft.selectedAlternativeId == opt.id
            UniformPillOption(
                label = opt.badge,
                selected = selected,
                onClick = { onSelectAlternative(opt.id) },
                useFilledSelected = false
            )
        }

        item {
            UniformPillOption(
                label = if (isDeckMode) "All Stops ($stopsCount)" else "Map Deck",
                selected = !isDeckMode,
                onClick = onToggleMode,
                useFilledSelected = true
            )
        }

        item {
            UniformPillOption(
                label = "+ Add Drop",
                selected = false,
                onClick = onOpenAddDrop,
                modifier = Modifier.testTag("active_route_add_delivery_button")
            )
        }
    }
}

@Composable
private fun PillSearchInput(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = RouteTheme.colors
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .testTag("quick_finder_search_input"),
        shape = CircleShape,
        color = colors.cardSurfaceVariant
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = "Search",
                tint = colors.textMuted,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = "Search",
                        fontSize = 14.sp,
                        color = colors.textMuted
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        fontSize = 14.sp,
                        color = colors.textPrimary,
                        fontWeight = FontWeight.Medium
                    ),
                    cursorBrush = SolidColor(colors.brandPrimary),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Clear,
                        contentDescription = "Clear",
                        tint = colors.textMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun DeckStopCard(
    stop: DeliveryStop,
    stopOrderNumber: Int,
    isNextStop: Boolean,
    isNavigatingNow: Boolean,
    onTapCard: () -> Unit,
    onNavigate: () -> Unit,
    onToggleDelivered: () -> Unit
) {
    val colors = RouteTheme.colors
    Surface(
        modifier = Modifier
            .width(276.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable { onTapCard() }
            .testTag("stop_item_card_${stop.id}"),
        shape = RoundedCornerShape(18.dp),
        color = colors.cardSurface,
        border = BorderStroke(
            width = if (isNavigatingNow || isNextStop) 1.5.dp else 1.dp,
            color = when {
                isNavigatingNow -> colors.navAccent
                isNextStop && !stop.delivered -> colors.brandPrimary
                stop.delivered -> colors.deliveredAccent.copy(alpha = 0.45f)
                else -> colors.borderSubtle
            }
        ),
        shadowElevation = 2.dp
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Stop #$stopOrderNumber",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textMuted
                    )
                    if (stop.isRolledOrder) {
                        UniformStatusPill(
                            text = "ROLLED",
                            containerColor = colors.warningBg,
                            contentColor = colors.warningText,
                            borderColor = colors.warningAccent
                        )
                    }
                }
                UniformStatusPill(
                    text = if (stop.delivered) "Done" else "ETA ${stop.estimatedArrival ?: "--:--"}",
                    containerColor = if (stop.delivered) colors.deliveredBg else colors.accentContainer,
                    contentColor = if (stop.delivered) colors.deliveredAccent else colors.onAccentContainer,
                    modifier = Modifier.testTag("stop_eta_badge_${stop.id}")
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = stop.name,
                    fontSize = 16.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stop.address,
                    fontSize = 12.sp,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                stop.timeWindow?.let { win ->
                    Spacer(modifier = Modifier.height(2.dp))
                    Surface(
                        shape = CircleShape,
                        color = colors.slotCardBg,
                        border = BorderStroke(1.dp, colors.slotCardBorder.copy(alpha = 0.55f)),
                        modifier = Modifier.testTag("deck_stop_timeslot_${stop.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AccessTime,
                                contentDescription = "Requested timeslot",
                                tint = colors.slotCardAccent,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "Requested ${win.label ?: "${win.startTime} - ${win.endTime}"}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.slotCardText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onNavigate,
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .testTag("navigate_stop_button_${stop.id}"),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.navAccent,
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Icon(imageVector = Icons.Default.Navigation, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Navigate", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }

                Button(
                    onClick = onToggleDelivered,
                    modifier = Modifier
                        .weight(1.1f)
                        .height(42.dp)
                        .testTag("mark_done_button_${stop.id}"),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (stop.delivered) colors.deliveredBg else colors.deliveredAccent,
                        contentColor = if (stop.delivered) colors.deliveredAccent else colors.onDelivered
                    ),
                    border = if (stop.delivered) BorderStroke(1.dp, colors.deliveredAccent) else null,
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    if (stop.delivered) {
                        Icon(imageVector = Icons.Default.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    Text(
                        text = if (stop.delivered) "Done" else "Mark Delivered",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
fun StopRowCard(
    stop: DeliveryStop,
    index: Int,
    isNextStop: Boolean = false,
    isNavigatingNow: Boolean = false,
    isMapFocused: Boolean = false,
    showFocusOnMapButton: Boolean = false,
    onFocusOnMap: () -> Unit = {},
    onTapCard: () -> Unit,
    onToggleDelivered: () -> Unit,
    onCallCustomer: () -> Unit,
    onNavigateToLocation: () -> Unit
) {
    val colors = RouteTheme.colors
    val cardBorderWidth = if (isNextStop || isNavigatingNow || isMapFocused) 1.6.dp else 1.dp
    val cardBorderColor = when {
        isMapFocused -> colors.warningAccent
        isNavigatingNow -> colors.navAccent
        isNextStop && !stop.delivered -> colors.brandPrimary
        stop.delivered -> colors.deliveredAccent.copy(alpha = 0.55f)
        else -> colors.borderSubtle
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onTapCard() }
            .testTag("stop_item_card_${stop.id}"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (stop.delivered) colors.deliveredBg else colors.cardSurface
        ),
        border = BorderStroke(cardBorderWidth, cardBorderColor)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    val origDrop = stop.dropNumber ?: stop.sourceSequence.takeIf { it > 0 }?.toString()
                    Text(
                        text = buildString {
                            append("Stop #${index + 1}")
                            if (!origDrop.isNullOrBlank()) append(" · Drop #$origDrop")
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (stop.isRolledOrder) {
                        UniformStatusPill(
                            text = "ROLLED",
                            containerColor = colors.warningBg,
                            contentColor = colors.warningText,
                            borderColor = colors.warningAccent,
                            leadingIcon = Icons.Default.Replay,
                            modifier = Modifier.testTag("active_stop_rolled_badge_${stop.id}")
                        )
                    }
                }

                UniformStatusPill(
                    text = if (stop.delivered) "Done" else "ETA ${stop.estimatedArrival ?: "--:--"}",
                    containerColor = when {
                        stop.delivered -> colors.deliveredBg
                        isNextStop -> colors.accent
                        else -> colors.cardSurfaceVariant
                    },
                    contentColor = when {
                        stop.delivered -> colors.deliveredAccent
                        isNextStop -> colors.onAccent
                        else -> colors.textPrimary
                    },
                    modifier = Modifier.testTag("stop_eta_badge_${stop.id}")
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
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

            stop.timeWindow?.let { win ->
                Surface(
                    shape = CircleShape,
                    color = colors.slotCardBg,
                    border = BorderStroke(1.dp, colors.slotCardBorder.copy(alpha = 0.55f)),
                    modifier = Modifier.testTag("stop_timeslot_badge_${stop.id}")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AccessTime,
                            contentDescription = "Requested timeslot",
                            tint = colors.slotCardAccent,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = "Requested ${win.label ?: "${win.startTime} - ${win.endTime}"}",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.slotCardText
                        )
                    }
                }
            }

            if (stop.geocodeStatus == GeocodeStatus.NOT_FOUND && stop.latitude == null) {
                Text(
                    text = "Pin unverified — tap card to adjust",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.dangerText
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onNavigateToLocation,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("navigate_stop_button_${stop.id}"),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.navAccent,
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Icon(imageVector = Icons.Default.Navigation, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("Navigate", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }

                Button(
                    onClick = onToggleDelivered,
                    modifier = Modifier
                        .weight(1.1f)
                        .height(48.dp)
                        .testTag("mark_done_button_${stop.id}"),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (stop.delivered) colors.deliveredBg else colors.deliveredAccent,
                        contentColor = if (stop.delivered) colors.deliveredAccent else colors.onDelivered
                    ),
                    border = if (stop.delivered) BorderStroke(1.2.dp, colors.deliveredAccent) else null,
                    contentPadding = PaddingValues(horizontal = 10.dp)
                ) {
                    if (stop.delivered) {
                        Icon(imageVector = Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    Text(
                        text = if (stop.delivered) "Done" else "Mark Delivered",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }

                val canCall = stop.phone.isNotBlank() && stop.phone != "N/A"
                IconButton(
                    onClick = onCallCustomer,
                    enabled = canCall,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(colors.cardSurfaceVariant)
                        .testTag("call_stop_button_${stop.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.Phone,
                        contentDescription = "Call Customer",
                        tint = if (canCall) colors.brandPrimary else colors.textMuted.copy(alpha = 0.45f),
                        modifier = Modifier.size(18.dp)
                    )
                }

                if (showFocusOnMapButton) {
                    IconButton(
                        onClick = onFocusOnMap,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(colors.cardSurfaceVariant)
                            .testTag("focus_map_stop_${stop.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.MyLocation,
                            contentDescription = "Focus on Map",
                            tint = colors.brandPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DepotEndpointRowCard(
    depot: DeliveryStop,
    isStart: Boolean,
    timeLabel: String,
    onEdit: () -> Unit,
    onNavigate: () -> Unit
) {
    val colors = RouteTheme.colors
    val badgeColor = if (isStart) colors.brandPrimary else colors.navAccent
    val roleLabel = if (isStart) "START DEPOT" else "END RETURN"

    UniformCard(
        cornerRadius = 18.dp,
        borderColor = badgeColor.copy(alpha = 0.45f),
        contentPadding = PaddingValues(14.dp),
        modifier = Modifier.testTag(if (isStart) "active_start_depot_card" else "active_end_depot_card")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = roleLabel,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = badgeColor
                )
                Text(
                    text = depot.name,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = depot.address,
                    fontSize = 12.sp,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            UniformStatusPill(
                text = timeLabel,
                containerColor = colors.cardSurfaceVariant,
                contentColor = badgeColor
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onNavigate,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .testTag(if (isStart) "navigate_start_depot_button" else "navigate_end_depot_button"),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = badgeColor, contentColor = Color.White)
            ) {
                Icon(imageVector = Icons.Default.Navigation, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (isStart) "Navigate Start" else "Navigate Return", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = onEdit,
                modifier = Modifier
                    .height(44.dp)
                    .testTag(if (isStart) "edit_start_depot_button" else "edit_end_depot_button"),
                shape = CircleShape,
                border = BorderStroke(1.dp, colors.borderSubtle)
            ) {
                Icon(imageVector = Icons.Default.Edit, contentDescription = "Edit", tint = colors.brandPrimary, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Edit", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = colors.brandPrimary)
            }
        }
    }
}
