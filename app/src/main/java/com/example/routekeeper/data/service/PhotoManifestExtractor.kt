package com.example.routekeeper.data.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.model.DeliveryTimeWindow
import com.example.routekeeper.data.model.ManifestDropVerification
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

data class PhotoExtractionSummary(
    val photoIndex: Int,
    val displayName: String,
    val width: Int,
    val height: Int,
    val orientationLabel: String,
    val pageNumberHint: Int?,
    val matchedStopsCount: Int
)

data class PhotoManifestExtractionResult(
    val sourceName: String,
    val photoCount: Int,
    val stops: List<DeliveryStop>,
    val extractedDeparture: String?,
    val photoSummaries: List<PhotoExtractionSummary>,
    val reconstructedText: String,
    val verification: ManifestDropVerification? = null
)

internal data class OcrWordBox(
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val angleDeg: Float = 0f
)

internal data class SinglePhotoExtraction(
    val photoIndex: Int,
    val displayName: String,
    val width: Int,
    val height: Int,
    val orientationLabel: String,
    val pageNumberHint: Int?,
    val rawText: String,
    val reconstructedText: String?,
    val leadingOrphanText: String?,
    val stops: List<DeliveryStop>,
    val explicitDropNumbers: Map<String, Int>,
    val departureTime: String?
)

object PhotoManifestExtractor {

    private const val MAX_OCR_LONG_EDGE_PX = 2800
    private const val TARGET_PDF_WIDTH = 612f

    private val PAGE_HINT_REGEX = Regex("""\bpage\s+(\d{1,3})(?:\s*(?:of|/)\s*\d{1,3})?\b""", RegexOption.IGNORE_CASE)
    private val ORDER_ID_REGEX = Regex("""\(\s*Order\s*ID\s*:\s*([^)]+)\)""", RegexOption.IGNORE_CASE)
    private val RIGHT_COL_MARKER_REGEX = Regex("""\b(?:Phone|Tel|Mobile|Contact|Arrival|Departure|Delivery\s+time)\s*:""", RegexOption.IGNORE_CASE)
    private val UK_POSTCODE_REGEX = Regex("""\b([A-Z]{1,2}[0-9][A-Z0-9]?\s*[0-9][A-Z]{2})\b""", RegexOption.IGNORE_CASE)
    private val PHONE_HINT_REGEX = Regex("""\b(?:Phone|Tel|Mobile|Contact)\s*[:#-]?\s*(\+?[ \t]*\d[\d \t().-]{7,})""", RegexOption.IGNORE_CASE)
    private val HEADER_NOISE_REGEX = Regex(
        """^(?:route\s*manifest|route\s*summary|route\s*id\s*:|status\s*:|deliveries\s*:|driver\s*:|vehicle\s*:|dispatch\s*:|return\s*:|total\s*packages|page\s+\d+(?:\s+of\s+\d+)?|printed\s+on|generated\s+on|date\s*:|\*{2,}\s*confidential.*|these\s+orders\s+contain\s+age-restricted.*|break\s*:.*)$""",
        RegexOption.IGNORE_CASE
    )
    private val EXPLICIT_STOP_TAG_REGEX = Regex("""(?:^|\n)\s*Stop\s*#(\d+)\b""", RegexOption.IGNORE_CASE)
    private val EXPLICIT_DROP_IN_RAW_REGEX = Regex("""(?:^|\n|\s)(?:stop|drop)\s*#?\s*(\d{1,3})\b""", RegexOption.IGNORE_CASE)

    data class InspectedPhotoMetadata(
        val width: Int,
        val height: Int,
        val orientationLabel: String,
        val displayName: String
    )

    fun inspectPhotoMetadata(context: Context, uri: Uri): InspectedPhotoMetadata {
        val appContext = context.applicationContext
        val name = resolveDisplayName(appContext, uri)
        val exifOrientation = readExifOrientation(appContext, uri)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching {
            appContext.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
        }
        val rawW = bounds.outWidth.coerceAtLeast(0)
        val rawH = bounds.outHeight.coerceAtLeast(0)
        val swapped = exifOrientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            exifOrientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            exifOrientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            exifOrientation == ExifInterface.ORIENTATION_TRANSVERSE
        val effectiveW = if (swapped) rawH else rawW
        val effectiveH = if (swapped) rawW else rawH
        val orientationLabel = when {
            effectiveW <= 0 || effectiveH <= 0 -> "Photo"
            effectiveW > effectiveH -> "Landscape ${effectiveW}×${effectiveH}"
            effectiveH > effectiveW -> "Portrait ${effectiveW}×${effectiveH}"
            else -> "Square ${effectiveW}×${effectiveH}"
        }
        return InspectedPhotoMetadata(
            width = effectiveW,
            height = effectiveH,
            orientationLabel = orientationLabel,
            displayName = name
        )
    }

