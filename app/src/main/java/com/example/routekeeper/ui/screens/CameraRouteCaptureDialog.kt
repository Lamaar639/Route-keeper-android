package com.example.routekeeper.ui.screens

import android.content.ActivityNotFoundException
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.exifinterface.media.ExifInterface
import com.example.routekeeper.data.service.PhotoManifestExtractor
import com.example.routekeeper.ui.components.UniformCard
import com.example.routekeeper.ui.components.UniformSectionHeader
import com.example.routekeeper.ui.components.UniformSwitchRow
import com.example.routekeeper.ui.theme.RouteTheme
import com.example.routekeeper.ui.viewmodel.CapturedRoutePhoto
import com.example.routekeeper.ui.viewmodel.RouteViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

@Composable
fun CameraRouteCaptureDialog(
    viewModel: RouteViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val photos by viewModel.capturedRoutePhotos.collectAsState()
    val continuousMultiShot by viewModel.continuousMultiShotEnabled.collectAsState()
    val colors = RouteTheme.colors

    var cameraError by remember { mutableStateOf<String?>(null) }

    val launchCameraCaptureRef = remember { mutableStateOf<(() -> Unit)?>(null) }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val capturedUri = viewModel.consumePendingCameraCaptureUri()
        if (success && capturedUri != null) {
            cameraError = null
            viewModel.addCapturedPhotoUri(capturedUri)
            if (continuousMultiShot) {
                launchCameraCaptureRef.value?.invoke()
            }
        }
    }

    val galleryPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 25)
    ) { uris ->
        if (uris.isNotEmpty()) {
            cameraError = null
            viewModel.addCapturedPhotoUris(uris)
        }
    }

    val launchCameraCapture: () -> Unit = {
        try {
            cameraError = null
            val outUri = PhotoManifestExtractor.createCaptureOutputUri(context)
            viewModel.setPendingCameraCaptureUri(outUri)
            takePictureLauncher.launch(outUri)
        } catch (_: ActivityNotFoundException) {
            viewModel.setPendingCameraCaptureUri(null)
            cameraError = "No camera app available on this device. Use From Gallery to select multiple images instead."
        } catch (e: Exception) {
            viewModel.setPendingCameraCaptureUri(null)
            cameraError = e.localizedMessage ?: "Unable to launch camera."
        }
    }
    launchCameraCaptureRef.value = launchCameraCapture

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.canvasBg.copy(alpha = 0.72f))
                .padding(horizontal = 14.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 540.dp)
                    .testTag("camera_route_capture_dialog"),
                shape = RoundedCornerShape(24.dp),
                color = colors.canvasBg,
                border = BorderStroke(1.dp, colors.borderSubtle),
                shadowElevation = 8.dp
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Header Banner
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.heroCardBg)
                            .padding(start = 18.dp, end = 10.dp, top = 14.dp, bottom = 16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(colors.accent),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PhotoCamera,
                                        contentDescription = null,
                                        tint = colors.onAccent,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                Column {
                                    Text(
                                        text = "Camera Route Scanner",
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.onHeroPrimary
                                    )
                                    Text(
                                        text = "PC screen or printed route summary",
                                        fontSize = 12.sp,
                                        color = colors.onHeroMuted
                                    )
                                }
                            }

                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("camera_close_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Close Camera Scanner",
                                    tint = colors.onHeroPrimary
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Text(
                            text = "Take multiple portrait or landscape photos of all pages. All captured images are combined and parsed cleanly into individual drops.",
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = colors.onHeroMuted
                        )
                    }

                    // Body Content
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(weight = 1f, fill = false)
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Primary Capture & Gallery Row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = { launchCameraCapture() },
                                modifier = Modifier
                                    .weight(1.25f)
                                    .heightIn(min = 50.dp)
                                    .testTag("camera_take_photo_button"),
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.accent,
                                    contentColor = colors.onAccent
                                ),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AddAPhoto,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (photos.isEmpty()) {
                                        if (continuousMultiShot) "Take Photos" else "Take Photo"
                                    } else {
                                        "+ Photo (${photos.size})"
                                    },
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.5.sp,
                                    maxLines = 1
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    galleryPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 50.dp)
                                    .testTag("camera_pick_gallery_button"),
                                shape = CircleShape,
                                border = BorderStroke(1.dp, colors.borderSubtle),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = colors.cardSurface,
                                    contentColor = colors.brandPrimary
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PhotoLibrary,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "From Gallery",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    maxLines = 1
                                )
                            }
                        }

                        // Continuous multi-shot toggle card
                        UniformCard(
                            cornerRadius = 18.dp,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            UniformSwitchRow(
                                label = "Continuous Multi-Shot Camera",
                                subtitle = if (continuousMultiShot) {
                                    "Auto-reopens after each photo. Cancel when done."
                                } else {
                                    "Returns here after each photo for review."
                                },
                                checked = continuousMultiShot,
                                onCheckedChange = { viewModel.setContinuousMultiShotEnabled(it) },
                                switchTestTag = "camera_continuous_multishot_switch"
                            )
                        }

                        AnimatedVisibility(visible = cameraError != null) {
                            UniformCard(
                                cornerRadius = 18.dp,
                                containerColor = colors.dangerBg,
                                borderColor = colors.dangerBorder,
                                contentPadding = PaddingValues(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Warning,
                                        contentDescription = "Camera error",
                                        tint = colors.dangerAccent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = cameraError.orEmpty(),
                                        color = colors.dangerText,
                                        fontSize = 12.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        if (photos.isEmpty()) {
                            UniformCard(
                                modifier = Modifier.testTag("camera_empty_guide_card"),
                                cornerRadius = 18.dp,
                                contentPadding = PaddingValues(14.dp)
                            ) {
                                UniformSectionHeader("TIPS FOR MULTI-PHOTO CAPTURE")
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "• Take landscape shots for wide monitors or portrait shots for tall sheets.\n• Overlap top and bottom edges slightly so split stops stitch cleanly.\n• Photos can be captured in any order.",
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp,
                                    color = colors.textMuted
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        tint = colors.deliveredAccent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    UniformSectionHeader("${photos.size} PHOTO${if (photos.size == 1) "" else "S"} QUEUED")
                                }
                                TextButton(
                                    onClick = { viewModel.clearCapturedPhotos() },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("camera_clear_photos_button"),
                                    shape = CircleShape
                                ) {
                                    Text(
                                        text = "Clear All",
                                        color = colors.dangerText,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }

                            LazyRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("camera_photos_strip"),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                itemsIndexed(photos, key = { _, item -> item.uri.toString() }) { index, photo ->
                                    CapturedPhotoThumbnailCard(
                                        index = index,
                                        photo = photo,
                                        onRemove = { viewModel.removeCapturedPhoto(photo.uri) }
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = colors.borderSubtle)

                    // Footer Action
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                    ) {
                        Button(
                            onClick = {
                                if (photos.isNotEmpty()) {
                                    viewModel.importRoutePhotos(photos.map { it.uri })
                                }
                            },
                            enabled = photos.isNotEmpty(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("camera_extract_route_button"),
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.brandPrimary,
                                contentColor = colors.onBrandPrimary,
                                disabledContainerColor = colors.cardSurfaceVariant,
                                disabledContentColor = colors.textMuted
                            )
                        ) {
                            Text(
                                text = if (photos.isEmpty()) {
                                    "Capture or Select Photos to Continue"
                                } else {
                                    "Extract Route (${photos.size} Photo${if (photos.size == 1) "" else "s"})"
                                },
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.5.sp
                            )
                            if (photos.isNotEmpty()) {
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

@Composable
private fun CapturedPhotoThumbnailCard(
    index: Int,
    photo: CapturedRoutePhoto,
    onRemove: () -> Unit
) {
    val context = LocalContext.current
    val colors = RouteTheme.colors
    val thumbnail by produceState<ImageBitmap?>(initialValue = null, key1 = photo.uri) {
        value = loadThumbnailBitmap(context, photo.uri)
    }

    UniformCard(
        modifier = Modifier
            .width(152.dp)
            .testTag("captured_photo_card_$index"),
        cornerRadius = 16.dp,
        contentPadding = PaddingValues(0.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(4f / 3f)
                .background(colors.cardSurfaceVariant)
        ) {
            val bmp = thumbnail
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = "Captured route photo ${index + 1}",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Default.PhotoCamera,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier
                        .size(28.dp)
                        .align(Alignment.Center)
                )
            }

            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .clip(CircleShape)
                    .background(colors.heroCardBg.copy(alpha = 0.88f))
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "#${index + 1}",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = colors.accent
                )
            }

            IconButton(
                onClick = onRemove,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(48.dp)
                    .testTag("camera_remove_photo_$index")
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(colors.dangerBg.copy(alpha = 0.92f))
                        .border(1.dp, colors.dangerBorder, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Remove photo ${index + 1}",
                        tint = colors.dangerAccent,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                text = photo.displayName,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = photo.orientationLabel,
                fontSize = 10.sp,
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private suspend fun loadThumbnailBitmap(context: Context, uri: Uri): ImageBitmap? = withContext(Dispatchers.IO) {
    runCatching {
        val orientation = context.contentResolver.openInputStream(uri)?.use { stream ->
            ExifInterface(stream).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } ?: ExifInterface.ORIENTATION_NORMAL

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        val maxDim = max(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
        var sample = 1
        while (maxDim / sample > 480) {
            sample *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return@runCatching null

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        }
        val upright = if (!matrix.isIdentity) {
            val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
            if (rotated != raw) raw.recycle()
            rotated
        } else {
            raw
        }
        upright.asImageBitmap()
    }.getOrNull()
}
