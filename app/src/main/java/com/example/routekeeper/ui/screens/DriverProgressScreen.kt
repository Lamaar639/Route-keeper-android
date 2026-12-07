package com.example.routekeeper.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.routekeeper.data.service.RoutingService
import com.example.routekeeper.ui.components.LeafletRouteMapView
import com.example.routekeeper.ui.components.UniformCard
import com.example.routekeeper.ui.components.UniformHeroTopBand
import com.example.routekeeper.ui.components.UniformPillOption
import com.example.routekeeper.ui.components.UniformSectionHeader
import com.example.routekeeper.ui.components.UniformStatusPill
import com.example.routekeeper.ui.theme.RouteTheme
import com.example.routekeeper.ui.viewmodel.RouteViewModel
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
fun DriverProgressScreen(
    viewModel: RouteViewModel,
    onNavigateBack: () -> Unit
) {
    val summary by viewModel.driverProgressSummary.collectAsState()
    val preferences by viewModel.preferences.collectAsState()
    val gpsStatusMessage by viewModel.gpsStatusMessage.collectAsState()
    val colors = RouteTheme.colors

    var logFilter by remember { mutableStateOf("all") } // "all" or "speeding"

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        val granted = perms[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            viewModel.startRouteTracking()
        }
    }

    val useKmh = preferences.useKmh
    val speedUnit = if (useKmh) "km/h" else "mph"
    fun formatSpeed(mph: Float): String {
        val valDisplay = if (useKmh) (mph * 1.60934f) else mph
        return "${valDisplay.roundToInt()} $speedUnit"
    }

    val displayedBreadcrumbs = remember(summary.actualTrack, logFilter) {
        val list = if (logFilter == "speeding") {
            summary.actualTrack.filter { it.isSpeeding || it.speedMph > it.speedLimitMph }
        } else {
            summary.actualTrack
        }
        list.reversed()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvasBg)
    ) {
        UniformHeroTopBand(
            title = "Driver Progress",
            subtitle = summary.routeName.ifBlank { "Route Telemetry" },
            onNavigateBack = onNavigateBack,
            backTestTag = "driver_progress_back_button",
            trailingActions = {
                Surface(
                    onClick = {
                        viewModel.openVideoExportDialog(
                            targetRouteId = if (summary.isActiveRoute) null else summary.routeId,
                            preferActualTrack = true
                        )
                    },
                    shape = CircleShape,
                    color = colors.accent,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 40.dp)
                        .testTag("export_incident_video_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Movie,
                            contentDescription = null,
                            tint = colors.onAccent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Export Video",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.onAccent
                        )
                    }
                }
            }
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("driver_progress_screen"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 52.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Live GPS Control Card (for active route)
            if (summary.isActiveRoute) {
                item {
                    UniformCard(
                        cornerRadius = 18.dp,
                        containerColor = if (summary.isRecordingGps) colors.heroCardBg else colors.cardSurface,
                        borderColor = if (summary.isRecordingGps) colors.heroCardBg else colors.borderSubtle,
                        contentPadding = PaddingValues(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.FiberManualRecord,
                                        contentDescription = null,
                                        tint = when {
                                            summary.isRecordingGps -> colors.dangerAccent
                                            summary.isTrackCombined -> colors.deliveredAccent
                                            summary.isAutoResumeStandby -> colors.accent
                                            else -> colors.textMuted
                                        },
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = when {
                                            summary.isRecordingGps -> "BACKGROUND GPS RECORDING (${preferences.gpsIntervalSeconds}s)"
                                            summary.isTrackCombined -> "ALL SEGMENTS COMBINED"
                                            summary.isAutoResumeStandby -> "AT STOP · AUTO-START ON DEPARTURE"
                                            else -> "GPS PAUSED BETWEEN STOPS"
                                        },
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = when {
                                            summary.isRecordingGps -> colors.accent
                                            summary.isTrackCombined -> colors.deliveredAccent
                                            summary.isAutoResumeStandby -> colors.accent
                                            else -> colors.textMuted
                                        }
                                    )
                                }
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = "${summary.actualTrack.size} GPS points · ${summary.segmentCount} segment(s) · $gpsStatusMessage",
                                    fontSize = 11.5.sp,
                                    color = if (summary.isRecordingGps) colors.onHeroMuted else colors.textMuted
                                )
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            if (summary.isRecordingGps) {
                                Button(
                                    onClick = { viewModel.stopRouteTracking() },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.dangerAccent,
                                        contentColor = Color.White
                                    ),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 46.dp)
                                        .testTag("progress_pause_gps_button")
                                ) {
                                    Icon(imageVector = Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Pause", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            } else {
                                Button(
                                    onClick = {
                                        if (viewModel.hasLocationPermission()) {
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
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.brandPrimary,
                                        contentColor = colors.onBrandPrimary
                                    ),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 46.dp)
                                        .testTag("progress_resume_gps_button")
                                ) {
                                    Icon(imageVector = Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Resume GPS", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            // Actual Route Taken vs Planned Route Map Plot
            item {
                LeafletRouteMapView(
                    stops = summary.stops,
                    plannedPath = summary.plannedPath,
                    actualTrack = summary.actualTrack,
                    activeNavigatingStopId = summary.activeNavigatingStopId,
                    startStop = summary.startStop,
                    endStop = summary.endStop,
                    waitStops = summary.waitStops,
                    isRecordingGps = summary.isRecordingGps,
                    mapTitle = "ACTUAL ROUTE DRIVEN VS PLANNED",
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("driver_progress_map_card")
                )
            }

            // Telemetry Summary Metrics
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TelemetryMetricCard(
                        modifier = Modifier.weight(1f),
                        label = "ACTUAL DRIVEN",
                        value = if (summary.actualTrack.size >= 2) {
                            RoutingService.formatDistance(summary.actualDistanceMeters)
                        } else "0 m",
                        sub = "Planned: ${RoutingService.formatDistance(summary.plannedDistanceMeters)}",
                        isAlert = false
                    )
                    TelemetryMetricCard(
                        modifier = Modifier.weight(1f),
                        label = "PEAK SPEED",
                        value = formatSpeed(summary.maxSpeedMph),
                        sub = "Avg: ${formatSpeed(summary.avgSpeedMph)}",
                        isAlert = summary.speedingEventsCount > 0
                    )
                    TelemetryMetricCard(
                        modifier = Modifier.weight(1f),
                        label = "SPEEDING",
                        value = "${summary.speedingEventsCount}",
                        sub = if (summary.latestRoadName != null) "OSM: ${summary.latestRoadName}" else "OSM Road Limits",
                        isAlert = summary.speedingEventsCount > 0
                    )
                }
            }

            // Speed Over Time Timeline Graph
            item {
                UniformCard(
                    cornerRadius = 18.dp,
                    contentPadding = PaddingValues(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        UniformSectionHeader("SPEED TIMELINE (${preferences.gpsIntervalSeconds}S · OSM LIMITS)")
                        if (summary.speedingEventsCount > 0) {
                            UniformStatusPill(
                                text = "${summary.speedingEventsCount} Over Limit",
                                containerColor = colors.dangerBg,
                                contentColor = colors.dangerAccent,
                                borderColor = colors.dangerBorder,
                                leadingIcon = Icons.Default.Warning
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.canvasBg)
                            .padding(12.dp)
                    ) {
                        if (summary.actualTrack.size < 2) {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(
                                    text = "Speed timeline will appear once 2+ GPS samples are recorded",
                                    fontSize = 11.sp,
                                    color = colors.textMuted
                                )
                            }
                        } else {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val track = summary.actualTrack
                                val maxLimit = max(track.maxOf { it.speedLimitMph }, summary.speedLimitMph)
                                val maxY = max(maxLimit * 1.35f, track.maxOf { it.speedMph } + 8f)

                                val limitPath = Path()
                                track.forEachIndexed { idx, crumb ->
                                    val x = (idx.toFloat() / max(1, track.size - 1)) * size.width
                                    val y = size.height - (crumb.speedLimitMph / maxY) * size.height
                                    if (idx == 0) limitPath.moveTo(x, y) else limitPath.lineTo(x, y)
                                }
                                drawPath(
                                    path = limitPath,
                                    color = colors.dangerAccent.copy(alpha = 0.72f),
                                    style = Stroke(
                                        width = 2.dp.toPx(),
                                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
                                    )
                                )

                                val path = Path()
                                track.forEachIndexed { idx, crumb ->
                                    val x = (idx.toFloat() / max(1, track.size - 1)) * size.width
                                    val y = size.height - (crumb.speedMph / maxY) * size.height
                                    if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                                }
                                drawPath(
                                    path = path,
                                    color = colors.brandPrimary,
                                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                                )

                                track.forEachIndexed { idx, crumb ->
                                    val x = (idx.toFloat() / max(1, track.size - 1)) * size.width
                                    val y = size.height - (crumb.speedMph / maxY) * size.height
                                    if (crumb.isSpeeding || crumb.speedMph > crumb.speedLimitMph) {
                                        drawCircle(color = colors.dangerAccent, radius = 4.5.dp.toPx(), center = Offset(x, y))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Speed Log Filter Header
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    UniformSectionHeader("GPS SPEED LOG (${displayedBreadcrumbs.size})")

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        UniformPillOption(
                            label = "All",
                            selected = logFilter == "all",
                            onClick = { logFilter = "all" }
                        )
                        UniformPillOption(
                            label = "Speeding (${summary.speedingEventsCount})",
                            selected = logFilter == "speeding",
                            onClick = { logFilter = "speeding" }
                        )
                    }
                }
            }

            if (displayedBreadcrumbs.isEmpty()) {
                item {
                    UniformCard(
                        cornerRadius = 18.dp,
                        contentPadding = PaddingValues(16.dp)
                    ) {
                        Text(
                            text = if (logFilter == "speeding") "No speeding events recorded above detected OpenStreetMap road limits."
                            else "No GPS speed logs recorded yet.",
                            fontSize = 12.sp,
                            color = colors.textMuted
                        )
                    }
                }
            } else {
                items(displayedBreadcrumbs, key = { it.id }) { crumb ->
                    val isOver = crumb.isSpeeding || crumb.speedMph > crumb.speedLimitMph
                    val roadLabel = crumb.roadName?.let { "$it · ${crumb.speedLimitSource}" } ?: crumb.speedLimitSource
                    UniformCard(
                        cornerRadius = 16.dp,
                        containerColor = if (isOver) colors.dangerBg else colors.cardSurface,
                        borderColor = if (isOver) colors.dangerBorder else colors.borderSubtle,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = crumb.timeLabel,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = roadLabel,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.brandPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${"%.5f".format(crumb.latitude)}, ${"%.5f".format(crumb.longitude)}",
                                    fontSize = 10.sp,
                                    color = colors.textMuted
                                )
                            }

                            Column(horizontalAlignment = Alignment.End) {
                                val primarySpeedText = if (useKmh) {
                                    "${crumb.speedKmh.roundToInt()} km/h (${crumb.speedMph.roundToInt()} mph)"
                                } else {
                                    "${crumb.speedMph.roundToInt()} mph (${crumb.speedKmh.roundToInt()} km/h)"
                                }
                                val displaySpeed = if (useKmh) crumb.speedKmh else crumb.speedMph
                                val displayLimit = if (useKmh) crumb.speedLimitMph * 1.60934f else crumb.speedLimitMph
                                val overDelta = (displaySpeed - displayLimit).roundToInt().coerceAtLeast(1)

                                Text(
                                    text = primarySpeedText,
                                    fontWeight = FontWeight.Black,
                                    fontSize = 13.sp,
                                    color = if (isOver) colors.dangerText else colors.brandPrimary
                                )
                                Text(
                                    text = if (isOver) {
                                        "+$overDelta $speedUnit OVER OSM ${formatSpeed(crumb.speedLimitMph)}"
                                    } else {
                                        "Within OSM ${formatSpeed(crumb.speedLimitMph)}"
                                    },
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isOver) colors.dangerAccent else colors.deliveredAccent
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryMetricCard(
    modifier: Modifier = Modifier,
    label: String,
    value: String,
    sub: String,
    isAlert: Boolean
) {
    val colors = RouteTheme.colors
    UniformCard(
        modifier = modifier,
        cornerRadius = 18.dp,
        containerColor = if (isAlert) colors.dangerBg else colors.cardSurface,
        borderColor = if (isAlert) colors.dangerBorder else colors.borderSubtle,
        contentPadding = PaddingValues(12.dp)
    ) {
        Text(
            text = label,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            color = if (isAlert) colors.dangerText else colors.textMuted,
            maxLines = 1
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = value,
            fontSize = 15.sp,
            fontWeight = FontWeight.Black,
            color = if (isAlert) colors.dangerAccent else colors.brandPrimary,
            maxLines = 1
        )
        Text(
            text = sub,
            fontSize = 10.sp,
            color = colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
