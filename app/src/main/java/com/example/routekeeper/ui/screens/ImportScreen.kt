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
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.StickyNote2
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material.icons.filled.UploadFile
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.service.DeliveryParser
import com.example.routekeeper.ui.components.AddDeliveryDialog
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
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("import_screen_scroll"),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Header with step indicator
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Import Manifest",
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = colors.brandPrimary
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Load a PDF route sheet or paste stop notes",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textMuted
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = colors.accentContainer,
                            border = BorderStroke(1.dp, colors.brandPrimary.copy(alpha = 0.2f))
                        ) {
                            Text(
                                text = "Step 1 of 2",
                                color = colors.onAccentContainer,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                // Hero PDF Upload Card + Direct Share hint unified cleanly
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, colors.accent.copy(alpha = 0.28f)),
                        shadowElevation = 2.dp
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    Brush.linearGradient(
                                        colors = listOf(colors.heroCardBg, colors.heroCardContainer)
                                    )
                                )
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(50.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(colors.accent.copy(alpha = 0.16f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PictureAsPdf,
                                            contentDescription = null,
                                            tint = colors.accent,
                                            modifier = Modifier.size(26.dp)
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "PDF & Camera Route Sheet",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = colors.onHeroPrimary
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = "Automatically pairs names, addresses, phones & slots from PDFs or route photos",
                                            fontSize = 12.5.sp,
                                            lineHeight = 17.sp,
                                            color = colors.onHeroMuted
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Button(
                                        onClick = { pdfPickerLauncher.launch(arrayOf("application/pdf")) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 50.dp)
                                            .testTag("pick_pdf_manifest_button"),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = colors.accent,
                                            contentColor = colors.onAccent
                                        ),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.UploadFile,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (isImportingPdf) "Reading PDF..." else "Choose PDF File",
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1
                                        )
                                    }

                                    OutlinedButton(
                                        onClick = { viewModel.openCameraCaptureDialog() },
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 50.dp)
                                            .testTag("pick_camera_manifest_button"),
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.2.dp, colors.accent.copy(alpha = 0.75f)),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = colors.heroCardBg.copy(alpha = 0.55f),
                                            contentColor = colors.onHeroPrimary
                                        ),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PhotoCamera,
                                            contentDescription = null,
                                            tint = colors.accent,
                                            modifier = Modifier.size(18.dp)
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

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(colors.heroCardBg.copy(alpha = 0.45f))
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Share,
                                    contentDescription = null,
                                    tint = colors.accent,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Direct Share: Open a PDF in WhatsApp, Gmail, or Drive → Share → RouteKeeper",
                                    fontSize = 11.5.sp,
                                    lineHeight = 15.sp,
                                    color = colors.onHeroMuted,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }

                // Alternative Manual Route Builder (No Manifest Required)
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
                        border = BorderStroke(1.dp, colors.brandPrimary.copy(alpha = 0.25f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "BUILD ROUTE WITHOUT MANIFEST",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = colors.brandPrimary,
                                    letterSpacing = 0.6.sp
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "Type an address or drop a pin on the map with a delivery timeslot.",
                                    fontSize = 12.sp,
                                    color = colors.textMuted,
                                    lineHeight = 16.sp
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Button(
                                onClick = { showAddDeliveryModal = true },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.brandPrimary,
                                    contentColor = colors.onBrandPrimary
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("import_add_delivery_manual_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AddLocationAlt,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Add Delivery", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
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
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
                                    border = BorderStroke(1.dp, colors.brandPrimary.copy(alpha = 0.35f))
                                ) {
                                    Column(modifier = Modifier.padding(14.dp)) {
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
                                                .height(4.dp)
                                                .clip(RoundedCornerShape(2.dp)),
                                            color = colors.brandPrimary,
                                            trackColor = colors.cardSurfaceVariant
                                        )
                                    }
                                }
                            }

                            pdfImportError != null -> {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    colors = CardDefaults.cardColors(containerColor = colors.dangerBg),
                                    border = BorderStroke(1.dp, colors.dangerBorder)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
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
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    colors = CardDefaults.cardColors(containerColor = colors.deliveredBg),
                                    border = BorderStroke(1.dp, colors.deliveredAccent.copy(alpha = 0.55f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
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

                // Manifest Text Editor Card (unified header actions: Paste, Sample, Clear, Collapse)
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
                        border = BorderStroke(1.dp, colors.borderSubtle)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Description,
                                        contentDescription = null,
                                        tint = colors.brandPrimary,
                                        modifier = Modifier.size(17.dp)
                                    )
                                    Spacer(modifier = Modifier.width(7.dp))
                                    Text(
                                        text = "MANIFEST TEXT",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textMuted,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 0.7.sp
                                    )
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    IconButton(
                                        onClick = { isEditorExpandedHeight = !isEditorExpandedHeight },
                                        modifier = Modifier.size(48.dp)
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
                                        modifier = Modifier.size(48.dp)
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

                            // Clean quick-action bar for text entry
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                QuickActionPill(
                                    label = "Paste",
                                    icon = Icons.Default.ContentPaste,
                                    containerColor = colors.accentContainer,
                                    contentColor = colors.onAccentContainer,
                                    borderColor = colors.brandPrimary.copy(alpha = 0.25f),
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
                                            .height(if (isEditorExpandedHeight) 236.dp else 132.dp)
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
                                        shape = RoundedCornerShape(12.dp),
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
                                            "$lineCount lines loaded · Tap to view or edit raw text"
                                        } else {
                                            "Editor collapsed · Tap to type or paste manifest text"
                                        },
                                        color = colors.textMuted,
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Extracted Stops Header + Telemetry Metrics
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "EXTRACTED DELIVERY STOPS",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textMuted,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp
                            )
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = if (parsedStops.isNotEmpty()) colors.accentContainer else colors.cardSurfaceVariant
                            ) {
                                Text(
                                    text = "${parsedStops.size} Stops Detected",
                                    color = if (parsedStops.isNotEmpty()) colors.onAccentContainer else colors.textMuted,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.5.sp,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }

                        if (parsedStops.isNotEmpty()) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SummaryMetricChip(
                                    icon = Icons.Default.AccessTime,
                                    text = "$slotCount/${parsedStops.size} Slots",
                                    containerColor = colors.slotCardBg,
                                    contentColor = colors.slotCardAccent,
                                    borderColor = colors.slotCardBorder.copy(alpha = 0.35f)
                                )
                                SummaryMetricChip(
                                    icon = Icons.Default.Phone,
                                    text = "$phoneCount/${parsedStops.size} Phones",
                                    containerColor = colors.cardSurface,
                                    contentColor = colors.brandPrimary,
                                    borderColor = colors.borderSubtle
                                )
                                SummaryMetricChip(
                                    icon = Icons.Default.Schedule,
                                    text = if (extractedDeparture != null) "Dispatch $extractedDeparture" else "Start 09:00",
                                    containerColor = if (extractedDeparture != null) colors.deliveredBg else colors.cardSurface,
                                    contentColor = if (extractedDeparture != null) colors.deliveredAccent else colors.textMuted,
                                    borderColor = if (extractedDeparture != null) colors.deliveredAccent.copy(alpha = 0.4f) else colors.borderSubtle
                                )
                            }
                        }
                    }
                }

                // Parsed Stop Cards or Helpful Empty State
                if (parsedStops.isEmpty()) {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
                            border = BorderStroke(1.dp, colors.borderSubtle)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clip(CircleShape)
                                        .background(colors.accentContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.UploadFile,
                                        contentDescription = null,
                                        tint = colors.onAccentContainer,
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = "Ready for your manifest",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Choose a PDF route sheet above or paste manifest text to preview stops here.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.textMuted,
                                    textAlign = TextAlign.Center
                                )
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
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, colors.borderSubtle)
                            ) {
                                Text(
                                    text = if (showAllStops) {
                                        "Show Fewer Stops"
                                    } else {
                                        "Show All ${parsedStops.size} Stops (+${parsedStops.size - 5} more)"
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

            // Sticky Bottom Primary CTA
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = colors.cardSurface,
                tonalElevation = 3.dp
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(color = colors.borderSubtle, thickness = 1.dp)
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
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.brandPrimary,
                                contentColor = colors.onBrandPrimary,
                                disabledContainerColor = colors.cardSurfaceVariant,
                                disabledContentColor = colors.textMuted
                            )
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = if (parsedStops.isNotEmpty()) {
                                        "Review & Schedule (${parsedStops.size} Stops)"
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
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = 40.dp),
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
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
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun SummaryMetricChip(
    icon: ImageVector,
    text: String,
    containerColor: Color,
    contentColor: Color,
    borderColor: Color
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = text,
                color = contentColor,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ImportStopPreviewCard(
    index: Int,
    stop: DeliveryStop,
    colors: RouteThemePalette
) {
    val dropBadgeText = stop.dropNumber ?: "${index + 1}"

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = colors.cardSurface,
        border = BorderStroke(1.dp, colors.borderSubtle)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(13.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(colors.brandPrimary),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = dropBadgeText,
                    color = colors.onBrandPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stop.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    stop.timeWindow?.let { win ->
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = colors.slotCardBg,
                            border = BorderStroke(1.dp, colors.slotCardBorder.copy(alpha = 0.35f))
                        ) {
                            Text(
                                text = "${win.startTime}–${win.endTime}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.slotCardAccent,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Row(verticalAlignment = Alignment.Top) {
                    Icon(
                        imageVector = Icons.Default.LocationOn,
                        contentDescription = null,
                        tint = colors.textMuted,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stop.address,
                        style = MaterialTheme.typography.bodyMedium,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        color = colors.textMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                val hasPhone = stop.phone.isNotBlank()
                val hasOrderId = !stop.orderId.isNullOrBlank()
                val hasNotes = !stop.notes.isNullOrBlank()

                if (hasPhone || hasOrderId || hasNotes) {
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (hasPhone) {
                            Surface(
                                shape = RoundedCornerShape(7.dp),
                                color = colors.accentContainer.copy(alpha = 0.7f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Phone,
                                        contentDescription = null,
                                        tint = colors.onAccentContainer,
                                        modifier = Modifier.size(11.dp)
                                    )
                                    Text(
                                        text = stop.phone,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.onAccentContainer,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        if (hasOrderId) {
                            Surface(
                                shape = RoundedCornerShape(7.dp),
                                color = colors.cardSurfaceVariant
                            ) {
                                Text(
                                    text = "Order #${stop.orderId}",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.textMuted,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                    maxLines = 1
                                )
                            }
                        }

                        if (hasNotes) {
                            Surface(
                                shape = RoundedCornerShape(7.dp),
                                color = colors.warningBg
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.StickyNote2,
                                        contentDescription = null,
                                        tint = colors.warningText,
                                        modifier = Modifier.size(11.dp)
                                    )
                                    Text(
                                        text = stop.notes.orEmpty(),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.warningText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