    fun createCaptureOutputUri(context: Context): Uri {
        val appContext = context.applicationContext
        val dir = File(appContext.cacheDir, "camera_captures").apply { mkdirs() }
        val file = File.createTempFile("route_photo_", ".jpg", dir)
        return androidx.core.content.FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            file
        )
    }

    suspend fun extractFromPhotoUris(
        context: Context,
        uris: List<Uri>,
        onPhotoProgress: ((currentIndex: Int, totalCount: Int, status: String) -> Unit)? = null
    ): PhotoManifestExtractionResult = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) {
            throw IllegalArgumentException("Capture or select at least one photo of the route summary.")
        }

        val appContext = context.applicationContext
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val extractions = mutableListOf<SinglePhotoExtraction>()

        try {
            for ((index, uri) in uris.withIndex()) {
                val displayName = resolveDisplayName(appContext, uri)
                onPhotoProgress?.invoke(
                    index + 1,
                    uris.size,
                    "Reading photo ${index + 1} of ${uris.size} ($displayName)..."
                )

                val uprightBitmap = decodeUprightBitmap(appContext, uri)
                    ?: throw IllegalStateException("Could not open image \"$displayName\".")

                try {
                    val extraction = recognizeAndReconstructPhoto(
                        recognizer = recognizer,
                        bitmap = uprightBitmap,
                        photoIndex = index,
                        displayName = displayName
                    )
                    extractions.add(extraction)
                } finally {
                    if (!uprightBitmap.isRecycled) {
                        uprightBitmap.recycle()
                    }
                }
            }
        } finally {
            runCatching { recognizer.close() }
        }

        mergeAndOrderPhotoExtractions(extractions)
    }

    internal suspend fun extractSinglePhotoFromBitmap(
        bitmap: Bitmap,
        photoIndex: Int,
        displayName: String
    ): SinglePhotoExtraction {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        return try {
            recognizeAndReconstructPhoto(
                recognizer = recognizer,
                bitmap = bitmap,
                photoIndex = photoIndex,
                displayName = displayName
            )
        } finally {
            runCatching { recognizer.close() }
        }
    }

    private suspend fun recognizeAndReconstructPhoto(
        recognizer: com.google.mlkit.vision.text.TextRecognizer,
        bitmap: Bitmap,
        photoIndex: Int,
        displayName: String
    ): SinglePhotoExtraction {
        val initialText = recognizeText(recognizer, InputImage.fromBitmap(bitmap, 0))
        val initialWords = extractOcrWordBoxes(initialText)
        val medianAngle = computeMedianAngle(initialText)

        // If photo was taken rotated 90°/270° and lacked EXIF orientation, auto-correct orientation
        val (bestText, bestWords, bestW, bestH) = if (initialWords.isEmpty() || abs(medianAngle) > 45f) {
            val candidateRotations = if (medianAngle > 45f) listOf(270f, 90f, 180f) else listOf(90f, 270f, 180f)
            var chosenText = initialText
            var chosenWords = initialWords
            var chosenW = bitmap.width
            var chosenH = bitmap.height
            var bestScore = scoreRecognizedText(initialText.text, initialWords.size)

            for (deg in candidateRotations) {
                val rotated = rotateBitmap(bitmap, deg)
                try {
                    val rotResult = recognizeText(recognizer, InputImage.fromBitmap(rotated, 0))
                    val rotWords = extractOcrWordBoxes(rotResult)
                    val score = scoreRecognizedText(rotResult.text, rotWords.size)
                    if (score > bestScore) {
                        bestScore = score
                        chosenText = rotResult
                        chosenWords = rotWords
                        chosenW = rotated.width
                        chosenH = rotated.height
                    }
                } finally {
                    if (!rotated.isRecycled) rotated.recycle()
                }
            }
            QuadResult(chosenText, chosenWords, chosenW, chosenH)
        } else {
            QuadResult(initialText, initialWords, bitmap.width, bitmap.height)
        }

        val orientationLabel = when {
            bestW > bestH -> "Landscape"
            bestH > bestW -> "Portrait"
            else -> "Square"
        }

        return extractSinglePhotoFromWords(
            photoIndex = photoIndex,
            displayName = displayName,
            imageWidth = bestW,
            imageHeight = bestH,
            orientationLabel = orientationLabel,
            fallbackRawText = bestText.text,
            words = bestWords
        )
    }

    private data class QuadResult(
        val text: Text,
        val words: List<OcrWordBox>,
        val width: Int,
        val height: Int
    )

    private fun scoreRecognizedText(raw: String, wordCount: Int): Int {
        val orderMatches = ORDER_ID_REGEX.findAll(raw).count() * 25
        val postcodeMatches = UK_POSTCODE_REGEX.findAll(raw).count() * 12
        return wordCount + orderMatches + postcodeMatches
    }

    private suspend fun recognizeText(
        recognizer: com.google.mlkit.vision.text.TextRecognizer,
        image: InputImage
    ): Text = suspendCancellableCoroutine { cont ->
        recognizer.process(image)
            .addOnSuccessListener { result ->
                if (cont.isActive) cont.resume(result)
            }
            .addOnFailureListener { e ->
                if (cont.isActive) cont.resumeWithException(e)
            }
    }

    private fun extractOcrWordBoxes(visionText: Text): List<OcrWordBox> {
        val boxes = mutableListOf<OcrWordBox>()
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val angle = line.angle
                val elements = line.elements
                if (elements.isEmpty()) {
                    val rect = line.boundingBox ?: continue
                    val t = line.text.trim()
                    if (t.isNotEmpty()) {
                        boxes.add(
                            OcrWordBox(
                                text = t,
                                left = rect.left.toFloat(),
                                top = rect.top.toFloat(),
                                right = rect.right.toFloat(),
                                bottom = rect.bottom.toFloat(),
                                angleDeg = angle
                            )
                        )
                    }
                } else {
                    for (element in elements) {
                        val rect = element.boundingBox ?: continue
                        val t = element.text.trim()
                        if (t.isNotEmpty()) {
                            boxes.add(
                                OcrWordBox(
                                    text = t,
                                    left = rect.left.toFloat(),
                                    top = rect.top.toFloat(),
                                    right = rect.right.toFloat(),
                                    bottom = rect.bottom.toFloat(),
                                    angleDeg = angle
                                )
                            )
                        }
                    }
                }
            }
        }
        return boxes
    }

    private fun computeMedianAngle(visionText: Text): Float {
        val angles = visionText.textBlocks
            .flatMap { it.lines }
            .filter { it.elements.size >= 2 }
            .map { it.angle }
            .sorted()
        return if (angles.isEmpty()) 0f else angles[angles.size / 2]
    }

    internal fun extractSinglePhotoFromWords(
        photoIndex: Int,
        displayName: String,
        imageWidth: Int,
        imageHeight: Int,
        orientationLabel: String = if (imageWidth > imageHeight) "Landscape" else "Portrait",
        fallbackRawText: String = "",
        words: List<OcrWordBox>
    ): SinglePhotoExtraction {
        val rawSpans = convertOcrWordsToPdfSpans(
            words = words,
            imageWidth = imageWidth.coerceAtLeast(1).toFloat(),
            imageHeight = imageHeight.coerceAtLeast(1).toFloat()
        )
        val spans = normalizeAndSplitSpans(rawSpans)

        val (leftColMaxX, rightColMinX) = detectAdaptiveColumnBounds(spans, TARGET_PDF_WIDTH)

        // First reconstruct anchored rows WITHOUT header/orphan top lines so cut-off fragments don't create phantom stops
        val exactTableText = PdfManifestExtractor.reconstructRouteTableFromSpans(
            spans = spans,
            pageWidth = TARGET_PDF_WIDTH,
            includeHeader = false,
            leftColMaxX = leftColMaxX,
            rightColMinX = rightColMinX,
            anchorVerticalPadding = 6f,
            useSequentialStopFallback = false
        )

        val leadingOrphan = extractLeadingOrphanText(spans, leftColMaxX, rightColMinX)

        val normalizedFallback = normalizeOcrText(
            if (spans.isNotEmpty()) {
                reconstructStructuredFallbackText(spans, leftColMaxX, rightColMinX)
            } else {
                splitMergedRawTextLines(fallbackRawText)
            }
        )

        val candidateText = exactTableText?.takeIf { it.isNotBlank() } ?: normalizedFallback
        val parsedStops = if (candidateText.isNotBlank()) {
            DeliveryParser.parseDeliveryList(candidateText)
                .map { it.copy(delivered = false, deliveredAt = null) }
        } else {
            emptyList()
        }

        // Track which parsed stops genuinely had an explicit drop number in paperwork vs auto-sequence
        val explicitDropsByStopId = mutableMapOf<String, Int>()
        if (exactTableText != null) {
            val tableBlocks = exactTableText.split(Regex("""\n{2,}"""))
                .filter { block ->
                    block.lines().any { line ->
                        line.startsWith("Customer Name:", ignoreCase = true) ||
                            line.startsWith("Order ID:", ignoreCase = true) ||
                            line.startsWith("Address:", ignoreCase = true)
                    }
                }
            for (stop in parsedStops) {
                val matchingBlock = tableBlocks.find { block ->
                    val blockOrder = Regex("""Order ID:\s*(.+)""", RegexOption.IGNORE_CASE).find(block)?.groupValues?.getOrNull(1)?.trim()
                    val blockName = Regex("""Customer Name:\s*(.+)""", RegexOption.IGNORE_CASE).find(block)?.groupValues?.getOrNull(1)?.trim()
                    (!blockOrder.isNullOrBlank() && blockOrder.equals(stop.orderId, ignoreCase = true)) ||
                        (!blockName.isNullOrBlank() && blockName.equals(stop.name, ignoreCase = true))
                }
                if (matchingBlock != null) {
                    EXPLICIT_STOP_TAG_REGEX.find(matchingBlock)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { dropInt ->
                        explicitDropsByStopId[stop.id] = dropInt
                    }
                }
            }
        } else {
            val rawBlocks = candidateText.split(Regex("""\n\s*[-=]{3,}\s*\n|\n{2,}"""))
            for ((idx, stop) in parsedStops.withIndex()) {
                val blockText = rawBlocks.getOrNull(idx).orEmpty()
                if (EXPLICIT_DROP_IN_RAW_REGEX.containsMatchIn(blockText)) {
                    stop.dropNumber?.toIntOrNull()?.let { explicitDropsByStopId[stop.id] = it }
                }
            }
        }

        val combinedMetaText = listOfNotNull(exactTableText, normalizedFallback, fallbackRawText)
            .joinToString("\n")
        val pageHint = PAGE_HINT_REGEX.find(combinedMetaText)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val departure = DeliveryParser.extractDepartureTime(combinedMetaText)

        return SinglePhotoExtraction(
            photoIndex = photoIndex,
            displayName = displayName,
            width = imageWidth,
            height = imageHeight,
            orientationLabel = orientationLabel,
            pageNumberHint = pageHint,
            rawText = normalizedFallback,
            reconstructedText = exactTableText ?: normalizedFallback.takeIf { it.isNotBlank() },
            leadingOrphanText = leadingOrphan,
            stops = parsedStops,
            explicitDropNumbers = explicitDropsByStopId,
            departureTime = departure
        )
    }

    internal fun convertOcrWordsToPdfSpans(
        words: List<OcrWordBox>,
        imageWidth: Float,
        imageHeight: Float
    ): List<PdfTextSpan> {
        if (words.isEmpty()) return emptyList()

        // 1. Optional gentle de-skew around image center using median line angle (between 0.35° and 25°)
        val validAngles = words.map { it.angleDeg }.filter { abs(it) <= 25f }.sorted()
        val medianAngle = if (validAngles.isNotEmpty()) validAngles[validAngles.size / 2] else 0f
        val applyDeskew = abs(medianAngle) >= 0.35f
        val rad = Math.toRadians(medianAngle.toDouble())
        val cosA = cos(rad).toFloat()
        val sinA = sin(rad).toFloat()
        val centerX = imageWidth / 2f
        val centerY = imageHeight / 2f

        val rotatedWords = words.map { w ->
            if (!applyDeskew) {
                w
            } else {
                val wx = (w.left + w.right) / 2f - centerX
                val wy = (w.top + w.bottom) / 2f - centerY
                val newCx = wx * cosA + wy * sinA + centerX
                val newCy = -wx * sinA + wy * cosA + centerY
                val halfW = (w.right - w.left) / 2f
                val halfH = (w.bottom - w.top) / 2f
                w.copy(
                    left = newCx - halfW,
                    right = newCx + halfW,
                    top = newCy - halfH,
                    bottom = newCy + halfH
                )
            }
        }

        // 2. Compute horizontal bounds across actual text content (handles monitor photos with desk margins)
        val minTextLeft = rotatedWords.minOf { it.left }
        val maxTextRight = rotatedWords.maxOf { it.right }
        val contentSpanX = (maxTextRight - minTextLeft).coerceAtLeast(imageWidth * 0.35f)
        val xScale = (TARGET_PDF_WIDTH - 72f) / contentSpanX // map text region cleanly into ~36..576pt

        // 3. Normalize vertical line scale so median text height matches ~10.5pt PDF typography
        val heights = rotatedWords.map { (it.bottom - it.top).coerceAtLeast(4f) }.sorted()
        val medianHeight = heights[heights.size / 2].coerceAtLeast(6f)
        val yScale = (10.5f / medianHeight).coerceIn(0.05f, 3.0f)

        // Adaptive column gap threshold so columns stay split even on wide photos of PC monitors
        val charWidths = rotatedWords
            .filter { it.text.length >= 2 }
            .map { ((it.right - it.left).coerceAtLeast(2f) * xScale) / it.text.length.toFloat() }
            .sorted()
        val medianCharW = if (charWidths.isNotEmpty()) charWidths[charWidths.size / 2].coerceIn(3.0f, 16.0f) else 5.0f
        val columnGapThreshold = maxOf(8.5f, medianCharW * 1.95f).coerceAtMost(28.0f)

        val glyphs = rotatedWords.map { w ->
            val normX = 36f + (w.left - minTextLeft) * xScale
            val normW = ((w.right - w.left).coerceAtLeast(2f)) * xScale
            val normY = ((w.top + w.bottom) / 2f) * yScale
            PdfGlyph(
                unicode = w.text.replace("\u00A0", " "),
                x = normX,
                y = normY,
                width = normW
            )
        }

        return PdfManifestExtractor.buildHorizontalSpans(
            glyphs = glyphs,
            yTolerance = 2.5f,
            columnGapThreshold = columnGapThreshold
        )
    }

    /**
     * Repairs common OCR keyword confusions (e.g. "Order lD;", "Drop off;") and splits any columns
     * or fields that landed inside the same horizontal span so nothing merges onto one line.
     */
    private fun normalizeAndSplitSpans(spans: List<PdfTextSpan>): List<PdfTextSpan> {
        if (spans.isEmpty()) return emptyList()
        val result = mutableListOf<PdfTextSpan>()

        for (span in spans) {
            val repaired = repairStructuredOcrKeywords(span.text)
            if (repaired.isBlank()) continue

            // If a left/center span starts with a standalone drop # glued onto Customer (Order ID: ...), separate it cleanly
            val leadingDropOrderMatch = Regex("""^(\d{1,3})\s+(.+\(\s*Order\s*ID\s*:.*)$""", RegexOption.IGNORE_CASE)
                .find(repaired)
            if (leadingDropOrderMatch != null && span.x < TARGET_PDF_WIDTH * 0.25f) {
                val dropNum = leadingDropOrderMatch.groupValues[1]
                val customerPart = leadingDropOrderMatch.groupValues[2].trim()
                result.add(PdfTextSpan(x = 38f, y = span.y, text = dropNum))
                splitInlineSpanFields(
                    x = maxOf(span.x + 26f, TARGET_PDF_WIDTH * 0.145f),
                    y = span.y,
                    text = customerPart,
                    out = result
                )
            } else {
                splitInlineSpanFields(x = span.x, y = span.y, text = repaired, out = result)
            }
        }
        return result
    }

    private fun splitInlineSpanFields(
        x: Float,
        y: Float,
        text: String,
        out: MutableList<PdfTextSpan>
    ) {
        // Split inline right-column markers ("Phone:", "Arrival:", "Departure:", "Delivery time:") to right column
        val rightSplitParts = text.split(
            Regex("""\s+(?=(?:Phone|Tel|Mobile|Contact|Arrival|Departure|Delivery\s+time)\s*:)""", RegexOption.IGNORE_CASE)
        )
        var subLineOffset = 0f
        for ((partIdx, rawPart) in rightSplitParts.withIndex()) {
            val part = rawPart.trim()
            if (part.isBlank()) continue
            val isRightMarker = partIdx > 0 && RIGHT_COL_MARKER_REGEX.containsMatchIn(part)
            if (isRightMarker) {
                out.add(PdfTextSpan(x = maxOf(x, TARGET_PDF_WIDTH * 0.68f), y = y, text = part))
                continue
            }

            // Split inline center-column structured field boundaries so address, slot, name, notes never share 1 line
            val lineParts = part.split(
                Regex("""\s+(?=(?:Customer\s*Name|Order\s*ID|Address|Delivery\s*Address|Time\s*Slot|Drop-off|Instructions|Delivery\s*notes|Driver\s*notes|Notes)\s*:)""", RegexOption.IGNORE_CASE)
            )
            for (lp in lineParts) {
                val trimmed = lp.trim()
                if (trimmed.isNotBlank()) {
                    out.add(PdfTextSpan(x = x, y = y + subLineOffset, text = trimmed))
                    subLineOffset += 4.5f
                }
            }
        }
    }

    private fun repairStructuredOcrKeywords(raw: String): String {
        var s = raw
            .replace("\u00A0", " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        // Normalize bracketed OCR confusions of (Order ID: 12345)
        s = s.replace(
            Regex("""[(\[{]\s*(?:[O0]rder|[O0]rc[lI]er)\s*(?:[I1l|]D|ld|Id)?\s*[:;.]\s*([^)\]}]+)[)\]}]""", RegexOption.IGNORE_CASE)
        ) { m ->
            "(Order ID: ${m.groupValues[1].trim()})"
        }
        // Normalize unbracketed "Name Order ID: 12345" (only when text precedes Order ID on same span)
        if (!s.contains("(") && Regex("""^.+?\s+(?:[O0]rder)\s*(?:[I1l|]D|Id)\s*[:;]\s*([A-Za-z0-9#-]+)""", RegexOption.IGNORE_CASE).containsMatchIn(s)) {
            s = s.replace(
                Regex("""^(.+?)\s+(?:[O0]rder)\s*(?:[I1l|]D|Id)\s*[:;]\s*([A-Za-z0-9#-]+)(.*)$""", RegexOption.IGNORE_CASE)
            ) { m ->
                val prefix = m.groupValues[1].trim()
                val orderVal = m.groupValues[2].trim()
                val suffix = m.groupValues[3].trim()
                if (prefix.isNotBlank() && !prefix.endsWith(":")) {
                    "$prefix (Order ID: $orderVal)${if (suffix.isNotEmpty()) " $suffix" else ""}"
                } else {
                    "Order ID: $orderVal${if (suffix.isNotEmpty()) " $suffix" else ""}"
                }
            }
        }
        // Normalize common label punctuation OCR slips (":" -> ";" or ".")
        s = s.replace(Regex("""\bDrop[\s-]*[o0]ff\s*[:;.]""", RegexOption.IGNORE_CASE), "Drop-off:")
            .replace(Regex("""\b(Phone|Tel|Mobile|Contact|Arrival|Departure|Instructions|Notes|Address|Customer\s+Name|Time\s+Slot)\s*[;.]\s*""", RegexOption.IGNORE_CASE)) { m ->
                "${m.groupValues[1]}: "
            }
            .replace(Regex("""\bDe[l1i]ivery\s+time\s*[:;.]""", RegexOption.IGNORE_CASE), "Delivery time:")
            .replace(Regex("""\bDelivery\s+notes\s*[:;.]""", RegexOption.IGNORE_CASE), "Delivery notes:")
        return s.trim()
    }

    internal fun detectAdaptiveColumnBounds(
        spans: List<PdfTextSpan>,
        pageWidth: Float = TARGET_PDF_WIDTH
    ): Pair<Float, Float> {
        val orderAnchors = spans.filter { ORDER_ID_REGEX.containsMatchIn(it.text) }
        val minAnchorX = orderAnchors.minOfOrNull { it.x }

        val leftColMaxX = if (minAnchorX != null) {
            val leftDropOrClock = spans.filter {
                it.x < minAnchorX - 4f &&
                    (it.text.trim().matches(Regex("""^(?:Stop\s*#|Drop\s*#)?#?\d{1,3}[.)]?$""", RegexOption.IGNORE_CASE)) ||
                        it.text.trim().matches(Regex("""^\d{1,2}:\d{2}(?:\s*[-–]\s*\d{1,2}:\d{2})?$""")))
            }
            val rightEdgeOfLeftCol = leftDropOrClock.maxOfOrNull { it.x + (it.text.length * 5.2f) }
            if (rightEdgeOfLeftCol != null && rightEdgeOfLeftCol < minAnchorX) {
                ((rightEdgeOfLeftCol + minAnchorX) / 2f).coerceIn(0f, pageWidth * 0.28f)
            } else {
                // No left drop/slot column to the left of the center customer column
                0f
            }
        } else {
            // Even without Order IDs, look for left-margin drop numbers / clock tokens vs wider body text
            val leftDropOrClockMax = spans
                .filter {
                    it.x < pageWidth * 0.24f &&
                        (it.text.trim().matches(Regex("""^(?:Stop\s*#|Drop\s*#)?#?\d{1,3}[.)]?$""", RegexOption.IGNORE_CASE)) ||
                            it.text.trim().matches(Regex("""^\d{1,2}:\d{2}(?:\s*[-–]\s*\d{1,2}:\d{2})?$""")))
                }
                .maxOfOrNull { it.x }
            if (leftDropOrClockMax != null) {
                (leftDropOrClockMax + 14f).coerceIn(0f, pageWidth * 0.26f)
            } else {
                0f
            }
        }

        val rightMarkers = spans.filter {
            it.x > leftColMaxX + pageWidth * 0.28f && RIGHT_COL_MARKER_REGEX.containsMatchIn(it.text)
        }
        val minRightX = rightMarkers.minOfOrNull { it.x }
        val rightColMinX = if (minRightX != null) {
            (minRightX - 8f).coerceIn(leftColMaxX + pageWidth * 0.30f, pageWidth * 0.85f)
        } else {
            pageWidth * 0.67f
        }

        return leftColMaxX to rightColMinX
    }

    private fun extractLeadingOrphanText(
        spans: List<PdfTextSpan>,
        leftColMaxX: Float,
        rightColMinX: Float
    ): String? {
        val firstAnchor = spans
            .filter { it.x >= leftColMaxX && it.x < rightColMinX && ORDER_ID_REGEX.containsMatchIn(it.text) }
            .minByOrNull { it.y } ?: return null

        val aboveSpans = spans.filter { it.y < firstAnchor.y - 6f }
        if (aboveSpans.isEmpty()) return null

        val lines = PdfManifestExtractor.groupSpansIntoLines(aboveSpans, yTolerance = 2.5f)
            .map { line -> line.joinToString(" ") { it.text }.trim() }
            .filter { line -> line.isNotBlank() && !HEADER_NOISE_REGEX.matches(line) }

        if (lines.isEmpty()) return null
        val joined = lines.joinToString("\n")
        val hasDeliverySignal = UK_POSTCODE_REGEX.containsMatchIn(joined) ||
            PHONE_HINT_REGEX.containsMatchIn(joined) ||
            DeliveryParser.parseTimeSlot(joined) != null ||
            Regex("""\b\d{1,2}:\d{2}\b""").findAll(joined).count() >= 2 ||
            joined.contains("Drop-off", ignoreCase = true) ||
            joined.contains("Instructions", ignoreCase = true)
        return joined.takeIf { hasDeliverySignal }
    }

    /**
     * Reconstructs cleanly separated per-stop multi-line manifest blocks (mirroring PDF/text output)
     * when OCR did not match anchored "(Order ID: ...)" table rows. Never merges left/center/right
     * table columns or multiple fields onto a single line.
     */
    private fun reconstructStructuredFallbackText(
        spans: List<PdfTextSpan>,
        leftColMaxX: Float,
        rightColMinX: Float
    ): String {
        val visualRows = PdfManifestExtractor.groupSpansIntoLines(spans, yTolerance = 2.5f)
        if (visualRows.isEmpty()) return ""

        val rowYs = visualRows.map { row -> row.minOf { it.y } }
        val rowSteps = rowYs.zipWithNext { a, b -> (b - a).coerceAtLeast(0f) }
            .filter { it > 3.0f && it < 45f }
            .sorted()
        val medianRowStep = if (rowSteps.isNotEmpty()) rowSteps[rowSteps.size / 2] else 11.5f
        val paragraphGapThreshold = maxOf(medianRowStep * 1.48f, 15.5f)

        val blocks = mutableListOf<MutableList<String>>()
        var currentBlock = mutableListOf<String>()
        var currentHasBody = false
        var currentHasPostcode = false
        var prevRowY: Float? = null

        fun flushCurrentBlock() {
            if (currentBlock.isNotEmpty()) {
                blocks.add(currentBlock)
                currentBlock = mutableListOf()
            }
            currentHasBody = false
            currentHasPostcode = false
        }

        val hasLeftMarginColumn = leftColMaxX > 0f &&
            spans.any { span ->
                span.x < leftColMaxX &&
                    (span.text.trim().matches(Regex("""^(?:Stop\s*#|Drop\s*#)?\d{1,3}$""", RegexOption.IGNORE_CASE)) ||
                        span.text.trim().matches(Regex("""^\d{1,2}:\d{2}(?:\s*[-–]\s*\d{1,2}:\d{2})?$""")))
            } &&
            spans.none { span ->
                span.x < leftColMaxX && span.text.trim().length > 14 && span.text.any { it.isLetter() }
            }
        val hasRightTelemetryColumn = spans.any { span ->
            span.x >= rightColMinX && RIGHT_COL_MARKER_REGEX.containsMatchIn(span.text)
        }

        for ((rowIdx, rowSpans) in visualRows.withIndex()) {
            val rowY = rowYs[rowIdx]
            val yGap = prevRowY?.let { rowY - it } ?: 0f
            prevRowY = rowY

            val leftSpans = if (hasLeftMarginColumn) rowSpans.filter { it.x < leftColMaxX } else emptyList()
            val rightSpans = if (hasRightTelemetryColumn) rowSpans.filter { it.x >= rightColMinX } else emptyList()
            val centerSpans = rowSpans.filter { span ->
                (!hasLeftMarginColumn || span.x >= leftColMaxX) &&
                    (!hasRightTelemetryColumn || span.x < rightColMinX)
            }

            val leftText = leftSpans.joinToString(" ") { it.text }.trim()
            val centerText = centerSpans.joinToString(" ") { it.text }.trim()
            val rightText = rightSpans.joinToString(" ") { it.text }.trim()

            // Header / route-level metadata before the first stop stays in its own header block
            val combinedRow = listOf(leftText, centerText, rightText).filter { it.isNotBlank() }.joinToString(" ")
            if (HEADER_NOISE_REGEX.matches(combinedRow)) {
                if (DeliveryParser.extractDepartureTime(combinedRow) != null) {
                    if (currentHasBody) flushCurrentBlock()
                    currentBlock.add(combinedRow)
                    flushCurrentBlock()
                }
                continue
            }

            val leftDropMatch = Regex("""^(?:Stop\s*#|Drop\s*#)?(\d{1,3})$""", RegexOption.IGNORE_CASE).find(leftText)
            val centerStartStop = Regex("""^(?:Stop\s*#?\s*\d+\b|Drop\s*#?\s*\d+\b|Customer\s*Name\s*:|\d{1,3}[.)]\s+\D)""", RegexOption.IGNORE_CASE)
                .containsMatchIn(centerText)
            val isNewStopByGap = currentHasBody && yGap > paragraphGapThreshold
            val isNewStopByDropNum = currentHasBody && leftDropMatch != null
            val isNewStopByHeader = currentHasBody && (centerStartStop || ORDER_ID_REGEX.containsMatchIn(centerText))
            val isNewStopAfterCompletedAddress = currentHasPostcode &&
                centerText.isNotBlank() &&
                !centerText.contains(":") &&
                !UK_POSTCODE_REGEX.containsMatchIn(centerText) &&
                !Regex("""\b(?:street|st|road|rd|avenue|ave|lane|ln|drive|dr|close|cl|way|court|ct|crescent|cres)\b""", RegexOption.IGNORE_CASE).containsMatchIn(centerText) &&
                leftDropMatch == null &&
                !Regex("""^\d{1,2}:\d{2}$""").matches(leftText)

            if (isNewStopByGap || isNewStopByDropNum || isNewStopByHeader || isNewStopAfterCompletedAddress) {
                flushCurrentBlock()
            }

            if (leftDropMatch != null) {
                currentBlock.add("Stop #${leftDropMatch.groupValues[1]}")
            } else if (leftText.isNotBlank()) {
                currentBlock.add(leftText)
            }

            if (centerText.isNotBlank()) {
                for (subLine in splitMergedRawTextLines(centerText).lines()) {
                    val trimmed = subLine.trim()
                    if (trimmed.isBlank()) continue
                    if (Regex("""^(?:Arrival|Departure|Delivery\s+time)\s*:""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)) {
                        continue
                    }
                    currentBlock.add(trimmed)
                    currentHasBody = true
                    if (UK_POSTCODE_REGEX.containsMatchIn(trimmed)) {
                        currentHasPostcode = true
                    }
                }
            }

            if (rightText.isNotBlank()) {
                for (subLine in splitMergedRawTextLines(rightText).lines()) {
                    val trimmed = subLine.trim()
                    if (trimmed.isBlank()) continue
                    if (PHONE_HINT_REGEX.containsMatchIn(trimmed)) {
                        val cleanedPhone = PHONE_HINT_REGEX.find(trimmed)?.groupValues?.getOrNull(1)
                            ?.let { DeliveryParser.cleanPhone(it) }
                        if (!cleanedPhone.isNullOrBlank()) {
                            currentBlock.add("Phone: $cleanedPhone")
                        }
                    } else if (!Regex("""^(?:Arrival|Departure|Delivery\s+time|BREAK)\s*:""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed) &&
                        !Regex("""^\d+(?:\.\d+)?\s*kg$""", RegexOption.IGNORE_CASE).matches(trimmed)
                    ) {
                        currentBlock.add(trimmed)
                    }
                }
            }
        }
        flushCurrentBlock()

        return blocks.joinToString("\n\n") { lines -> lines.joinToString("\n") }
    }

    private fun splitMergedRawTextLines(raw: String): String {
        val repaired = repairStructuredOcrKeywords(raw.replace("\r\n", "\n").replace("\r", "\n"))
        return repaired.lines().joinToString("\n") { line ->
            line.replace(
                Regex("""\s+(?=(?:Customer\s*Name|Order\s*ID|Address|Delivery\s*Address|Time\s*Slot|Phone|Tel|Mobile|Contact|Drop-off|Instructions|Delivery\s*notes|Driver\s*notes|Notes|Arrival|Departure|Delivery\s+time)\s*:)""", RegexOption.IGNORE_CASE),
                "\n"
            )
        }
    }

    /**
     * Combines multiple photo extractions taken in arbitrary order (portrait/landscape, overlapping,
     * or with deliveries split across photo boundaries), stitches boundary fragments, deduplicates
     * repeated rows, and restores exact paperwork drop order.
     */
    internal fun mergeAndOrderPhotoExtractions(
        extractions: List<SinglePhotoExtraction>
    ): PhotoManifestExtractionResult {
        if (extractions.isEmpty()) {
            throw IllegalArgumentException("No photos were provided for route extraction.")
        }

        val routeDeparture = extractions.firstNotNullOfOrNull { it.departureTime }

        data class MutableStopRecord(
            var stop: DeliveryStop,
            var explicitDrop: Int?,
            val pageHint: Int?,
            val photoIndex: Int,
            val inPhotoOrder: Int
        )

        val records = mutableListOf<MutableStopRecord>()

        // 1. Collect all stops from all photos and merge overlapping / duplicate deliveries
        for (ext in extractions) {
            for ((idx, stop) in ext.stops.withIndex()) {
                val explicitDrop = ext.explicitDropNumbers[stop.id]
                val incomingNormalizedDrop = explicitDrop?.toString() ?: stop.dropNumber

                val matchIdx = records.indexOfFirst { existing ->
                    areSameDelivery(
                        a = existing.stop,
                        aExplicitDrop = existing.explicitDrop,
                        b = stop,
                        bExplicitDrop = explicitDrop
                    )
                }

                if (matchIdx >= 0) {
                    val existing = records[matchIdx]
                    val mergedStop = mergeTwoStops(
                        primary = existing.stop,
                        primaryExplicitDrop = existing.explicitDrop,
                        secondary = stop.copy(dropNumber = incomingNormalizedDrop),
                        secondaryExplicitDrop = explicitDrop
                    )
                    val bestExplicitDrop = existing.explicitDrop ?: explicitDrop
                    val bestPageHint = listOfNotNull(existing.pageHint, ext.pageNumberHint).minOrNull()
                    records[matchIdx] = existing.copy(
                        stop = mergedStop,
                        explicitDrop = bestExplicitDrop,
                        pageHint = bestPageHint
                    )
                } else {
                    records.add(
                        MutableStopRecord(
                            stop = stop.copy(dropNumber = incomingNormalizedDrop),
                            explicitDrop = explicitDrop,
                            pageHint = ext.pageNumberHint,
                            photoIndex = ext.photoIndex,
                            inPhotoOrder = idx
                        )
                    )
                }
            }
        }

        // 2. Stitch leading orphan fragments (top of a photo cut mid-stop from previous drop N-1)
        for (ext in extractions) {
            val orphan = ext.leadingOrphanText ?: continue
            val firstExplicitInPhoto = ext.stops.firstOrNull()?.let { ext.explicitDropNumbers[it.id] }
            val targetDrop = firstExplicitInPhoto?.minus(1)
            val targetIdx = if (targetDrop != null && targetDrop >= 1) {
                records.indexOfFirst { it.explicitDrop == targetDrop || it.stop.dropNumber?.toIntOrNull() == targetDrop }
            } else {
                -1
            }

            if (targetIdx >= 0) {
                val target = records[targetIdx]
                records[targetIdx] = target.copy(
                    stop = enrichStopFromOrphanFragment(target.stop, orphan)
                )
            } else {
                // Check if orphan matches an incomplete stop by UK postcode or phone
                val orphanPostcode = UK_POSTCODE_REGEX.find(orphan)?.groupValues?.getOrNull(1)?.replace(" ", "")?.uppercase()
                val orphanPhone = PHONE_HINT_REGEX.find(orphan)?.groupValues?.getOrNull(1)?.let { DeliveryParser.cleanPhone(it) }
                val fuzzyIdx = records.indexOfFirst { rec ->
                    val addrCompact = rec.stop.address.replace(" ", "").uppercase()
                    (!orphanPostcode.isNullOrBlank() && addrCompact.contains(orphanPostcode)) ||
                        (!orphanPhone.isNullOrBlank() && orphanPhone.length >= 8 && rec.stop.phone == orphanPhone)
                }
                if (fuzzyIdx >= 0) {
                    val target = records[fuzzyIdx]
                    records[fuzzyIdx] = target.copy(
                        stop = enrichStopFromOrphanFragment(target.stop, orphan)
                    )
                } else if (ext.photoIndex > 0) {
                    // Adjacent fallback: stitch onto the last stop from the immediately preceding photo if incomplete
                    val prevLastIdx = records.indexOfLast { it.photoIndex == ext.photoIndex - 1 }
                    if (prevLastIdx >= 0) {
                        val prevStop = records[prevLastIdx].stop
                        val looksIncomplete = !UK_POSTCODE_REGEX.containsMatchIn(prevStop.address) ||
                            prevStop.phone.isBlank() || prevStop.phone == "N/A" ||
                            prevStop.timeWindow == null
                        if (looksIncomplete) {
                            records[prevLastIdx] = records[prevLastIdx].copy(
                                stop = enrichStopFromOrphanFragment(prevStop, orphan)
                            )
                        }
                    }
                }
            }
        }

        // 3. Reconstruct true paperwork order across all photos (handling out-of-order captures)
        val sortedRecords = records.sortedWith(
            compareBy<MutableStopRecord>(
                { it.explicitDrop ?: Int.MAX_VALUE },
                { it.pageHint ?: Int.MAX_VALUE },
                { it.photoIndex },
                { it.inPhotoOrder }
            )
        )

        val orderedStops = sortedRecords.mapIndexed { index, rec ->
            val trueSequence = index + 1
            val finalDropNumber = rec.explicitDrop?.toString()
                ?: rec.stop.dropNumber?.takeIf { rec.explicitDrop != null }
                ?: trueSequence.toString()
            rec.stop.copy(
                sourceSequence = trueSequence,
                dropNumber = finalDropNumber,
                delivered = false,
                deliveredAt = null
            )
        }

        val photoSummaries = extractions.map { ext ->
            PhotoExtractionSummary(
                photoIndex = ext.photoIndex,
                displayName = ext.displayName,
                width = ext.width,
                height = ext.height,
                orientationLabel = ext.orientationLabel,
                pageNumberHint = ext.pageNumberHint,
                matchedStopsCount = ext.stops.size
            )
        }

        val combinedText = buildString {
            routeDeparture?.let { appendLine("Dispatch: $it") }
            for (stop in orderedStops) {
                appendLine("Stop #${stop.dropNumber ?: stop.sourceSequence}")
                appendLine("Customer Name: ${stop.name}")
                stop.orderId?.takeIf { it.isNotBlank() }?.let { appendLine("Order ID: $it") }
                if (stop.phone.isNotBlank()) appendLine("Phone: ${stop.phone}")
                appendLine("Address: ${stop.address}")
                stop.timeWindow?.let { tw ->
                    appendLine("Time Slot: ${tw.startTime} - ${tw.endTime}")
                }
                if (stop.notes.isNotBlank()) appendLine("Delivery Notes: ${stop.notes}")
                appendLine()
            }
        }.trim()

        val sourceLabel = if (extractions.size == 1) {
            extractions.first().displayName
        } else {
            "${extractions.size} Route Photos"
        }

        val rawVerificationSources = extractions.flatMap { listOfNotNull(it.rawText, it.reconstructedText, it.leadingOrphanText) } +
            listOf(combinedText)
        val verification = ManifestVerifier.verifyDrops(
            rawTextSources = rawVerificationSources,
            extractedStops = orderedStops
        )

        return PhotoManifestExtractionResult(
            sourceName = sourceLabel,
            photoCount = extractions.size,
            stops = orderedStops,
            extractedDeparture = routeDeparture,
            photoSummaries = photoSummaries,
            reconstructedText = combinedText,
            verification = verification
        )
    }

    internal fun areSameDelivery(
        a: DeliveryStop,
        aExplicitDrop: Int?,
        b: DeliveryStop,
        bExplicitDrop: Int?
    ): Boolean {
        val aOrder = a.orderId?.trim()?.takeIf { it.isNotBlank() && !it.startsWith("ORD-", ignoreCase = true) }
        val bOrder = b.orderId?.trim()?.takeIf { it.isNotBlank() && !it.startsWith("ORD-", ignoreCase = true) }
        if (aOrder != null && bOrder != null && aOrder.equals(bOrder, ignoreCase = true)) {
            return true
        }

        val aNameNorm = normalizeIdentityName(a.name)
        val bNameNorm = normalizeIdentityName(b.name)
        val namesCompatible = aNameNorm.isBlank() || bNameNorm.isBlank() ||
            aNameNorm == bNameNorm ||
            aNameNorm.contains(bNameNorm) ||
            bNameNorm.contains(aNameNorm)

        if (aExplicitDrop != null && bExplicitDrop != null && aExplicitDrop == bExplicitDrop) {
            val aAddrNorm = normalizeAddressKey(a.address)
            val bAddrNorm = normalizeAddressKey(b.address)
            val addrCompatible = aAddrNorm.isBlank() || bAddrNorm.isBlank() ||
                aAddrNorm.take(12) == bAddrNorm.take(12)
            if (namesCompatible || addrCompatible) return true
        }

        val aPhone = a.phone.filter { it.isDigit() }
        val bPhone = b.phone.filter { it.isDigit() }
        if (aPhone.length >= 8 && aPhone == bPhone && namesCompatible) {
            return true
        }

        if (aNameNorm.length >= 4 && aNameNorm == bNameNorm) {
            val aPostcode = UK_POSTCODE_REGEX.find(a.address)?.groupValues?.getOrNull(1)?.replace(" ", "")?.uppercase()
            val bPostcode = UK_POSTCODE_REGEX.find(b.address)?.groupValues?.getOrNull(1)?.replace(" ", "")?.uppercase()
            if (aPostcode != null && aPostcode == bPostcode) return true

            val aPrefix = normalizeAddressKey(a.address).take(14)
            val bPrefix = normalizeAddressKey(b.address).take(14)
            if (aPrefix.length >= 8 && aPrefix == bPrefix) return true
        }

        return false
    }

    private fun mergeTwoStops(
        primary: DeliveryStop,
        primaryExplicitDrop: Int?,
        secondary: DeliveryStop,
        secondaryExplicitDrop: Int?
    ): DeliveryStop {
        val mergedName = chooseBestName(primary.name, secondary.name)
        val mergedOrderId = chooseBestOrderId(primary.orderId, secondary.orderId)
        val mergedDrop = when {
            primaryExplicitDrop != null -> primaryExplicitDrop.toString()
            secondaryExplicitDrop != null -> secondaryExplicitDrop.toString()
            else -> primary.dropNumber ?: secondary.dropNumber
        }
        val mergedPhone = chooseBestPhone(primary.phone, secondary.phone)
        val mergedAddress = chooseBestAddress(primary.address, secondary.address)
        val mergedWindow = primary.timeWindow ?: secondary.timeWindow
        val mergedNotes = mergeDistinctNotes(primary.notes, secondary.notes)

        return primary.copy(
            name = mergedName,
            orderId = mergedOrderId,
            dropNumber = mergedDrop,
            phone = mergedPhone,
            address = mergedAddress,
            timeWindow = mergedWindow,
            notes = mergedNotes
        )
    }

    private fun enrichStopFromOrphanFragment(stop: DeliveryStop, orphanText: String): DeliveryStop {
        val orphanPostcode = UK_POSTCODE_REGEX.find(orphanText)?.groupValues?.getOrNull(1)?.trim()
        val updatedAddress = if (!orphanPostcode.isNullOrBlank() && !UK_POSTCODE_REGEX.containsMatchIn(stop.address)) {
            if (stop.address.startsWith("Central Delivery Stop", ignoreCase = true)) {
                DeliveryParser.cleanAddress(orphanText).ifBlank { stop.address }
            } else {
                "${stop.address.trimEnd(',', ' ')}, $orphanPostcode"
            }
        } else {
            stop.address
        }

        val updatedPhone = if (stop.phone.isBlank()) {
            PHONE_HINT_REGEX.find(orphanText)?.groupValues?.getOrNull(1)?.let { DeliveryParser.cleanPhone(it) }.orEmpty()
        } else {
            stop.phone
        }

        val clockMatches = Regex("""\b(\d{1,2}:\d{2})\b""")
            .findAll(
                orphanText.lines()
                    .filterNot { line ->
                        line.contains("Arrival:", ignoreCase = true) ||
                            line.contains("Departure:", ignoreCase = true) ||
                            line.contains("Delivery time:", ignoreCase = true) ||
                            line.contains("BREAK:", ignoreCase = true)
                    }
                    .joinToString("\n")
            )
            .map { it.groupValues[1] }
            .toList()
        val updatedWindow: DeliveryTimeWindow? = stop.timeWindow
            ?: DeliveryParser.parseTimeSlot(orphanText)
            ?: if (clockMatches.size >= 2) {
                DeliveryParser.parseTimeSlot("${clockMatches[0]} - ${clockMatches[1]}")
            } else {
                null
            }

        val orphanNotesLines = orphanText.lines()
            .filter { line ->
                line.contains("Drop-off", ignoreCase = true) ||
                    line.contains("Instructions", ignoreCase = true) ||
                    line.contains("Notes", ignoreCase = true)
            }
            .map { it.replace(Regex("""^\s*\d{1,2}:\d{2}\s+"""), "").trim() }
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()
        val updatedNotes = mergeDistinctNotes(stop.notes, orphanNotesLines)

        return stop.copy(
            address = updatedAddress,
            phone = updatedPhone,
            timeWindow = updatedWindow,
            notes = updatedNotes
        )
    }

    private fun chooseBestName(a: String, b: String): String {
        val aReal = a.isNotBlank() && !a.startsWith("Customer #", ignoreCase = true)
        val bReal = b.isNotBlank() && !b.startsWith("Customer #", ignoreCase = true)
        return when {
            aReal && !bReal -> a
            bReal && !aReal -> b
            b.length > a.length -> b
            else -> a
        }
    }

    private fun chooseBestOrderId(a: String?, b: String?): String? {
        val aReal = !a.isNullOrBlank() && !a.startsWith("ORD-", ignoreCase = true)
        val bReal = !b.isNullOrBlank() && !b.startsWith("ORD-", ignoreCase = true)
        return when {
            aReal -> a
            bReal -> b
            else -> a ?: b
        }
    }

    private fun chooseBestPhone(a: String, b: String): String {
        val aDigits = a.count { it.isDigit() }
        val bDigits = b.count { it.isDigit() }
        return when {
            bDigits > aDigits -> b
            aDigits > bDigits -> a
            b.startsWith("+") && !a.startsWith("+") && bDigits >= 8 -> b
            else -> a.ifBlank { b }
        }
    }

    private fun chooseBestAddress(a: String, b: String): String {
        val aPlaceholder = a.isBlank() || a.startsWith("Central Delivery Stop", ignoreCase = true)
        val bPlaceholder = b.isBlank() || b.startsWith("Central Delivery Stop", ignoreCase = true)
        if (aPlaceholder && !bPlaceholder) return b
        if (bPlaceholder && !aPlaceholder) return a

        val aHasPostcode = UK_POSTCODE_REGEX.containsMatchIn(a)
        val bHasPostcode = UK_POSTCODE_REGEX.containsMatchIn(b)
        if (bHasPostcode && !aHasPostcode) {
            val postcode = UK_POSTCODE_REGEX.find(b)?.groupValues?.getOrNull(1)?.trim()
            return if (b.length >= a.length) b else if (!postcode.isNullOrBlank()) "$a, $postcode" else b
        }
        if (aHasPostcode && !bHasPostcode) {
            val postcode = UK_POSTCODE_REGEX.find(a)?.groupValues?.getOrNull(1)?.trim()
            return if (a.length >= b.length) a else if (!postcode.isNullOrBlank()) "$b, $postcode" else a
        }
        return if (b.length > a.length) b else a
    }

    private fun mergeDistinctNotes(a: String, b: String): String {
        val trimmedA = a.trim()
        val trimmedB = b.trim()
        if (trimmedA.isBlank()) return trimmedB
        if (trimmedB.isBlank()) return trimmedA
        if (trimmedA.contains(trimmedB, ignoreCase = true)) return trimmedA
        if (trimmedB.contains(trimmedA, ignoreCase = true)) return trimmedB
        return "$trimmedA · $trimmedB"
    }

    private fun normalizeIdentityName(name: String): String {
        if (name.startsWith("Customer #", ignoreCase = true)) return ""
        return name.lowercase().replace(Regex("""[^a-z0-9]"""), "")
    }

    private fun normalizeAddressKey(address: String): String {
        if (address.startsWith("Central Delivery Stop", ignoreCase = true)) return ""
        return address.lowercase().replace(Regex("""[^a-z0-9]"""), "")
    }

    private fun decodeUprightBitmap(context: Context, uri: Uri): Bitmap? {
        val orientation = readExifOrientation(context, uri)
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        }
        val rawW = boundsOpts.outWidth.coerceAtLeast(1)
        val rawH = boundsOpts.outHeight.coerceAtLeast(1)
        var sampleSize = 1
        while (max(rawW / sampleSize, rawH / sampleSize) > MAX_OCR_LONG_EDGE_PX * 1.4f) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.preScale(-1f, 1f)
            }
        }

        val rotated = if (!matrix.isIdentity) {
            val out = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            if (out != decoded) decoded.recycle()
            out
        } else {
            decoded
        }

        // Downscale gently if still significantly larger than MAX_OCR_LONG_EDGE_PX
        val longEdge = max(rotated.width, rotated.height)
        return if (longEdge > MAX_OCR_LONG_EDGE_PX) {
            val ratio = MAX_OCR_LONG_EDGE_PX.toFloat() / longEdge.toFloat()
            val targetW = (rotated.width * ratio).toInt().coerceAtLeast(1)
            val targetH = (rotated.height * ratio).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(rotated, targetW, targetH, true)
            if (scaled != rotated) rotated.recycle()
            scaled
        } else {
            rotated
        }
    }

    private fun rotateBitmap(source: Bitmap, degrees: Float): Bitmap {
        val matrix = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    private fun readExifOrientation(context: Context, uri: Uri): Int {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream: InputStream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        if (uri.scheme == "content") {
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val name = cursor.getString(idx)
                            if (!name.isNullOrBlank()) return name
                        }
                    }
                }
            }
        }
        val segment = uri.lastPathSegment?.substringAfterLast('/')
        return if (!segment.isNullOrBlank()) segment else "Route Photo"
    }

    private fun normalizeOcrText(raw: String): String {
        return raw
            .replace("\u00A0", " ")
            .replace("\u200B", "")
            .replace("\uFEFF", "")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace(Regex("""[ \t]+\n"""), "\n")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()
    }
}
