package com.example.routekeeper.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material.icons.filled.Warehouse
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.model.GeocodeStatus
import com.example.routekeeper.data.service.RoutingService
import com.example.routekeeper.ui.components.AddDeliveryDialog
import com.example.routekeeper.ui.components.InteractiveRouteMapCard
import com.example.routekeeper.ui.components.SetStartEndPointDialog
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
    val paceStats by viewModel.paceStats.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val filteredStops by viewModel.filteredStops.collectAsState()
    val gpsStatusMessage by viewModel.gpsStatusMessage.collectAsState()
    val isOptimizing by viewModel.isOptimizing.collectAsState()
    val optimizingStep by viewModel.optimizingStep.collectAsState()
    val isBackgroundGeocoding by viewModel.isBackgroundGeocoding.collectAsState()
    val backgroundGeocodeProgress by viewModel.backgroundGeocodeProgress.collectAsState()
    val isFetchingRoadRoute by viewModel.isFetchingRoadRoute.collectAsState()
    val isBatterySaverActive by viewModel.isBatterySaverActive.collectAsState()
    val colors = RouteTheme.colors
    val haptics = rememberRouteHapticController()

    var viewMode by remember { mutableStateOf("list") } // "list" or "map"
    var pendingNavigationStop by remember { mutableStateOf<DeliveryStop?>(null) }
    var selectedMapStopId by remember { mutableStateOf<String?>(null) }
    var mapFocusToken by remember { mutableIntStateOf(0) }
    var showAddRolledModal by remember { mutableStateOf(false) }
    var showStartEndModal by remember { mutableStateOf<Boolean?>(null) }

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
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
                border = BorderStroke(1.dp, colors.borderSubtle)
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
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
                        text = "Import a route PDF or manifest text to map your deliveries and track live traffic.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textMuted,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Button(
                        onClick = onNavigateToImport,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("empty_route_import_button"),
                        shape = RoundedCornerShape(12.dp),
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

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("active_route_scroll"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 48.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Top Header Bar: Clean Back to Home, Title, Video Export, Options & Bookmark
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(colors.cardSurface)
                            .border(1.dp, colors.borderSubtle, CircleShape)
                            .testTag("route_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back to Home",
                            tint = colors.brandPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = activeDraft.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "${activeDraft.stops.size} stops · ${RoutingService.formatDistance(activeDraft.distanceMeters)} · ${RoutingService.formatDuration(activeDraft.durationSeconds)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Video Animation Export
                    IconButton(
                        onClick = { viewModel.openVideoExportDialog() },
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(colors.cardSurface)
                            .border(1.dp, colors.borderSubtle, CircleShape)
                            .testTag("route_video_export_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Movie,
                            contentDescription = "Export Animated Video",
                            tint = colors.brandPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    // Route Options (Tune departure/dwell)
                    IconButton(
                        onClick = onNavigateToOptions,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(colors.cardSurface)
                            .border(1.dp, colors.borderSubtle, CircleShape)
                            .testTag("route_options_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = "Route Options",
                            tint = colors.brandPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    // Bookmark / Save Route
                    IconButton(
                        onClick = onSaveRoute,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(colors.accentContainer)
                            .testTag("save_route_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Bookmark,
                            contentDescription = "Save Route",
                            tint = colors.onAccentContainer,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        // Optimization / Background Geocoding progress banner while stops are being geocoded in background
        if (isOptimizing || isBackgroundGeocoding) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("route_optimizing_banner"),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = colors.accentContainer),
                    border = BorderStroke(1.dp, colors.brandPrimary.copy(alpha = 0.25f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            color = colors.brandPrimary,
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.5.dp
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = if (isOptimizing) {
                                optimizingStep.ifBlank { "Optimizing route..." }
                            } else {
                                backgroundGeocodeProgress ?: "Locating remaining addresses in background..."
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onAccentContainer
                        )
                    }
                }
            }
        }

        // Driver Pace & Background Segmented GPS HUD Strip
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("driver_pace_hud"),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = colors.heroCardBg),
                border = BorderStroke(1.dp, colors.borderSubtle.copy(alpha = 0.35f))
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(imageVector = Icons.Default.Speed, contentDescription = null, tint = colors.accent, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "DRIVER PACE: ${paceStats.stopsPerHour} STOPS/HR",
                                color = colors.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.5.sp
                            )
                        }

                        Text(
                            text = "Finish ~ ${paceStats.projectedFinishTime}",
                            color = colors.onHeroPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { paceStats.percentComplete },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = colors.accent,
                        trackColor = colors.heroCardContainer
                    )

                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${paceStats.completedStops} / ${paceStats.totalStops} Delivered · ${activeDraft.trackSegments.size} GPS Legs",
                            color = colors.onHeroMuted,
                            fontSize = 11.sp
                        )
                        Text(
                            text = "${(paceStats.percentComplete * 100).toInt()}% Done",
                            color = colors.accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // GPS Recording Control + Driver Progress Page Button
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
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
                            modifier = Modifier
                                .weight(1.1f)
                                .height(48.dp)
                                .testTag("start_route_gps_button"),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (activeDraft.isRecordingGps) colors.dangerAccent else colors.accent,
                                contentColor = if (activeDraft.isRecordingGps) colors.onHeroPrimary else colors.onAccent
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp)
                        ) {
                            Icon(
                                imageVector = if (activeDraft.isRecordingGps) Icons.Default.Stop else Icons.Default.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = when {
                                    activeDraft.isRecordingGps -> "Recording (${activeDraft.actualTrack.size})"
                                    activeDraft.isTrackCombined -> "Combined (${activeDraft.actualTrack.size})"
                                    activeDraft.isAutoResumeStandby -> "Auto-Watch (${activeDraft.actualTrack.size})"
                                    activeDraft.actualTrack.isNotEmpty() -> "GPS Paused (${activeDraft.actualTrack.size})"
                                    else -> "Auto GPS Ready"
                                },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }

                        Button(
                            onClick = onNavigateToDriverProgress,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("open_driver_progress_button"),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.heroCardContainer,
                                contentColor = colors.onHeroPrimary
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Analytics,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "Driver Progress",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    val lastCrumb = activeDraft.actualTrack.lastOrNull()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.FiberManualRecord,
                                contentDescription = null,
                                tint = when {
                                    activeDraft.isRecordingGps -> colors.dangerAccent
                                    activeDraft.isTrackCombined -> colors.deliveredAccent
                                    else -> colors.accent
                                },
                                modifier = Modifier.size(10.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = gpsStatusMessage,
                                color = colors.onHeroMuted,
                                fontSize = 10.sp,
                                maxLines = 1
                            )
                        }
                        if (lastCrumb != null) {
                            Spacer(modifier = Modifier.width(6.dp))
                            val speedText = if (preferences.useKmh) {
                                "${lastCrumb.speedKmh.toInt()} / ${(lastCrumb.speedLimitMph * 1.60934f).toInt()} km/h"
                            } else {
                                "${lastCrumb.speedMph.toInt()} / ${lastCrumb.speedLimitMph.toInt()} mph"
                            }
                            Text(
                                text = speedText,
                                color = if (lastCrumb.isSpeeding) colors.dangerBorder else colors.accent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                    }
                }
            }
        }

        // Quick-Action Next Customer Card directly beneath Driver Pace HUD for fast completion & navigation
        if (nextStop != null) {
            item(key = "next_stop_quick_action") {
                NextStopQuickActionCard(
                    stop = nextStop,
                    stopNumber = nextStopIndex + 1,
                    isNavigatingNow = activeDraft.isRecordingGps && activeDraft.activeNavigatingStopId == nextStop.id,
                    onOpenDetail = { onNavigateToStopDetail(nextStop) },
                    onNavigate = { triggerNavigateWithAutoGps(nextStop) },
                    onCompleteDelivery = {
                        haptics.onMarkDoneClick(nextStop.delivered)
                        viewModel.markStopDelivered(nextStop.id)
                    }
                )
            }
        } else if (activeDraft.stops.isNotEmpty()) {
            item(key = "all_stops_completed_banner") {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("next_stop_all_completed_banner"),
                    shape = RoundedCornerShape(12.dp),
                    color = colors.deliveredBg,
                    border = BorderStroke(1.dp, colors.deliveredAccent.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "All Delivered",
                            tint = colors.deliveredAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "All ${activeDraft.stops.size} deliveries completed!",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.deliveredAccent
                        )
                    }
                }
            }
        }

        // Quick-Finder Bar & View Mode Toggle
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { viewModel.setSearchQuery(it) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("quick_finder_search_input"),
                    placeholder = { Text("Quick-Find: name, address, order #, drop #", fontSize = 13.sp) },
                    leadingIcon = {
                        Icon(imageVector = Icons.Default.Search, contentDescription = "Search", tint = colors.textMuted)
                    },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { viewModel.setSearchQuery("") }) {
                                Icon(imageVector = Icons.Default.Clear, contentDescription = "Clear")
                            }
                        }
                    } else null,
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.weight(1f)) {
                        SegmentedButton(
                            selected = viewMode == "list",
                            onClick = { viewMode = "list" },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
                        ) {
                            Icon(imageVector = Icons.Default.ViewList, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("List (${filteredStops.size})", fontSize = 12.sp)
                        }
                        SegmentedButton(
                            selected = viewMode == "map",
                            onClick = { viewMode = "map" },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
                        ) {
                            Icon(imageVector = Icons.Default.Map, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Route Map", fontSize = 12.sp)
                        }
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    OutlinedButton(
                        onClick = { showAddRolledModal = true },
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("active_route_add_delivery_button"),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, colors.brandPrimary),
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Add Delivery or Rolled Order",
                            tint = colors.brandPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Add Drop",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.brandPrimary
                        )
                    }
                }
            }
        }

        // Alternative Routes Switcher (Fastest / Shortest / Original - preserves delivered stops)
        if (activeDraft.alternativeRoutes.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(activeDraft.alternativeRoutes, key = { it.id }) { opt ->
                            FilterChip(
                                selected = activeDraft.selectedAlternativeId == opt.id,
                                onClick = { viewModel.selectAlternative(opt.id) },
                                label = {
                                    Text(
                                        "${opt.badge} · ${RoutingService.formatDistance(opt.distanceMeters)}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = colors.brandPrimary,
                                    selectedLabelColor = colors.onBrandPrimary,
                                    labelColor = colors.textPrimary
                                ),
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            )
                        }
                    }
                    Text(
                        text = "Completed deliveries remain marked when switching route mode",
                        fontSize = 10.sp,
                        color = colors.textMuted
                    )
                }
            }
        }

        // Quick Start / End Point Controls so driver can add or edit Start Depot & End Return anytime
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
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("active_set_start_point_button"),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(
                        1.dp,
                        if (activeDraft.startStop != null) Color(0xFF0F766E) else colors.borderSubtle
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Warehouse,
                        contentDescription = null,
                        tint = if (activeDraft.startStop != null) Color(0xFF0F766E) else colors.brandPrimary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = activeDraft.startStop?.let { "Start: ${it.name.take(14)}" } ?: "+ Set Start",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (activeDraft.startStop != null) colors.textPrimary else colors.brandPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = { showStartEndModal = false },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("active_set_end_point_button"),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(
                        1.dp,
                        if (activeDraft.endStop != null) Color(0xFF4338CA) else colors.borderSubtle
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Home,
                        contentDescription = null,
                        tint = if (activeDraft.endStop != null) Color(0xFF4338CA) else colors.brandPrimary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = activeDraft.endStop?.let { "End: ${it.name.take(14)}" } ?: "+ Set End",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (activeDraft.endStop != null) colors.textPrimary else colors.brandPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // INTERACTIVE MAP VIEW (Road-following route + traffic overlay + street tiles)
        if (viewMode == "map") {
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

            item {
                Text(
                    text = "DELIVERIES ON ROUTE (${filteredStops.size})",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp,
                    modifier = Modifier.testTag("map_view_deliveries_header")
                )
            }
        }

        // START POINT CARD AT TOP OF DELIVERY DROPS (when Start Depot is set & not filtered out)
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

        // DELIVERY STOP CARDS (Shown in List View AND directly underneath Map View)
        itemsIndexed(filteredStops, key = { _, stop -> stop.id }) { index, stop ->
            val routeOrderIndex = activeDraft.stops.indexOfFirst { it.id == stop.id }.let { if (it >= 0) it else index }
            val isCurrentlyNavigating = activeDraft.isRecordingGps && activeDraft.activeNavigatingStopId == stop.id
            val isFocusedOnMap = viewMode == "map" && selectedMapStopId == stop.id
            val isNextStop = stop.id == nextStopId
            StopRowCard(
                stop = stop,
                index = routeOrderIndex,
                isNextStop = isNextStop,
                isNavigatingNow = isCurrentlyNavigating,
                isMapFocused = isFocusedOnMap,
                showFocusOnMapButton = viewMode == "map" && stop.latitude != null && stop.longitude != null,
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
                onNavigateToLocation = {
                    triggerNavigateWithAutoGps(stop)
                }
            )
        }

        // END POINT CARD AT BOTTOM OF DELIVERY DROPS (when End Return Point is set & not filtered out)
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

@OptIn(ExperimentalLayoutApi::class)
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
    val cardContainer = when {
        stop.delivered -> colors.deliveredBg
        else -> colors.cardSurface
    }
    val cardBorderWidth = if (isNextStop || isNavigatingNow || isMapFocused) 2.dp else 1.dp
    val cardBorderColor = when {
        isMapFocused -> colors.warningAccent
        isNavigatingNow -> colors.navAccent
        isNextStop -> colors.brandPrimary
        stop.delivered -> colors.deliveredAccent
        else -> colors.borderSubtle
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onTapCard() }
            .testTag("stop_item_card_${stop.id}"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = cardContainer),
        border = BorderStroke(cardBorderWidth, cardBorderColor)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            if (isNextStop && !stop.delivered) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(colors.brandPrimary)
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                            .testTag("next_stop_badge_${stop.id}")
                    ) {
                        Text(
                            text = "NEXT STOP",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            color = colors.onBrandPrimary,
                            letterSpacing = 0.7.sp
                        )
                    }
                    if (isNavigatingNow) {
                        Text(
                            text = "GPS RECORDING ACTIVE",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            color = colors.navAccent
                        )
                    }
                }
            }

            // Top Row: Drop Number, Name/Order, High-Contrast ETA Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (stop.delivered) colors.deliveredAccent else colors.brandPrimary),
                    contentAlignment = Alignment.Center
                ) {
                    if (stop.delivered) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Delivered",
                            tint = colors.onDelivered,
                            modifier = Modifier.size(18.dp)
                        )
                    } else {
                        Text(
                            text = "${index + 1}",
                            color = colors.onBrandPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stop.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    val origDrop = stop.dropNumber ?: stop.sourceSequence.takeIf { it > 0 }?.toString()
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (!origDrop.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = colors.accentContainer
                            ) {
                                Text(
                                    text = "Drop #$origDrop",
                                    color = colors.onAccentContainer,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                        .testTag("stop_original_drop_${stop.id}")
                                )
                            }
                        }
                        if (!stop.orderId.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = colors.cardSurfaceVariant
                            ) {
                                Text(
                                    text = "Order #${stop.orderId}",
                                    color = colors.textMuted,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                        .testTag("stop_order_id_${stop.id}")
                                )
                            }
                        }
                        if (stop.isRolledOrder) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color(0xFFFEF3C7),
                                border = BorderStroke(1.dp, Color(0xFFF59E0B)),
                                modifier = Modifier.testTag("active_stop_rolled_badge_${stop.id}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Replay,
                                        contentDescription = null,
                                        tint = Color(0xFFD97706),
                                        modifier = Modifier.size(10.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = "ROLLED ORDER",
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.Black,
                                        color = Color(0xFF92400E)
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                // High-contrast ETA Pill (especially elevated on Next Stop)
                val etaText = stop.estimatedArrival ?: "09:00"
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            when {
                                stop.delivered -> colors.deliveredAccent.copy(alpha = 0.16f)
                                isNextStop -> colors.etaPillBg
                                else -> colors.cardSurfaceVariant
                            }
                        )
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("stop_eta_badge_${stop.id}")
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (stop.delivered) Icons.Default.CheckCircle else Icons.Default.AccessTime,
                            contentDescription = null,
                            tint = when {
                                stop.delivered -> colors.deliveredAccent
                                isNextStop -> colors.etaPillText
                                else -> colors.textPrimary
                            },
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (stop.delivered) "DONE" else "ETA $etaText",
                            fontSize = if (isNextStop && !stop.delivered) 13.sp else 12.sp,
                            fontWeight = FontWeight.Black,
                            color = when {
                                stop.delivered -> colors.deliveredAccent
                                isNextStop -> colors.etaPillText
                                else -> colors.textPrimary
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Address line
            Text(
                text = stop.address,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textPrimary,
                fontSize = 13.sp,
                maxLines = 2
            )

            if (stop.geocodeStatus == GeocodeStatus.NOT_FOUND && stop.latitude == null) {
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = colors.dangerBg,
                    border = BorderStroke(1.dp, colors.dangerBorder)
                ) {
                    Text(
                        text = "Location unverified — tap card to edit address",
                        color = colors.dangerText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            // Prominent Customer Requested Time Slot Card
            stop.timeWindow?.let { win ->
                val statusColor = when (stop.windowStatus) {
                    "late" -> colors.warningAccent
                    "on-time" -> colors.deliveredAccent
                    else -> colors.slotCardAccent
                }
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = colors.slotCardBg,
                    border = BorderStroke(1.5.dp, colors.slotCardBorder)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(colors.slotCardAccent),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AccessTime,
                                        contentDescription = null,
                                        tint = colors.cardSurface,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "CUSTOMER BOOKED TIME SLOT",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = colors.slotCardAccent,
                                    letterSpacing = 0.6.sp
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(statusColor.copy(alpha = 0.16f))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = if (stop.windowStatus == "late") "⚠ LATE" else if (stop.windowStatus == "on-time") "✓ ON-TIME" else "FLEXIBLE",
                                    color = statusColor,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Black
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom
                        ) {
                            Text(
                                text = win.label ?: "${win.startTime} – ${win.endTime}",
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Black,
                                color = colors.slotCardText
                            )

                            Text(
                                text = "ETA ${stop.estimatedArrival ?: "09:00"}",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Black,
                                color = colors.slotCardText
                            )
                        }
                    }
                }
            }

            if (isNavigatingNow) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.FiberManualRecord,
                        contentDescription = null,
                        tint = colors.dangerAccent,
                        modifier = Modifier.size(10.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Background GPS & speed recording active for this delivery",
                        color = colors.navAccent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            } else if (stop.delivered && !stop.deliveredAt.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "✓ Completed at ${stop.deliveredAt}",
                    color = colors.deliveredAccent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // One-Handed Thumb Action Row: Navigate + Prominent 'Mark Done' + Call (+ Map Focus)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onNavigateToLocation,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                        .testTag("navigate_stop_button_${stop.id}"),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isNavigatingNow) colors.navAccent else colors.brandPrimary,
                        contentColor = colors.onBrandPrimary
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Icon(imageVector = Icons.Default.Navigation, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = if (isNavigatingNow) "GPS On" else "Navigate",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }

                // Prominent One-Handed Thumb 'Mark Done' Button (positioned naturally in thumb sweep)
                if (!stop.delivered) {
                    Button(
                        onClick = onToggleDelivered,
                        modifier = Modifier
                            .weight(1.15f)
                            .height(52.dp)
                            .testTag("mark_done_button_${stop.id}"),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.deliveredAccent,
                            contentColor = colors.onDelivered
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Mark Done",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "Mark Done",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Black,
                            maxLines = 1
                        )
                    }
                } else {
                    OutlinedButton(
                        onClick = onToggleDelivered,
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .testTag("mark_done_button_${stop.id}"),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.5.dp, colors.deliveredAccent),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.deliveredAccent),
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Undo Completed",
                            tint = colors.deliveredAccent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "Completed",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }

                val canCall = stop.phone.isNotBlank() && stop.phone != "N/A"
                IconButton(
                    onClick = onCallCustomer,
                    enabled = canCall,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.cardSurfaceVariant)
                        .border(1.dp, colors.borderSubtle, RoundedCornerShape(12.dp))
                        .testTag("call_stop_button_${stop.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.Phone,
                        contentDescription = "Call Customer",
                        tint = if (canCall) colors.brandPrimary else colors.textMuted.copy(alpha = 0.5f),
                        modifier = Modifier.size(18.dp)
                    )
                }

                if (showFocusOnMapButton) {
                    IconButton(
                        onClick = onFocusOnMap,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.cardSurfaceVariant)
                            .border(1.dp, colors.borderSubtle, RoundedCornerShape(12.dp))
                            .testTag("focus_map_stop_${stop.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.MyLocation,
                            contentDescription = "View Drop on Map",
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
fun NextStopQuickActionCard(
    stop: DeliveryStop,
    stopNumber: Int,
    isNavigatingNow: Boolean,
    onOpenDetail: () -> Unit,
    onNavigate: () -> Unit,
    onCompleteDelivery: () -> Unit
) {
    val colors = RouteTheme.colors
    val paperDrop = stop.dropNumber?.takeIf { it.isNotBlank() }
        ?: stop.sourceSequence.takeIf { it > 0 }?.toString()

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("next_stop_quick_action_card"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        border = BorderStroke(
            1.5.dp,
            if (isNavigatingNow) colors.navAccent else colors.brandPrimary.copy(alpha = 0.55f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Top Meta Row: Next Stop sequence, optional rolled badge, and ETA/timeslot
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = colors.accentContainer
                    ) {
                        Text(
                            text = if (paperDrop != null) "NEXT #$stopNumber · Drop #$paperDrop" else "NEXT STOP #$stopNumber",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = colors.onAccentContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    if (stop.isRolledOrder) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color(0xFFFEF3C7),
                            border = BorderStroke(1.dp, Color(0xFFF59E0B))
                        ) {
                            Text(
                                text = "ROLLED",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Black,
                                color = Color(0xFF92400E),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                            )
                        }
                    }
                    if (isNavigatingNow) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = colors.navAccent.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = "NAVIGATING",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.navAccent,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                            )
                        }
                    }
                }

                val tw = stop.timeWindow
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.AccessTime,
                        contentDescription = if (tw != null) "Booked Time Slot" else "Estimated Arrival",
                        tint = colors.brandPrimary,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (tw != null) "${tw.startTime}-${tw.endTime}" else "ETA ${stop.estimatedArrival ?: "--:--"}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.brandPrimary
                    )
                }
            }

            // Customer Name & Full Address (clickable to inspect stop detail)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onOpenDetail() }
                    .padding(vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = stop.name.ifBlank { "Customer #$stopNumber" },
                    fontSize = 16.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("next_stop_quick_name")
                )
                Text(
                    text = stop.address,
                    fontSize = 12.5.sp,
                    color = colors.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 16.sp,
                    modifier = Modifier.testTag("next_stop_quick_address")
                )
            }

            // 2 Quick Action Buttons: Navigate to Customer & Complete Delivery
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onNavigate,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("next_stop_quick_navigate_button"),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isNavigatingNow) colors.navAccent else colors.brandPrimary,
                        contentColor = colors.onBrandPrimary
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Navigation,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isNavigatingNow) "GPS On" else "Navigate",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }

                Button(
                    onClick = onCompleteDelivery,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("next_stop_quick_complete_button"),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.deliveredAccent,
                        contentColor = colors.onDelivered
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Complete",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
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
    val badgeColor = if (isStart) Color(0xFF0F766E) else Color(0xFF4338CA)
    val badgeText = if (isStart) "S" else "E"
    val roleLabel = if (isStart) "START POINT · ORIGIN DEPOT" else "END POINT · RETURN DEPOT"

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(if (isStart) "active_start_depot_card" else "active_end_depot_card"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
        border = BorderStroke(1.5.dp, badgeColor.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(badgeColor),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = badgeText,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Black
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = roleLabel,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = badgeColor,
                        letterSpacing = 0.6.sp
                    )
                    Text(
                        text = depot.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(badgeColor.copy(alpha = 0.14f))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.AccessTime,
                            contentDescription = null,
                            tint = badgeColor,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = timeLabel,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Black,
                            color = badgeColor
                        )
                    }
                }
            }

            Text(
                text = depot.address,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textPrimary,
                fontSize = 13.sp,
                maxLines = 2
            )

            if (depot.geocodeStatus == GeocodeStatus.NOT_FOUND && depot.latitude == null) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = colors.dangerBg,
                    border = BorderStroke(1.dp, colors.dangerBorder)
                ) {
                    Text(
                        text = "Depot location unverified — tap Edit to refine address",
                        color = colors.dangerText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onNavigate,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag(if (isStart) "navigate_start_depot_button" else "navigate_end_depot_button"),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = badgeColor,
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp)
                ) {
                    Icon(imageVector = Icons.Default.Navigation, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isStart) "Navigate to Start" else "Navigate to Return",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }

                OutlinedButton(
                    onClick = onEdit,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag(if (isStart) "edit_start_depot_button" else "edit_end_depot_button"),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, colors.borderSubtle),
                    contentPadding = PaddingValues(horizontal = 12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = if (isStart) "Edit Start Point" else "Edit End Point",
                        tint = colors.brandPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Edit",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.brandPrimary
                    )
                }
            }
        }
    }
}
