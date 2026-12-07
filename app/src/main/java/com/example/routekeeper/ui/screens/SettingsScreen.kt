package com.example.routekeeper.ui.screens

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.routekeeper.data.service.DevicePowerMonitor
import com.example.routekeeper.ui.components.UniformCard
import com.example.routekeeper.ui.components.UniformPillOption
import com.example.routekeeper.ui.components.UniformSectionHeader
import com.example.routekeeper.ui.components.UniformStatusPill
import com.example.routekeeper.ui.components.UniformSwitchRow
import com.example.routekeeper.ui.theme.AppThemes
import com.example.routekeeper.ui.theme.RouteTheme
import com.example.routekeeper.ui.util.rememberRouteHapticController
import com.example.routekeeper.ui.viewmodel.RouteViewModel

@Composable
fun SettingsScreen(
    viewModel: RouteViewModel
) {
    val preferences by viewModel.preferences.collectAsState()
    val isDeviceCharging by viewModel.isDeviceCharging.collectAsState()
    val isBatterySaverActive by viewModel.isBatterySaverActive.collectAsState()
    val colors = RouteTheme.colors
    val haptics = rememberRouteHapticController()
    val effectiveIntervalSeconds = DevicePowerMonitor.effectiveGpsIntervalSeconds(
        userIntervalSeconds = preferences.gpsIntervalSeconds,
        batterySaverActive = isBatterySaverActive
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvasBg)
            .testTag("settings_screen_scroll"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Centered Clean Header (matching Driver Settings screenshot)
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "Driver Settings",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.brandPrimary,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "Visual themes, navigation launcher preferences,\nspeed telemetry, and service dwell.",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = colors.textMuted,
                    textAlign = TextAlign.Center
                )
            }
        }

        // Card 1: App Theme & Visual Style
        item {
            UniformCard(modifier = Modifier.testTag("app_theme_settings_card")) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    UniformSectionHeader("APP THEME & VISUAL STYLE")
                    UniformStatusPill(
                        text = preferences.appTheme.displayName,
                        containerColor = colors.accent,
                        contentColor = colors.onAccent
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(AppThemes.all, key = { it.id.name }) { spec ->
                        val isSelected = preferences.appTheme == spec.id
                        val p = spec.palette
                        Column(
                            modifier = Modifier
                                .width(114.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .border(
                                    width = if (isSelected) 2.dp else 1.dp,
                                    color = if (isSelected) colors.brandPrimary else colors.borderSubtle,
                                    shape = RoundedCornerShape(14.dp)
                                )
                                .background(colors.cardSurface)
                                .clickable {
                                    viewModel.updatePreferences(preferences.copy(appTheme = spec.id))
                                }
                                .padding(6.dp)
                                .testTag("theme_option_${spec.id.name.lowercase()}"),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            // Miniature screen preview thumbnail matching screenshot
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(78.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(p.canvasBg)
                                    .border(1.dp, p.borderSubtle, RoundedCornerShape(10.dp))
                            ) {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(22.dp)
                                            .background(p.heroCardBg)
                                            .padding(horizontal = 6.dp),
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .clip(CircleShape)
                                                    .background(p.accent)
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .width(34.dp)
                                                    .height(4.dp)
                                                    .clip(CircleShape)
                                                    .background(p.onHeroPrimary.copy(alpha = 0.85f))
                                            )
                                        }
                                    }

                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(horizontal = 8.dp, vertical = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(0.75f)
                                                .height(6.dp)
                                                .clip(CircleShape)
                                                .background(p.brandPrimary.copy(alpha = 0.78f))
                                        )
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(0.55f)
                                                .height(5.dp)
                                                .clip(CircleShape)
                                                .background(p.textMuted.copy(alpha = 0.4f))
                                        )
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(0.65f)
                                                .height(5.dp)
                                                .clip(CircleShape)
                                                .background(p.brandPrimary.copy(alpha = 0.55f))
                                        )
                                    }
                                }

                                if (isSelected) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(4.dp)
                                            .size(20.dp)
                                            .clip(CircleShape)
                                            .background(Color.White)
                                            .border(1.dp, colors.brandPrimary, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = "Selected Theme",
                                            tint = colors.brandPrimary,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = spec.id.displayName,
                                fontSize = 11.5.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }

        // Card 2: Navigation App (3 clean icon cards matching screenshot)
        item {
            UniformCard {
                UniformSectionHeader("NAVIGATION APP")
                Spacer(modifier = Modifier.height(12.dp))

                val navApps = listOf(
                    NavAppTileSpec("google", "Google Maps", Icons.Default.LocationOn, Color(0xFF0E9F6E), Color(0xFFE8F5E9)),
                    NavAppTileSpec("waze", "Waze", Icons.Default.DirectionsCar, Color(0xFF0284C7), Color(0xFFE0F2FE)),
                    NavAppTileSpec("osm", "OpenStreetMap", Icons.Default.Explore, Color(0xFF4F772D), Color(0xFFECF3E3))
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    navApps.forEach { app ->
                        val isSelected = preferences.defaultNavApp == app.id
                        Surface(
                            onClick = {
                                if (preferences.defaultNavApp != app.id) {
                                    haptics.onNavAppSwitched()
                                    viewModel.updatePreferences(preferences.copy(defaultNavApp = app.id))
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 82.dp)
                                .testTag("nav_app_chip_${app.id}"),
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) colors.accentContainer.copy(alpha = 0.25f) else colors.cardSurface,
                            border = BorderStroke(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) colors.brandPrimary else colors.borderSubtle
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(app.badgeBg),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = app.icon,
                                        contentDescription = app.label,
                                        tint = app.badgeTint,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = app.label,
                                    fontSize = 11.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
            }
        }

        // Card 3: Unified GPS & Telemetry Card (matching screenshot)
        item {
            UniformCard(modifier = Modifier.testTag("gps_interval_settings_card")) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    UniformSectionHeader("GPS & TELEMETRY")
                    if (isBatterySaverActive) {
                        UniformStatusPill(
                            text = "Saver ${effectiveIntervalSeconds}s",
                            containerColor = colors.deliveredBg,
                            contentColor = colors.deliveredAccent
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    (1..5).forEach { seconds ->
                        val isSelected = preferences.gpsIntervalSeconds == seconds
                        UniformPillOption(
                            label = "${seconds}s",
                            selected = isSelected,
                            onClick = {
                                viewModel.updatePreferences(preferences.copy(gpsIntervalSeconds = seconds))
                            },
                            useFilledSelected = false,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("gps_interval_chip_$seconds")
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                UniformSwitchRow(
                    label = "Speed Units (mph / km/h)",
                    subtitle = if (preferences.useKmh) "Showing km/h & OSM limits" else "Showing mph & OSM limits",
                    checked = preferences.useKmh,
                    onCheckedChange = { viewModel.updatePreferences(preferences.copy(useKmh = it)) },
                    switchTestTag = "unit_toggle_switch"
                )

                HorizontalDivider(color = colors.borderSubtle.copy(alpha = 0.6f))

                UniformSwitchRow(
                    label = "Audio Arrival Chimes",
                    checked = preferences.audioAlertsEnabled,
                    onCheckedChange = { viewModel.updatePreferences(preferences.copy(audioAlertsEnabled = it)) },
                    switchTestTag = "audio_arrival_chimes_switch"
                )

                HorizontalDivider(color = colors.borderSubtle.copy(alpha = 0.6f))

                val saverSub = when {
                    isBatterySaverActive -> "Active on battery · Low detail map"
                    preferences.batterySaverEnabled && isDeviceCharging -> "Standby while charging"
                    else -> null
                }
                UniformSwitchRow(
                    label = "Battery Saver Mode",
                    subtitle = saverSub,
                    checked = preferences.batterySaverEnabled,
                    onCheckedChange = { viewModel.updatePreferences(preferences.copy(batterySaverEnabled = it)) },
                    switchTestTag = "battery_saver_switch"
                )
            }
        }

        // Card 4: Consolidated Dwell Time & Rest Stops
        item {
            UniformCard(modifier = Modifier.testTag("default_rest_stops_settings_card")) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    UniformSectionHeader("SERVICE DWELL & BREAKS")
                    UniformStatusPill(
                        text = "%.1f min".format(preferences.defaultDwellMinutes),
                        containerColor = colors.accentContainer,
                        contentColor = colors.onAccentContainer
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Slider(
                    value = preferences.defaultDwellMinutes.toFloat(),
                    onValueChange = {
                        viewModel.updatePreferences(preferences.copy(defaultDwellMinutes = it.toDouble()))
                    },
                    valueRange = 4f..12f,
                    steps = 15,
                    colors = SliderDefaults.colors(
                        thumbColor = colors.brandPrimary,
                        activeTrackColor = colors.brandPrimary,
                        inactiveTrackColor = colors.borderSubtle
                    )
                )

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Quiet Layby Rest Stops",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary
                )
                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    (0..4).forEach { count ->
                        UniformPillOption(
                            label = if (count == 0) "Off" else "$count",
                            selected = preferences.defaultRestStopCount == count,
                            onClick = {
                                viewModel.updatePreferences(preferences.copy(defaultRestStopCount = count))
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("default_rest_stop_chip_$count")
                        )
                    }
                }
            }
        }

        // Clean compact version footer
        item {
            Text(
                text = "RouteKeeper v1.0 · OpenStreetMap Road Routing",
                fontSize = 11.5.sp,
                color = colors.textMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
            )
        }
    }
}

private data class NavAppTileSpec(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val badgeTint: Color,
    val badgeBg: Color
)
