package com.example.routekeeper.data.service

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

data class PdfExtractionResult(
    val fileName: String,
    val extractedText: String,
    val pageCount: Int,
    val usedOcrFallback: Boolean = false
)

internal data class PdfGlyph(
    val unicode: String,
    val x: Float,
    val y: Float,
    val width: Float
)

internal data class PdfTextSpan(
    val x: Float,
    val y: Float,
    val text: String
)

object PdfManifestExtractor {

    @Volatile
    private var pdfBoxInitialized = false

    private val ORDER_ID_SPAN_REGEX = Regex("""\(\s*Order\s*ID\s*:\s*([^)]+)\)""", RegexOption.IGNORE_CASE)
    private val PHONE_SPAN_REGEX = Regex("""\b(?:Phone|Tel|Mobile|Contact)\s*[:#-]?\s*(\+?\s*\d[\d\s().-]{7,})""", RegexOption.IGNORE_CASE)
    private val CLOCK_TOKEN_REGEX = Regex("""\b(\d{1,2}:\d{2})\b""")
    private val NOTES_START_REGEX = Regex("""^(?:Drop-off|Instructions|Driver\s*notes|Delivery\s*notes|Notes)\s*:""", RegexOption.IGNORE_CASE)
    private val NOISE_LINE_REGEX = Regex(
        """^(?:\*{2,}\s*CONFIDENTIAL.*|These orders contain age-restricted.*|BREAK\s*:.*)$""",
        RegexOption.IGNORE_CASE
    )
    private val NEW_CUSTOMER_BADGE_REGEX = Regex("""[★☆]?\s*\bNEW\s+CUSTOMER\b""", RegexOption.IGNORE_CASE)

    private fun ensurePdfBoxInitialized(appContext: Context) {
        if (!pdfBoxInitialized) {
            synchronized(this) {
                if (!pdfBoxInitialized) {
                    PDFBoxResourceLoader.init(appContext)
                    pdfBoxInitialized = true
                }
            }
        }
    }

    suspend fun extractFromUri(context: Context, uri: Uri): PdfExtractionResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        ensurePdfBoxInitialized(appContext)

        val displayName = resolveDisplayName(appContext, uri)
        val tempPdf = File.createTempFile("shared_manifest_", ".pdf", appContext.cacheDir)

