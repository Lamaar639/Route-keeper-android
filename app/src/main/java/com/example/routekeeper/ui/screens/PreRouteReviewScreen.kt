package com.example.routekeeper.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.routekeeper.ui.components.AddDeliveryDialog
import com.example.routekeeper.ui.components.SetStartEndPointDialog
import com.example.routekeeper.ui.components.UniformCard
import com.example.routekeeper.ui.components.UniformHeroTopBand
import com.example.routekeeper.ui.components.UniformPillOption
import com.example.routekeeper.ui.components.UniformSectionHeader
import com.example.routekeeper.ui.components.UniformStatusPill
import com.example.routekeeper.ui.theme.RouteTheme
import com.example.routekeeper.ui.viewmodel.RouteViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PreRouteReviewScreen(
    viewModel: RouteViewModel,
    onNavigateBack: () -> Unit,
    onNavigateToActiveRoute: () -> Unit
) {
    val draft by viewModel.activeDraft.collectAsState()
    val isOptimizing by viewModel.isOptimizing.collectAsState()
    val optimizingStep by viewModel.optimizingStep.collectAsState()
    val isBackgroundGeocoding by viewModel.isBackgroundGeocoding.collectAsState()
    val backgroundGeocodeProgress by viewModel.backgroundGeocodeProgress.collectAsState()
    val colors = RouteTheme.colors

    var departureTime by remember { mutableStateOf(draft?.departureStartTime ?: "09:00") }
    var dwellMinutes by remember { mutableDoubleStateOf(draft?.defaultDwellMinutes ?: 6.5) }
    val preferences by viewModel.preferences.collectAsState()
    var restStopCount by remember { mutableIntStateOf(draft?.restStopCount ?: preferences.defaultRestStopCount) }
    var showExactTimePicker by remember { mutableStateOf(false) }
    var showAddDeliveryModal by remember { mutableStateOf(false) }
    var showStartEndModal by remember { mutableStateOf<Boolean?>(null) }

    LaunchedEffect(draft?.id, draft?.departureStartTime) {
        draft?.departureStartTime?.let { departureTime = it }
        draft?.defaultDwellMinutes?.let { dwellMinutes = it }
        draft?.restStopCount?.let { restStopCount = it }
    }

    val departureOptions = listOf("07:30", "08:00", "08:30", "09:00", "09:30", "10:00")
    val stops = draft?.stops ?: emptyList()
    val wasAutoExtracted = draft?.wasDepartureAutoExtracted == true

    if (showExactTimePicker) {
        val parts = departureTime.split(":")
        val initHour = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 9
        val initMin = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
        val timePickerState = rememberTimePickerState(
            initialHour = initHour,
            initialMinute = initMin,
            is24Hour = true
        )
        var useKeyboardInput by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showExactTimePicker = false },
            containerColor = colors.canvasBg,
            shape = RoundedCornerShape(24.dp),
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Select Exact Start Time",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.brandPrimary
                    )
                    IconButton(onClick = { useKeyboardInput = !useKeyboardInput }) {
                        Icon(
                            imageVector = if (useKeyboardInput) Icons.Default.Schedule else Icons.Default.Keyboard,
                            contentDescription = "Toggle Clock or Keyboard Time Input",
                            tint = colors.brandPrimary
                        )
                    }
                }
            },
            text = {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    if (useKeyboardInput) {
                        TimeInput(state = timePickerState)
                    } else {
                        TimePicker(state = timePickerState)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val exact = "%02d:%02d".format(timePickerState.hour, timePickerState.minute)
                        departureTime = exact
                        viewModel.updateDraftDepartureTime(exact)
                        showExactTimePicker = false
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.brandPrimary,
                        contentColor = colors.onBrandPrimary
                    )
                ) {
                    Text("Set Time", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showExactTimePicker = false }) {
                    Text("Cancel", color = colors.textMuted)
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvasBg)
    ) {
        UniformHeroTopBand(
            title = "Pre-Route Review",
            subtitle = draft?.sourceName?.let { "$it · ${stops.size} stops" } ?: "${stops.size} stops ready",
            onNavigateBack = onNavigateBack,
            backContentDescription = "Back",
            backTestTag = "pre_route_back_button",
            trailingActions = {
                UniformStatusPill(
                    text = "Step 2 of 2",
                    containerColor = colors.accent,
                    contentColor = colors.onAccent
                )
            }
        )

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("pre_route_review_scroll"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (isBackgroundGeocoding) {
                item {
                    UniformCard(
                        containerColor = colors.accentContainer.copy(alpha = 0.4f),
                        borderColor = colors.brandPrimary.copy(alpha = 0.25f),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier.testTag("pre_route_background_geocode_banner")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                color = colors.brandPrimary,
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Text(
                                text = backgroundGeocodeProgress ?: "Locating remaining stops...",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.brandPrimary
                            )
                        }
                    }
                }
            }

            draft?.manifestVerification?.takeIf { it.summaryLabel.isNotBlank() }?.let { verification ->
                item {
                    UniformCard(
                        containerColor = if (verification.isVerifiedMatch) colors.deliveredBg else colors.warningBg,
                        borderColor = if (verification.isVerifiedMatch) colors.deliveredAccent.copy(alpha = 0.45f) else colors.warningAccent.copy(alpha = 0.55f),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier.testTag("pre_route_verification_banner")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = if (verification.isVerifiedMatch) Icons.Default.CheckCircle else Icons.Default.Warning,
                                contentDescription = null,
                                tint = if (verification.isVerifiedMatch) colors.deliveredAccent else colors.warningAccent,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = verification.summaryLabel,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Card 1: Departure & Schedule
            item {
                UniformCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        UniformSectionHeader(text = "Departure & Schedule")
                        UniformStatusPill(
                            text = if (wasAutoExtracted) "Auto-Extracted" else "Exact Time",
                            containerColor = if (wasAutoExtracted) colors.deliveredBg else colors.warningBg,
                            contentColor = if (wasAutoExtracted) colors.deliveredAccent else colors.warningText
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = departureTime,
                                fontSize = 26.sp,
                                fontWeight = FontWeight.Black,
                                color = colors.brandPrimary,
                                modifier = Modifier.testTag("selected_departure_time_text")
                            )
                            Text(
                                text = if (wasAutoExtracted) "Detected from manifest" else "Scheduled shift start",
                                fontSize = 11.5.sp,
                                color = colors.textMuted
                            )
                        }
                        OutlinedButton(
                            onClick = { showExactTimePicker = true },
                            shape = CircleShape,
                            border = BorderStroke(1.2.dp, colors.brandPrimary),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 44.dp)
                                .testTag("pick_exact_departure_time_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = null,
                                tint = colors.brandPrimary,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Edit Time",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.brandPrimary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(departureOptions) { time ->
                            UniformPillOption(
                                label = time,
                                selected = departureTime == time,
                                onClick = {
                                    departureTime = time
                                    viewModel.updateDraftDepartureTime(time)
                                }
                            )
                        }
                    }
                }
            }

            // Card 2: Dwell & Rest Stops
            item {
                UniformCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        UniformSectionHeader(text = "Dwell & Rest Stops")
                        UniformStatusPill(
                            text = "%.1f min / stop".format(dwellMinutes),
                            containerColor = colors.accentContainer,
                            contentColor = colors.onAccentContainer
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Slider(
                        value = dwellMinutes.toFloat(),
                        onValueChange = { dwellMinutes = it.toDouble() },
                        valueRange = 4.0f..12.0f,
                        steps = 15,
                        colors = SliderDefaults.colors(
                            thumbColor = colors.brandPrimary,
                            activeTrackColor = colors.brandPrimary,
                            inactiveTrackColor = colors.borderSubtle
                        )
                    )

                    HorizontalDivider(color = colors.borderSubtle, modifier = Modifier.padding(vertical = 8.dp))

                    Text(
                        text = "Quiet Buffer Rest Stops",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(listOf(0, 1, 2, 3, 4)) { count ->
                            UniformPillOption(
                                label = if (count == 0) "None" else "$count Rest",
                                selected = restStopCount == count,
                                onClick = { restStopCount = count }
                            )
                        }
                    }
                }
            }

            // Card 3: Start & End Depots
            item {
                UniformCard(modifier = Modifier.testTag("start_end_points_card")) {
                    UniformSectionHeader(text = "Start & End Depots")
                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "Start: ${draft?.startStop?.name ?: "First Delivery Drop"}",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            draft?.startStop?.address?.takeIf { it.isNotBlank() }?.let { addr ->
                                Text(text = addr, fontSize = 11.5.sp, color = colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        OutlinedButton(
                            onClick = { showStartEndModal = true },
                            shape = CircleShape,
                            border = BorderStroke(1.dp, colors.borderSubtle),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 40.dp)
                                .testTag("set_start_point_button")
                        ) {
                            Text(
                                text = if (draft?.startStop != null) "Edit" else "+ Depot",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.brandPrimary
                            )
                        }
                    }

                    HorizontalDivider(color = colors.borderSubtle, modifier = Modifier.padding(vertical = 8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "End: ${draft?.endStop?.name ?: "Last Delivery Drop"}",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            draft?.endStop?.address?.takeIf { it.isNotBlank() }?.let { addr ->
                                Text(text = addr, fontSize = 11.5.sp, color = colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        OutlinedButton(
                            onClick = { showStartEndModal = false },
                            shape = CircleShape,
                            border = BorderStroke(1.dp, colors.borderSubtle),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 40.dp)
                                .testTag("set_end_point_button")
                        ) {
                            Text(
                                text = if (draft?.endStop != null) "Edit" else "+ Return",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.brandPrimary
                            )
                        }
                    }
                }
            }

            // Section Header: Stops to Optimize
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    UniformSectionHeader(text = "Stops to Optimize (${stops.size})")
                    Button(
                        onClick = { showAddDeliveryModal = true },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.brandPrimary,
                            contentColor = colors.onBrandPrimary
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 40.dp)
                            .testTag("add_extra_delivery_button")
                    ) {
                        Icon(imageVector = Icons.Default.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Add Delivery", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            itemsIndexed(stops, key = { _, stop -> stop.id }) { idx, stop ->
                val origDrop = stop.dropNumber ?: stop.sourceSequence.takeIf { it > 0 }?.toString()
                val dropLabel = if (!origDrop.isNullOrBlank()) "Drop #$origDrop" else "Drop #${idx + 1}"

                UniformCard(
                    borderColor = if (stop.isRolledOrder) colors.warningAccent else colors.borderSubtle,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = buildString {
                                        append(dropLabel)
                                        if (!stop.orderId.isNullOrBlank()) append(" · #${stop.orderId}")
                                    },
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textMuted
                                )
                                if (stop.isRolledOrder) {
                                    UniformStatusPill(
                                        text = "ROLLED",
                                        containerColor = colors.warningBg,
                                        contentColor = colors.warningText,
                                        borderColor = colors.warningAccent,
                                        modifier = Modifier.testTag("rolled_order_badge_${stop.id}")
                                    )
                                }
                            }
                            Text(
                                text = stop.name,
                                fontSize = 15.5.sp,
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
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            stop.timeWindow?.let { win ->
                                Surface(
                                    shape = CircleShape,
                                    color = colors.cardSurfaceVariant
                                ) {
                                    Text(
                                        text = win.label ?: "${win.startTime} - ${win.endTime}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.brandPrimary,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                    )
                                }
                            }
                            IconButton(
                                onClick = { viewModel.removeDeliveryStop(stop.id) },
                                modifier = Modifier
                                    .size(40.dp)
                                    .testTag("delete_stop_${stop.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = "Remove Stop",
                                    tint = colors.dangerAccent,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Pinned Pill Bottom CTA
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = colors.canvasBg
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(color = colors.borderSubtle)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    if (isOptimizing) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = CircleShape,
                            color = colors.heroCardBg
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .padding(horizontal = 20.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                CircularProgressIndicator(
                                    color = colors.accent,
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.4.dp
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = optimizingStep,
                                    color = colors.onHeroPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    } else {
                        Button(
                            onClick = {
                                viewModel.optimizeRoute(departureTime, dwellMinutes, restStopCount)
                                onNavigateToActiveRoute()
                            },
                            enabled = stops.isNotEmpty(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("optimize_route_button"),
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.brandPrimary,
                                contentColor = colors.onBrandPrimary
                            )
                        ) {
                            Icon(imageVector = Icons.Default.Route, contentDescription = null, modifier = Modifier.size(19.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Optimize & Plan Route",
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddDeliveryModal) {
        AddDeliveryDialog(
            initialIsRolledOrder = true,
            existingStopsCount = stops.size,
            onDismiss = { showAddDeliveryModal = false },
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
                showAddDeliveryModal = false
            }
        )
    }

    showStartEndModal?.let { isStart ->
        SetStartEndPointDialog(
            isStart = isStart,
            currentStop = if (isStart) draft?.startStop else draft?.endStop,
            otherStop = if (isStart) draft?.endStop else draft?.startStop,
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
