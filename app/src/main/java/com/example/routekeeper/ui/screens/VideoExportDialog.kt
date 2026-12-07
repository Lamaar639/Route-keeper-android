package com.example.routekeeper.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.routekeeper.data.model.VideoExportSettings
import com.example.routekeeper.ui.components.UniformCard
import com.example.routekeeper.ui.components.UniformPillOption
import com.example.routekeeper.ui.components.UniformSectionHeader
import com.example.routekeeper.ui.components.UniformSwitchRow
import com.example.routekeeper.ui.theme.RouteTheme
import com.example.routekeeper.ui.viewmodel.RouteViewModel
import kotlin.math.roundToInt

@Composable
fun VideoExportDialog(
    viewModel: RouteViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val settings by viewModel.videoExportSettings.collectAsState()
    val preferences by viewModel.preferences.collectAsState()
    val isExporting by viewModel.isExportingVideo.collectAsState()
    val exportProgress by viewModel.videoExportProgress.collectAsState()
    val exportStage by viewModel.videoExportStage.collectAsState()
    val exportedResult by viewModel.exportedVideoResult.collectAsState()
    val exportError by viewModel.videoExportError.collectAsState()
    val isSavingToGallery by viewModel.isSavingToGallery.collectAsState()
    val savedToGallerySuccess by viewModel.savedToGalleryStatus.collectAsState()
    val colors = RouteTheme.colors

    val sampleCount = viewModel.getTargetActualTrackSampleCount()
    val hasActualTrack = sampleCount >= 2

    Dialog(
        onDismissRequest = { if (!isExporting) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 540.dp)
                .fillMaxHeight(0.89f)
                .clip(RoundedCornerShape(24.dp))
                .testTag("video_export_dialog"),
            color = colors.canvasBg,
            tonalElevation = 8.dp,
            border = BorderStroke(1.dp, colors.borderSubtle)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 16.dp)
            ) {
                // Top-right close icon row + Clean Hero Header
                Box(modifier = Modifier.fillMaxWidth()) {
                    if (!isExporting) {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(48.dp)
                                .testTag("close_video_export_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close",
                                tint = colors.textPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp, end = 44.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.heroCardBg),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Videocam,
                                contentDescription = "Export Route Video",
                                tint = colors.onHeroPrimary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Export Route MP4 Video",
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                color = colors.textPrimary
                            )
                            Text(
                                text = "Telemetry Overlays & Incident Review",
                                fontSize = 12.sp,
                                color = colors.textMuted
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Scrollable cards
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Live Progress Card
                    if (isExporting) {
                        item {
                            UniformCard(
                                cornerRadius = 18.dp,
                                containerColor = colors.heroCardBg,
                                borderColor = colors.heroCardBg,
                                contentPadding = PaddingValues(16.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "ENCODING MP4 ROUTE VIDEO",
                                        color = colors.accent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "${(exportProgress * 100).toInt()}%",
                                        color = colors.onHeroPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Spacer(modifier = Modifier.height(10.dp))
                                LinearProgressIndicator(
                                    progress = { exportProgress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(8.dp)
                                        .clip(CircleShape),
                                    color = colors.accent,
                                    trackColor = colors.heroCardContainer
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = exportStage,
                                    color = colors.onHeroMuted,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }

                    // Error Card
                    if (exportError != null) {
                        item {
                            UniformCard(
                                cornerRadius = 18.dp,
                                containerColor = colors.dangerBg,
                                borderColor = colors.dangerBorder,
                                contentPadding = PaddingValues(14.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.Warning,
                                        contentDescription = "Export Error",
                                        tint = colors.dangerAccent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = exportError ?: "Export failed",
                                        color = colors.dangerText,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }

                    // Exported Result Card
                    exportedResult?.let { result ->
                        item {
                            val speedDisplay = if (preferences.useKmh) {
                                "${(result.maxSpeedMph * 1.60934f).roundToInt()} km/h"
                            } else {
                                "${result.maxSpeedMph.roundToInt()} mph"
                            }
                            UniformCard(
                                modifier = Modifier.testTag("exported_video_result_card"),
                                cornerRadius = 18.dp,
                                containerColor = colors.deliveredBg,
                                borderColor = colors.deliveredAccent,
                                borderWidth = 1.5.dp,
                                contentPadding = PaddingValues(14.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "Export Ready",
                                        tint = colors.deliveredAccent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "MP4 Video Ready for Review",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = colors.textPrimary
                                    )
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = result.filename,
                                    fontSize = 11.5.sp,
                                    color = colors.textPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "${result.durationSeconds}s · ${result.sampleCount} telemetry pts · Peak $speedDisplay · ${result.speedingCount} speeding alerts",
                                    fontSize = 11.sp,
                                    color = colors.textMuted
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = { viewModel.saveExportedVideoToGallery() },
                                        enabled = !isSavingToGallery,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("save_video_gallery_button"),
                                        shape = CircleShape,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = colors.deliveredAccent,
                                            contentColor = colors.onDelivered
                                        )
                                    ) {
                                        Icon(imageVector = Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = when {
                                                isSavingToGallery -> "Saving..."
                                                savedToGallerySuccess == true -> "Saved"
                                                else -> "Save Gallery"
                                            },
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }

                                    OutlinedButton(
                                        onClick = { viewModel.shareExportedVideo(context) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("share_video_button"),
                                        shape = CircleShape,
                                        border = BorderStroke(1.dp, colors.brandPrimary)
                                    ) {
                                        Icon(imageVector = Icons.Default.Share, contentDescription = null, tint = colors.brandPrimary, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Share MP4", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = colors.brandPrimary)
                                    }
                                }
                                if (savedToGallerySuccess == true) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = "Saved to Movies/RouteKeeper in device gallery.",
                                        fontSize = 11.sp,
                                        color = colors.deliveredAccent,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                } else if (savedToGallerySuccess == false) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = "Could not save to gallery. Try Share MP4 instead.",
                                        fontSize = 11.sp,
                                        color = colors.dangerAccent
                                    )
                                }
                            }
                        }
                    }

                    // Card 1: VIDEO SOURCE
                    item {
                        UniformCard(
                            cornerRadius = 18.dp,
                            contentPadding = PaddingValues(14.dp)
                        ) {
                            UniformSectionHeader("VIDEO SOURCE")
                            Spacer(modifier = Modifier.height(10.dp))

                            val isActualSelected = settings.videoSource == "actual" && hasActualTrack
                            val isPlannedSelected = settings.videoSource == "planned" || !hasActualTrack

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                UniformPillOption(
                                    label = if (hasActualTrack) "Actual GPS Track ($sampleCount pts)" else "Actual GPS (0 pts)",
                                    selected = isActualSelected,
                                    enabled = !isExporting && hasActualTrack,
                                    onClick = { viewModel.updateVideoExportSettings(settings.copy(videoSource = "actual")) },
                                    modifier = Modifier
                                        .weight(1.35f)
                                        .testTag("video_source_actual_option")
                                )
                                UniformPillOption(
                                    label = "Planned Route",
                                    selected = isPlannedSelected,
                                    enabled = !isExporting,
                                    onClick = { viewModel.updateVideoExportSettings(settings.copy(videoSource = "planned")) },
                                    modifier = Modifier
                                        .weight(0.95f)
                                        .testTag("video_source_planned_option")
                                )
                            }

                            if (!hasActualTrack) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "Start GPS or tap Navigate on a stop to record speed & OSM road limits for Actual GPS export.",
                                    fontSize = 11.sp,
                                    color = colors.textMuted,
                                    lineHeight = 15.sp
                                )
                            }
                        }
                    }

                    // Card 2: ASPECT RATIO & QUALITY (Consolidated card matching screenshot)
                    item {
                        UniformCard(
                            cornerRadius = 18.dp,
                            contentPadding = PaddingValues(14.dp)
                        ) {
                            UniformSectionHeader("ASPECT RATIO & QUALITY")
                            Spacer(modifier = Modifier.height(10.dp))

                            Text(
                                text = "Aspect Ratios",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf("9:16", "16:9", "1:1").forEach { ratio ->
                                    UniformPillOption(
                                        label = ratio,
                                        selected = settings.aspectRatio == ratio,
                                        enabled = !isExporting,
                                        onClick = { viewModel.updateVideoExportSettings(settings.copy(aspectRatio = ratio)) }
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            Text(
                                text = "Resolutions",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf("720p", "1080p", "2.5k", "4K").forEach { resKey ->
                                    UniformPillOption(
                                        label = resKey,
                                        selected = settings.resolution == resKey,
                                        enabled = !isExporting,
                                        onClick = { viewModel.updateVideoExportSettings(settings.copy(resolution = resKey)) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("video_res_${resKey.lowercase().replace(".", "_")}")
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "Duration",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary
                                )
                                Slider(
                                    value = settings.durationSeconds.toFloat(),
                                    onValueChange = {
                                        viewModel.updateVideoExportSettings(
                                            settings.copy(durationSeconds = it.roundToInt().coerceIn(5, 60))
                                        )
                                    },
                                    valueRange = 5f..60f,
                                    modifier = Modifier.weight(1f),
                                    colors = SliderDefaults.colors(
                                        thumbColor = colors.brandPrimary,
                                        activeTrackColor = colors.brandPrimary,
                                        inactiveTrackColor = colors.borderSubtle
                                    ),
                                    enabled = !isExporting
                                )
                                Text(
                                    text = "${settings.durationSeconds}s",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                UniformPillOption(
                                    label = "Dynamic Follow",
                                    selected = settings.cameraMode == "dynamic-follow",
                                    enabled = !isExporting,
                                    onClick = { viewModel.updateVideoExportSettings(settings.copy(cameraMode = "dynamic-follow")) },
                                    modifier = Modifier.weight(1.1f)
                                )
                                UniformPillOption(
                                    label = "Overview",
                                    selected = settings.cameraMode == "overview",
                                    enabled = !isExporting,
                                    onClick = { viewModel.updateVideoExportSettings(settings.copy(cameraMode = "overview")) },
                                    modifier = Modifier.weight(0.9f)
                                )
                            }
                        }
                    }

                    // Card 3: HUD & MAP OVERLAYS
                    item {
                        UniformCard(
                            cornerRadius = 18.dp,
                            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                UniformSectionHeader("HUD & MAP OVERLAYS")
                                IconButton(
                                    onClick = {
                                        viewModel.updateVideoExportSettings(
                                            VideoExportSettings(
                                                videoSource = if (hasActualTrack) "actual" else "planned"
                                            )
                                        )
                                    },
                                    modifier = Modifier.size(48.dp),
                                    enabled = !isExporting
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.RestartAlt,
                                        contentDescription = "Reset Overlays",
                                        tint = colors.textMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            UniformSwitchRow(
                                label = "Speed Telemetry",
                                checked = settings.showSpeedTelemetry,
                                enabled = !isExporting,
                                onCheckedChange = { viewModel.updateVideoExportSettings(settings.copy(showSpeedTelemetry = it)) }
                            )
                            HorizontalDivider(color = colors.borderSubtle.copy(alpha = 0.55f))
                            UniformSwitchRow(
                                label = "Speedometer Dial",
                                checked = settings.showSpeedometer,
                                enabled = !isExporting,
                                onCheckedChange = { viewModel.updateVideoExportSettings(settings.copy(showSpeedometer = it)) }
                            )
                            HorizontalDivider(color = colors.borderSubtle.copy(alpha = 0.55f))
                            UniformSwitchRow(
                                label = "Cockpit HUD",
                                checked = settings.showCockpitHud,
                                enabled = !isExporting,
                                onCheckedChange = { viewModel.updateVideoExportSettings(settings.copy(showCockpitHud = it)) }
                            )
                            HorizontalDivider(color = colors.borderSubtle.copy(alpha = 0.55f))
                            UniformSwitchRow(
                                label = "Stop Pins & Names",
                                checked = settings.showStopPins,
                                enabled = !isExporting,
                                onCheckedChange = { viewModel.updateVideoExportSettings(settings.copy(showStopPins = it)) }
                            )
                            HorizontalDivider(color = colors.borderSubtle.copy(alpha = 0.55f))
                            UniformSwitchRow(
                                label = "Customer Addresses",
                                checked = settings.showStopNames,
                                enabled = !isExporting,
                                onCheckedChange = { viewModel.updateVideoExportSettings(settings.copy(showStopNames = it)) }
                            )
                            HorizontalDivider(color = colors.borderSubtle.copy(alpha = 0.55f))
                            UniformSwitchRow(
                                label = "Booked Time Slot Badges",
                                checked = settings.showTimeWindows,
                                enabled = !isExporting,
                                onCheckedChange = { viewModel.updateVideoExportSettings(settings.copy(showTimeWindows = it)) }
                            )
                            HorizontalDivider(color = colors.borderSubtle.copy(alpha = 0.55f))
                            UniformSwitchRow(
                                label = "Speed-Coded GPS Trail",
                                checked = settings.showTrail,
                                enabled = !isExporting,
                                onCheckedChange = { viewModel.updateVideoExportSettings(settings.copy(showTrail = it)) }
                            )
                            HorizontalDivider(color = colors.borderSubtle.copy(alpha = 0.55f))
                            UniformSwitchRow(
                                label = "Delivery Van & Headlights",
                                checked = settings.showVan,
                                enabled = !isExporting,
                                onCheckedChange = { viewModel.updateVideoExportSettings(settings.copy(showVan = it)) }
                            )
                            HorizontalDivider(color = colors.borderSubtle.copy(alpha = 0.55f))
                            UniformSwitchRow(
                                label = "Timeline Scrub Bar",
                                checked = settings.showScrubBar,
                                enabled = !isExporting,
                                onCheckedChange = { viewModel.updateVideoExportSettings(settings.copy(showScrubBar = it)) }
                            )
                            HorizontalDivider(color = colors.borderSubtle.copy(alpha = 0.55f))
                            UniformSwitchRow(
                                label = "RouteKeeper Watermark",
                                checked = settings.showWatermark,
                                enabled = !isExporting,
                                onCheckedChange = { viewModel.updateVideoExportSettings(settings.copy(showWatermark = it)) }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Pinned Full-Width Pill Bottom CTA
                if (isExporting) {
                    Button(
                        onClick = { viewModel.closeVideoExportDialog() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("cancel_video_export_button"),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.dangerAccent,
                            contentColor = Color.White
                        )
                    ) {
                        Text("Cancel Export", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                } else {
                    Button(
                        onClick = { viewModel.startVideoExport() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("start_video_export_button"),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.brandPrimary,
                            contentColor = colors.onBrandPrimary
                        )
                    ) {
                        Text(
                            text = if (exportedResult != null) "Re-Generate MP4 Video" else "Generate MP4 Video",
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                    }
                }
            }
        }
    }
}
