package com.example.routekeeper.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.service.DeliveryParser
import com.example.routekeeper.ui.components.AddDeliveryDialog
import com.example.routekeeper.ui.components.UniformCard
import com.example.routekeeper.ui.components.UniformHeroTopBand
import com.example.routekeeper.ui.components.UniformSectionHeader
import com.example.routekeeper.ui.components.UniformStatusPill
import com.example.routekeeper.ui.theme.RouteTheme
import com.example.routekeeper.ui.theme.RouteThemePalette
import com.example.routekeeper.ui.viewmodel.RouteViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImportScreen(
    viewModel: RouteViewModel,
    onNavigateToPreRouteReview: () -> Unit
) {
    val manifestText by viewModel.manifestInputText.collectAsState()
    val isImportingPdf by viewModel.isImportingPdf.collectAsState()
    val pdfImportMessage by viewModel.pdfImportMessage.collectAsState()
    val pdfImportError by viewModel.pdfImportError.collectAsState()
    val colors = RouteTheme.colors
    val clipboardManager = LocalClipboardManager.current

    var isEditorCollapsed by remember { mutableStateOf(false) }
    var isEditorExpandedHeight by remember { mutableStateOf(false) }
    var showAllStops by remember { mutableStateOf(false) }
    var showAddDeliveryModal by remember { mutableStateOf(false) }

    val pdfPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importSharedPdfUri(uri)
        }
    }

    val parsedStops = remember(manifestText) {
        if (manifestText.isNotBlank()) DeliveryParser.parseDeliveryList(manifestText) else emptyList()
    }
    val extractedDeparture = remember(manifestText) {
        if (manifestText.isNotBlank()) DeliveryParser.extractDepartureTime(manifestText) else null
    }
    val slotCount = remember(parsedStops) { parsedStops.count { it.timeWindow != null } }
    val phoneCount = remember(parsedStops) { parsedStops.count { it.phone.isNotBlank() } }
    val displayedStops = remember(parsedStops, showAllStops) {
        if (showAllStops) parsedStops else parsedStops.take(5)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvasBg)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
                .align(Alignment.TopCenter)
        ) {
            UniformHeroTopBand(
                title = "Import Manifest",
                subtitle = "Upload PDF sheet, scan route photos, or paste notes",
                trailingActions = {
                    UniformStatusPill(
                        text = "Step 1 of 2",
                        containerColor = colors.accent,
                        contentColor = colors.onAccent
                    )
                },
                bottomContent = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { pdfPickerLauncher.launch(arrayOf("application/pdf")) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("pick_pdf_manifest_button"),
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.accent,
                                contentColor = colors.onAccent
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PictureAsPdf,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isImportingPdf) "Reading PDF..." else "Choose PDF",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }

                        OutlinedButton(
                            onClick = { viewModel.openCameraCaptureDialog() },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("pick_camera_manifest_button"),
                            shape = CircleShape,
                            border = BorderStroke(1.4.dp, colors.onHeroPrimary.copy(alpha = 0.6f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = colors.onHeroPrimary
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PhotoCamera,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Camera Scan",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }
                }
            )

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("import_screen_scroll"),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Compact Manual Stop Entry Row
                item {
                    UniformCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                Text(
                                    text = "Manual Drop Entry",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = "Build a custom route without a PDF sheet",
                                    fontSize = 12.sp,
                                    color = colors.textMuted
                                )
                            }
                            Button(
                                onClick = { showAddDeliveryModal = true },
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.brandPrimary,
                                    contentColor = colors.onBrandPrimary
                                ),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .heightIn(min = 44.dp)
                                    .testTag("import_add_delivery_manual_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AddLocationAlt,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Add Stop", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                // Animated PDF Status Feedback
                item {
                    AnimatedVisibility(
                        visible = isImportingPdf || pdfImportError != null || pdfImportMessage != null,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically()
                    ) {
                        when {
                            isImportingPdf -> {
                                UniformCard(borderColor = colors.brandPrimary.copy(alpha = 0.35f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        CircularProgressIndicator(
                                            color = colors.brandPrimary,
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp
                                        )
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Text(
                                            text = pdfImportMessage ?: "Extracting stops from PDF...",
                                            color = colors.textPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(10.dp))
                                    LinearProgressIndicator(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(5.dp)
                                            .clip(CircleShape),
                                        color = colors.brandPrimary,
                                        trackColor = colors.cardSurfaceVariant
                                    )
                                }
                            }

                            pdfImportError != null -> {
                                UniformCard(
                                    containerColor = colors.dangerBg,
                                    borderColor = colors.dangerBorder,
                                    contentPadding = PaddingValues(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Default.Warning,
                                            contentDescription = "PDF Error",
                                            tint = colors.dangerAccent,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Text(
                                            text = pdfImportError ?: "Failed to import PDF",
                                            color = colors.dangerText,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(
                                            onClick = { viewModel.clearPdfImportStatus() },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = "Dismiss error",
                                                tint = colors.dangerText,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            pdfImportMessage != null -> {
                                UniformCard(
                                    containerColor = colors.deliveredBg,
                                    borderColor = colors.deliveredAccent.copy(alpha = 0.55f),
                                    contentPadding = PaddingValues(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Default.CheckCircle,
                                            contentDescription = "PDF Imported",
                                            tint = colors.deliveredAccent,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Text(
                                            text = pdfImportMessage ?: "",
                                            color = colors.textPrimary,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(
                                            onClick = { viewModel.clearPdfImportStatus() },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = "Dismiss notice",
                                                tint = colors.textMuted,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Manifest Text Editor Card
                item {
                    UniformCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            UniformSectionHeader(text = "Manifest Text")

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                IconButton(
                                    onClick = { isEditorExpandedHeight = !isEditorExpandedHeight },
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isEditorExpandedHeight) Icons.Default.UnfoldLess else Icons.Default.UnfoldMore,
                                        contentDescription = if (isEditorExpandedHeight) "Compact editor height" else "Expand editor height",
                                        tint = colors.textMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { isEditorCollapsed = !isEditorCollapsed },
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isEditorCollapsed) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                                        contentDescription = if (isEditorCollapsed) "Show manifest text" else "Hide manifest text",
                                        tint = colors.textMuted,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            QuickActionPill(
                                label = "Paste",
                                icon = Icons.Default.ContentPaste,
                                containerColor = colors.brandPrimary,
                                contentColor = colors.onBrandPrimary,
                                borderColor = colors.brandPrimary,
                                onClick = {
                                    val pasted = clipboardManager.getText()?.text
                                    if (!pasted.isNullOrBlank()) {
                                        viewModel.clearPdfImportStatus()
                                        viewModel.setManifestInputText(pasted)
                                        isEditorCollapsed = false
                                    }
                                }
                            )

                            if (manifestText.isNotBlank()) {
                                QuickActionPill(
                                    label = "Clear",
                                    icon = Icons.Default.Close,
                                    containerColor = colors.cardSurface,
                                    contentColor = colors.textMuted,
                                    borderColor = colors.borderSubtle,
                                    onClick = {
                                        viewModel.clearPdfImportStatus()
                                        viewModel.setManifestInputText("")
                                        showAllStops = false
                                        isEditorCollapsed = false
                                    }
                                )
                            }
                        }

                        AnimatedVisibility(
                            visible = !isEditorCollapsed,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            Column {
                                Spacer(modifier = Modifier.height(10.dp))
                                OutlinedTextField(
                                    value = manifestText,
                                    onValueChange = { viewModel.setManifestInputText(it) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(if (isEditorExpandedHeight) 224.dp else 124.dp)
                                        .testTag("manifest_input_field"),
                                    placeholder = {
                                        Text(
                                            "Paste delivery notes, customer names, addresses, phones, and time slots...",
                                            color = colors.textMuted,
                                            fontSize = 13.sp
                                        )
                                    },
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                                        color = colors.textPrimary,
                                        lineHeight = 19.sp
                                    ),
                                    maxLines = 20,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedContainerColor = colors.canvasBg,
                                        unfocusedContainerColor = colors.canvasBg,
                                        focusedBorderColor = colors.brandPrimary,
                                        unfocusedBorderColor = colors.borderSubtle,
                                        cursorColor = colors.brandPrimary
                                    )
                                )
                            }
                        }

                        if (isEditorCollapsed) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { isEditorCollapsed = false },
                                shape = RoundedCornerShape(10.dp),
                                color = colors.canvasBg,
                                border = BorderStroke(1.dp, colors.borderSubtle)
                            ) {
                                val lineCount = manifestText.lines().count { it.isNotBlank() }
                                Text(
                                    text = if (lineCount > 0) {
                                        "$lineCount lines loaded · Tap to edit"
                                    } else {
                                        "Editor collapsed · Tap to paste or type"
                                    },
                                    color = colors.textMuted,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                )
                            }
                        }
                    }
                }

                // Extracted Stops Header + Compact Chips
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            UniformSectionHeader(text = "Detected Stops")
                            UniformStatusPill(
                                text = "${parsedStops.size} Detected",
                                containerColor = if (parsedStops.isNotEmpty()) colors.accentContainer else colors.cardSurfaceVariant,
                                contentColor = if (parsedStops.isNotEmpty()) colors.onAccentContainer else colors.textMuted
                            )
                        }

                        if (parsedStops.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SummaryMetricChip(
                                    icon = Icons.Default.AccessTime,
                                    text = "$slotCount/${parsedStops.size} Slots",
                                    colors = colors
                                )
                                SummaryMetricChip(
                                    icon = Icons.Default.Phone,
                                    text = "$phoneCount/${parsedStops.size} Phones",
                                    colors = colors
                                )
                                SummaryMetricChip(
                                    icon = Icons.Default.Schedule,
                                    text = if (extractedDeparture != null) "Start $extractedDeparture" else "Start 09:00",
                                    colors = colors
                                )
                            }
                        }
                    }
                }

                if (parsedStops.isEmpty()) {
                    item {
                        UniformCard {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .background(colors.accentContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.UploadFile,
                                        contentDescription = null,
                                        tint = colors.onAccentContainer,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Ready for your manifest",
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.textPrimary
                                    )
                                    Text(
                                        text = "Choose a PDF, scan pages, or paste text above.",
                                        fontSize = 12.5.sp,
                                        color = colors.textMuted
                                    )
                                }
                            }
                        }
                    }
                } else {
                    itemsIndexed(
                        items = displayedStops,
                        key = { index, stop -> "${index}_${stop.id}" }
                    ) { index, stop ->
                        ImportStopPreviewCard(
                            index = index,
                            stop = stop,
                            colors = colors
                        )
                    }

                    if (parsedStops.size > 5) {
                        item {
                            OutlinedButton(
                                onClick = { showAllStops = !showAllStops },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
                                shape = CircleShape,
                                border = BorderStroke(1.dp, colors.borderSubtle)
                            ) {
                                Text(
                                    text = if (showAllStops) {
                                        "Show Fewer Stops"
                                    } else {
                                        "Show All ${parsedStops.size} Stops (+${parsedStops.size - 5})"
                                    },
                                    color = colors.brandPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                }
            }

            // Sticky Pill Primary CTA Footer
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
                        Button(
                            onClick = {
                                if (parsedStops.isNotEmpty()) {
                                    viewModel.importManifestText(manifestText)
                                    onNavigateToPreRouteReview()
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("continue_to_pre_route_button"),
                            enabled = parsedStops.isNotEmpty(),
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.brandPrimary,
                                contentColor = colors.onBrandPrimary,
                                disabledContainerColor = colors.cardSurfaceVariant,
                                disabledContentColor = colors.textMuted
                            )
                        ) {
                            Text(
                                text = if (parsedStops.isNotEmpty()) {
                                    "Continue to Schedule (${parsedStops.size} Stops)"
                                } else {
                                    "Add PDF or Manifest Text to Continue"
                                },
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                            if (parsedStops.isNotEmpty()) {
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

    if (showAddDeliveryModal) {
        AddDeliveryDialog(
            initialIsRolledOrder = false,
            existingStopsCount = 0,
            onDismiss = { showAddDeliveryModal = false },
            onConfirmAdd = { name, addr, phone, sTime, eTime, notes, isRolled, lat, lon ->
                viewModel.createEmptyCustomRoute()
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
                onNavigateToPreRouteReview()
            }
        )
    }
}

@Composable
private fun QuickActionPill(
    label: String,
    icon: ImageVector,
    containerColor: Color,
    contentColor: Color,
    borderColor: Color,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.defaultMinSize(minHeight = 40.dp),
        shape = CircleShape,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = label,
                color = contentColor,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun SummaryMetricChip(
    icon: ImageVector,
    text: String,
    colors: RouteThemePalette
) {
    Surface(
        shape = CircleShape,
        color = colors.cardSurface,
        border = BorderStroke(1.dp, colors.borderSubtle)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.brandPrimary,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = text,
                color = colors.textPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun ImportStopPreviewCard(
    index: Int,
    stop: DeliveryStop,
    colors: RouteThemePalette
) {
    val dropBadgeText = stop.dropNumber ?: "${index + 1}"

    UniformCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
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
                    text = buildString {
                        append("Drop #$dropBadgeText")
                        if (!stop.orderId.isNullOrBlank()) append(" · #${stop.orderId}")
                    },
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textMuted
                )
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

            stop.timeWindow?.let { win ->
                Surface(
                    shape = CircleShape,
                    color = colors.cardSurfaceVariant
                ) {
                    Text(
                        text = "${win.startTime} - ${win.endTime}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.brandPrimary,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        maxLines = 1
                    )
                }
            }
        }
    }
}