        try {
            val copiedBytes = try {
                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tempPdf).use { output ->
                        input.copyTo(output)
                    }
                } ?: throw IllegalStateException("Unable to open shared PDF stream. Make sure the source app granted read access.")
            } catch (_: SecurityException) {
                throw IllegalStateException("Permission denied reading \"$displayName\". Try sharing it again from your PDF viewer.")
            }

            if (copiedBytes <= 0L || tempPdf.length() <= 0L) {
                throw IllegalStateException("The shared PDF file appears to be empty.")
            }

            var pageCount = 0
            var extractedText = ""

            try {
                PDDocument.load(tempPdf).use { doc ->
                    pageCount = doc.numberOfPages
                    extractedText = extractDocumentText(doc)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: InvalidPasswordException) {
                throw IllegalStateException("\"$displayName\" is password-protected and cannot be auto-imported.")
            }

            val normalizedText = normalizePdfText(extractedText)
            if (normalizedText.isBlank()) {
                throw IllegalStateException("No selectable text was found in \"$displayName\".")
            }

            PdfExtractionResult(
                fileName = displayName,
                extractedText = normalizedText,
                pageCount = pageCount.coerceAtLeast(1),
                usedOcrFallback = false
            )
        } finally {
            tempPdf.delete()
        }
    }

    private fun extractDocumentText(doc: PDDocument): String {
        val pageOutputs = mutableListOf<String>()
        val totalPages = doc.numberOfPages

        for (pageNumber in 1..totalPages) {
            val collector = PageGlyphCollector().apply {
                sortByPosition = true
                startPage = pageNumber
                endPage = pageNumber
            }
            val fallbackPageText = collector.getText(doc).orEmpty()
            val reconstructed = reconstructRouteTablePage(
                glyphs = collector.glyphs,
                pageWidth = collector.pageWidth,
                includeHeader = (pageNumber == 1)
            )
            pageOutputs.add(reconstructed ?: fallbackPageText)
        }

        return pageOutputs.joinToString("\n\n")
    }

    private class PageGlyphCollector : PDFTextStripper() {
        val glyphs = mutableListOf<PdfGlyph>()
        var pageWidth: Float = 612f

        override fun startPage(page: PDPage) {
            super.startPage(page)
            glyphs.clear()
            pageWidth = page.cropBox?.width ?: page.mediaBox?.width ?: 612f
        }

        override fun processTextPosition(text: TextPosition) {
            super.processTextPosition(text)
            val unicode = text.unicode.orEmpty()
            if (unicode.isNotEmpty()) {
                glyphs.add(
                    PdfGlyph(
                        unicode = unicode.replace("\u00A0", " "),
                        x = text.xDirAdj,
                        y = text.yDirAdj,
                        width = text.widthDirAdj.coerceAtLeast(0f)
                    )
                )
            }
        }
    }

    /**
     * Reconstructs multi-column route summary tables (left column: stop # + vertical timeslot,
     * center column: customer name + Order ID + address + notes, right column: phone + telemetry)
     * into cleanly paired per-stop text blocks. Returns null for non-table PDFs.
     */
    internal fun reconstructRouteTablePage(
        glyphs: List<PdfGlyph>,
        pageWidth: Float = 612f,
        includeHeader: Boolean = true
    ): String? {
        if (glyphs.isEmpty()) return null
        val spans = buildHorizontalSpans(glyphs)
        return reconstructRouteTableFromSpans(spans, pageWidth, includeHeader)
    }

    internal fun reconstructRouteTableFromSpans(
        spans: List<PdfTextSpan>,
        pageWidth: Float = 612f,
        includeHeader: Boolean = true,
        leftColMaxX: Float = pageWidth * 0.136f,
        rightColMinX: Float = pageWidth * 0.67f,
        anchorVerticalPadding: Float = 8f,
        useSequentialStopFallback: Boolean = true
    ): String? {
        if (spans.isEmpty()) return null

        val anchorSpans = spans
            .filter { span ->
                span.x >= leftColMaxX &&
                    span.x < rightColMinX &&
                    ORDER_ID_SPAN_REGEX.containsMatchIn(span.text)
            }
            .sortedBy { it.y }

        if (anchorSpans.isEmpty()) return null

        val outputBlocks = mutableListOf<String>()

        if (includeHeader) {
            val headerEndY = anchorSpans.first().y - anchorVerticalPadding
            val headerSpans = spans.filter { it.y < headerEndY }
            val headerLines = groupSpansIntoLines(headerSpans)
                .map { lineSpans -> lineSpans.joinToString(" ") { it.text }.trim() }
                .filter { it.isNotBlank() && !NOISE_LINE_REGEX.matches(it) }
            if (headerLines.isNotEmpty()) {
                outputBlocks.add(headerLines.joinToString("\n"))
            }
        }

        for (i in anchorSpans.indices) {
            val anchor = anchorSpans[i]
            val bandTop = anchor.y - anchorVerticalPadding
            val bandBottom = if (i + 1 < anchorSpans.size) anchorSpans[i + 1].y - anchorVerticalPadding else Float.MAX_VALUE
            val bandSpans = spans.filter { it.y >= bandTop && it.y < bandBottom }

            // 1. Left column: stop number + stacked booked timeslot (start - end)
            val leftLines = groupSpansIntoLines(bandSpans.filter { it.x < leftColMaxX })
                .map { line -> line.joinToString(" ") { it.text }.trim() }
                .filter { it.isNotBlank() }

            var dropNumber: String? = null
            val slotTimes = mutableListOf<String>()
            for (line in leftLines) {
                if (dropNumber == null && line.all { it.isDigit() } && line.length <= 3) {
                    dropNumber = line
                } else {
                    CLOCK_TOKEN_REGEX.findAll(line).forEach { m ->
                        slotTimes.add(normalizeTwoDigitTime(m.groupValues[1]))
                    }
                }
            }

            // 2. Right column: customer Phone: (prefer top of row near anchor)
            val rightLines = groupSpansIntoLines(bandSpans.filter { it.x >= rightColMinX })
                .map { line -> line.joinToString(" ") { it.text }.trim() }
                .filter { it.isNotBlank() }

            var primaryPhone = ""
            for (line in rightLines) {
                PHONE_SPAN_REGEX.find(line)?.let { match ->
                    if (primaryPhone.isBlank()) {
                        primaryPhone = DeliveryParser.cleanPhone(match.groupValues[1])
                    }
                }
            }

            // 3. Center column: Customer Name (Order ID: ...) + Address + Notes
            val rawCenterLines = groupSpansIntoLines(
                bandSpans.filter { it.x >= leftColMaxX && it.x < rightColMinX }
            )
                .map { line -> line.joinToString(" ") { it.text }.trim() }
                .filter { it.isNotBlank() && !NOISE_LINE_REGEX.matches(it) }

            val centerLines = mutableListOf<String>()
            for (rawLine in rawCenterLines) {
                val splitMarkers = rawLine
                    .replace(
                        Regex("""\s+(?=(?:Phone|Tel|Mobile|Contact|Arrival|Departure|Delivery\s+time|Drop-off|Instructions|Driver\s*notes|Delivery\s*notes|Notes)\s*:)""", RegexOption.IGNORE_CASE),
                        "\n"
                    )
                    .lines()
                    .map { it.trim() }
                    .filter { it.isNotBlank() }

                for (part in splitMarkers) {
                    val phoneInline = PHONE_SPAN_REGEX.find(part)
                    if (phoneInline != null && primaryPhone.isBlank() &&
                        (part.startsWith("Phone", ignoreCase = true) ||
                            part.startsWith("Tel", ignoreCase = true) ||
                            part.startsWith("Mobile", ignoreCase = true) ||
                            part.startsWith("Contact", ignoreCase = true))
                    ) {
                        primaryPhone = DeliveryParser.cleanPhone(phoneInline.groupValues[1])
                    } else if (Regex("""^(?:Arrival|Departure|Delivery\s+time)\s*:""", RegexOption.IGNORE_CASE).containsMatchIn(part)) {
                        // Skip per-stop telemetry accidentally landing in center column
                    } else {
                        centerLines.add(part)
                    }
                }
            }

            val anchorLine = centerLines.firstOrNull { ORDER_ID_SPAN_REGEX.containsMatchIn(it) } ?: anchor.text
            val orderMatch = ORDER_ID_SPAN_REGEX.find(anchorLine)
            val orderId = orderMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()
            if (primaryPhone.isBlank()) {
                PHONE_SPAN_REGEX.find(anchorLine)?.let { match ->
                    primaryPhone = DeliveryParser.cleanPhone(match.groupValues[1])
                }
            }

            val rawNamePart = anchorLine.substringBefore("(").replace(NEW_CUSTOMER_BADGE_REGEX, "")
            val customerName = DeliveryParser.cleanName(rawNamePart)

            val anchorLineIdx = centerLines.indexOfFirst { ORDER_ID_SPAN_REGEX.containsMatchIn(it) }.coerceAtLeast(0)
            val addressParts = mutableListOf<String>()
            val noteParts = mutableListOf<String>()
            var reachedNotes = false
            for (line in centerLines.drop(anchorLineIdx + 1)) {
                if (NOTES_START_REGEX.containsMatchIn(line)) {
                    reachedNotes = true
                }
                if (reachedNotes) {
                    noteParts.add(line)
                } else {
                    addressParts.add(line)
                }
            }

            val address = DeliveryParser.cleanAddress(addressParts.joinToString(", "))
            val blockLines = buildList {
                val resolvedStopTag = dropNumber ?: if (useSequentialStopFallback) "${outputBlocks.size + 1}" else null
                if (resolvedStopTag != null) add("Stop #$resolvedStopTag")
                if (customerName.isNotBlank()) add("Customer Name: $customerName")
                if (orderId.isNotBlank()) add("Order ID: $orderId")
                if (primaryPhone.isNotBlank()) add("Phone: $primaryPhone")
                if (address.isNotBlank()) add("Address: $address")
                if (slotTimes.size >= 2) {
                    add("Time Slot: ${slotTimes[0]} - ${slotTimes[1]}")
                } else if (slotTimes.size == 1) {
                    add("Time Slot: ${slotTimes[0]}")
                }
                if (noteParts.isNotEmpty()) {
                    add("Delivery Notes: ${noteParts.joinToString(" ")}")
                }
            }
            outputBlocks.add(blockLines.joinToString("\n"))
        }

        return outputBlocks.joinToString("\n\n").takeIf { it.isNotBlank() }
    }

    internal fun buildHorizontalSpans(
        glyphs: List<PdfGlyph>,
        yTolerance: Float = 3.5f,
        columnGapThreshold: Float = 12f
    ): List<PdfTextSpan> {
        val yBuckets = mutableListOf<MutableList<PdfGlyph>>()
        val sorted = glyphs.sortedWith(compareBy<PdfGlyph> { it.y }.thenBy { it.x })

        for (g in sorted) {
            val target = yBuckets.lastOrNull()?.takeIf { bucket ->
                abs(g.y - bucket.first().y) <= yTolerance
            }
            if (target != null) {
                target.add(g)
            } else {
                yBuckets.add(mutableListOf(g))
            }
        }

        val spans = mutableListOf<PdfTextSpan>()
        for (bucket in yBuckets) {
            bucket.sortBy { it.x }
            var spanStartX = bucket.first().x
            var spanAvgY = bucket.first().y
            var prevEndX = bucket.first().x
            val sb = StringBuilder()

            for ((idx, g) in bucket.withIndex()) {
                if (idx == 0) {
                    sb.append(g.unicode)
                    prevEndX = g.x + g.width
                    continue
                }
                val gap = g.x - prevEndX
                if (gap > columnGapThreshold) {
                    val flushed = sb.toString().trim()
                    if (flushed.isNotBlank()) {
                        spans.add(PdfTextSpan(x = spanStartX, y = spanAvgY, text = flushed))
                    }
                    sb.clear()
                    spanStartX = g.x
                    spanAvgY = g.y
                } else if (gap > 1.8f && sb.isNotEmpty() && !sb.last().isWhitespace() && !g.unicode.first().isWhitespace()) {
                    sb.append(' ')
                }
                sb.append(g.unicode)
                prevEndX = maxOf(prevEndX, g.x + g.width)
            }
            val trailing = sb.toString().trim()
            if (trailing.isNotBlank()) {
                spans.add(PdfTextSpan(x = spanStartX, y = spanAvgY, text = trailing))
            }
        }
        return spans
    }

    internal fun groupSpansIntoLines(
        spans: List<PdfTextSpan>,
        yTolerance: Float = 3.5f
    ): List<List<PdfTextSpan>> {
        if (spans.isEmpty()) return emptyList()
        val sorted = spans.sortedWith(compareBy<PdfTextSpan> { it.y }.thenBy { it.x })
        val lines = mutableListOf<MutableList<PdfTextSpan>>()
        for (span in sorted) {
            val current = lines.lastOrNull()?.takeIf { abs(span.y - it.first().y) <= yTolerance }
            if (current != null) {
                current.add(span)
            } else {
                lines.add(mutableListOf(span))
            }
        }
        lines.forEach { it.sortBy { s -> s.x } }
        return lines
    }

    private fun normalizeTwoDigitTime(raw: String): String {
        val parts = raw.split(":")
        val h = parts.getOrNull(0)?.toIntOrNull() ?: return raw
        val m = parts.getOrNull(1)?.toIntOrNull() ?: return raw
        return "%02d:%02d".format(h, m)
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
        return if (!segment.isNullOrBlank()) segment else "Shared Delivery PDF"
    }

    private fun normalizePdfText(raw: String): String {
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
