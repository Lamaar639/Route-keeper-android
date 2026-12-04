package com.example.routekeeper.data.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.model.ManifestDropVerification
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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class PdfExtractionResult(
    val fileName: String,
    val extractedText: String,
    val pageCount: Int,
    val usedOcrFallback: Boolean = false,
    val stops: List<DeliveryStop> = emptyList(),
    val extractedDeparture: String? = null,
    val verification: ManifestDropVerification? = null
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

internal data class PdfPageExtraction(
    val pageNumber: Int,
    val primaryText: String,
    val structuredFallbackText: String,
    val rawSortedText: String,
    val rawStreamText: String,
    val glyphs: List<PdfGlyph>,
    val spans: List<PdfTextSpan>,
    val pageWidth: Float,
    val leftColMaxX: Float,
    val rightColMinX: Float,
    val anchorCount: Int,
    val leadingOrphanText: String?
)

internal data class PdfVerifiedParseResult(
    val stops: List<DeliveryStop>,
    val verification: ManifestDropVerification,
    val extractedDeparture: String?,
    val combinedText: String
)

object PdfManifestExtractor {

    @Volatile
    private var pdfBoxInitialized = false

    private val ORDER_ID_SPAN_REGEX = Regex("""\(\s*Order\s*ID\s*:\s*([^)]+)\)""", RegexOption.IGNORE_CASE)
    private val ORDER_ID_ANY_SPAN_REGEX = Regex(
        """\(\s*Order\s*ID\s*:\s*([^)]+)\)|\bOrder\s*(?:ID|#)\s*[:#-]?\s*([A-Za-z0-9#-]+)""",
        RegexOption.IGNORE_CASE
    )
    private val RIGHT_COL_MARKER_REGEX = Regex(
        """\b(?:Phone|Tel|Mobile|Contact|Arrival|Departure|Delivery\s+time)\s*:""",
        RegexOption.IGNORE_CASE
    )
    private val PHONE_SPAN_REGEX = Regex("""\b(?:Phone|Tel|Mobile|Contact)\s*[:#-]?\s*(\+?\s*\d[\d\s().-]{7,})""", RegexOption.IGNORE_CASE)
    private val CLOCK_TOKEN_REGEX = Regex("""\b(\d{1,2}:\d{2})\b""")
    private val UK_POSTCODE_REGEX = Regex("""\b([A-Z]{1,2}[0-9][A-Z0-9]?\s*[0-9][A-Z]{2})\b""", RegexOption.IGNORE_CASE)
    private val NOTES_START_REGEX = Regex("""^(?:Drop-off|Instructions|Driver\s*notes|Delivery\s*notes|Notes)\s*:""", RegexOption.IGNORE_CASE)
    private val NOISE_LINE_REGEX = Regex(
        """^(?:\*{2,}\s*CONFIDENTIAL.*|These orders contain age-restricted.*|BREAK\s*:.*)$""",
        RegexOption.IGNORE_CASE
    )
    private val HEADER_META_REGEX = Regex(
        """^(?:route\s*manifest|route\s*summary|route\s*id\s*:|status\s*:|deliveries\s*:|total\s*(?:deliveries|stops|drops|orders)\s*:|stops\s*:|drops\s*:|driver\s*:|vehicle\s*:|dispatch\s*:|return\s*:|total\s*packages|page\s+\d+(?:\s+of\s+\d+)?|printed\s+on|generated\s+on|date\s*:|\*{2,}\s*confidential.*|these\s+orders\s+contain\s+age-restricted.*|break\s*:.*)$""",
        RegexOption.IGNORE_CASE
    )
    private val NEW_CUSTOMER_BADGE_REGEX = Regex("""[★☆]?\s*\bNEW\s+CUSTOMER\b""", RegexOption.IGNORE_CASE)
    private val LEFT_DROP_NUM_REGEX = Regex("""^(?:(?:drop|stop|delivery|job)\s*#?\s*|#)?(\d{1,3})[.)]?$""", RegexOption.IGNORE_CASE)
    private val EXPLICIT_STOP_OR_DROP_REGEX = Regex("""(?:^|\n)\s*(?:Stop|Drop)\s*#?\s*\d+\b""", RegexOption.IGNORE_CASE)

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
            val pageExtractions = mutableListOf<PdfPageExtraction>()

            try {
                PDDocument.load(tempPdf).use { doc ->
                    pageCount = doc.numberOfPages
                    for (pageNumber in 1..pageCount) {
                        pageExtractions.add(extractSinglePage(doc, pageNumber))
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: InvalidPasswordException) {
                throw IllegalStateException("\"$displayName\" is password-protected and cannot be auto-imported.")
            }

            // Detect empty/scanned pages, garbled font-encoding pages, OR pages where text extraction yielded 0 stops
            val ocrCandidatePages = pageExtractions
                .filter { page ->
                    val rawLen = page.rawSortedText.trim().length
                    val hasEmptyText = page.glyphs.size < 10 && rawLen < 25
                    val garbledCount = page.rawSortedText.count { it == '\uFFFD' || it.category == CharCategory.PRIVATE_USE }
                    val isGarbled = rawLen >= 10 && garbledCount.toFloat() / rawLen.toFloat() > 0.15f
                    val parsedCount = if (page.primaryText.isNotBlank()) {
                        DeliveryParser.parseDeliveryList(page.primaryText).size
                    } else 0
                    val zeroStopsOnContentPage = page.anchorCount == 0 && parsedCount == 0 &&
                        rawLen >= 25 && !isHeaderOnlyPage(page.rawSortedText)
                    hasEmptyText || isGarbled || zeroStopsOnContentPage
                }
                .map { it.pageNumber }

            var usedOcrFallback = false
            val ocrTextsByPage = mutableMapOf<Int, String>()
            val ocrStops = mutableListOf<DeliveryStop>()

            if (ocrCandidatePages.isNotEmpty()) {
                val ocrResult = runOcrOnPdfPages(tempPdf, ocrCandidatePages)
                if (ocrResult.first.isNotEmpty() || ocrResult.second.isNotEmpty()) {
                    usedOcrFallback = true
                    ocrTextsByPage.putAll(ocrResult.first)
                    ocrStops.addAll(ocrResult.second)
                }
            }

            // Primary extraction + cross-page orphan stitching + summary verification + Pass 1 recovery
            val pageOutputs = pageExtractions.associate { page ->
                val ocrText = ocrTextsByPage[page.pageNumber].orEmpty()
                val text = when {
                    page.pageNumber in ocrTextsByPage && page.primaryText.isBlank() -> ocrText
                    page.pageNumber in ocrTextsByPage &&
                        DeliveryParser.parseDeliveryList(page.primaryText).isEmpty() &&
                        ocrText.isNotBlank() -> ocrText
                    else -> page.primaryText.ifBlank { ocrText }
                }
                page.pageNumber to text
            }

            val primaryPageTexts = pageExtractions.map { page ->
                pageOutputs[page.pageNumber].orEmpty()
            }
            val structuredAlternates = pageExtractions.mapNotNull { page ->
                page.structuredFallbackText.takeIf { it.isNotBlank() }
            }
            val rawSortedAlternates = pageExtractions.mapNotNull { page ->
                page.rawSortedText.takeIf { it.isNotBlank() }
            }
            val rawStreamAlternates = pageExtractions.mapNotNull { page ->
                page.rawStreamText.takeIf { it.isNotBlank() }
            }

            var verified = verifyAndRecoverParsedStops(
                primaryPageTexts = primaryPageTexts,
                alternatePageGroups = listOf(
                    structuredAlternates,
                    rawSortedAlternates,
                    rawStreamAlternates
                ),
                leadingOrphansByPage = pageExtractions.associate { it.pageNumber to it.leadingOrphanText },
                preExtractedExtraStops = ocrStops,
                totalAnchorHints = pageExtractions.sumOf { it.anchorCount }
            )

            // Recovery Pass 2 (OCR full-document rescue): if route summary says we are STILL missing drops,
            // render all remaining PDF pages via Android PdfRenderer + ML Kit OCR and recover any missed rows.
            if (!verified.verification.isVerifiedMatch && pageCount in 1..40) {
                val alreadyOcred = ocrCandidatePages.toSet()
                val remainingPages = (1..pageCount).filter { it !in alreadyOcred }
                if (remainingPages.isNotEmpty()) {
                    val rescueOcr = runOcrOnPdfPages(tempPdf, remainingPages)
                    if (rescueOcr.second.isNotEmpty() || rescueOcr.first.isNotEmpty()) {
                        usedOcrFallback = true
                        val rescuedStops = ManifestVerifier.mergeRecoveredStops(verified.stops, rescueOcr.second)
                        val allRawTexts = listOf(verified.combinedText) +
                            primaryPageTexts +
                            rawSortedAlternates +
                            rescueOcr.first.values
                        val updatedVerification = ManifestVerifier.verifyDrops(
                            rawTextSources = allRawTexts,
                            extractedStops = rescuedStops,
                            anchorCountSeen = max(verified.verification.anchorCountSeen, pageExtractions.sumOf { it.anchorCount }),
                            recoveryPassesUsed = verified.verification.recoveryPassesUsed + 1
                        )
                        val combinedWithOcr = normalizePdfText(
                            (listOf(verified.combinedText) + rescueOcr.first.values).joinToString("\n\n")
                        )
                        val dep = verified.extractedDeparture ?: DeliveryParser.extractDepartureTime(combinedWithOcr)
                        verified = PdfVerifiedParseResult(
                            stops = rescuedStops,
                            verification = updatedVerification,
                            extractedDeparture = dep,
                            combinedText = combinedWithOcr
                        )
                    }
                }
            }

            val normalizedText = normalizePdfText(verified.combinedText)
            if (normalizedText.isBlank() && verified.stops.isEmpty()) {
                throw IllegalStateException("No readable text or delivery stops were found in \"$displayName\".")
            }

            PdfExtractionResult(
                fileName = displayName,
                extractedText = normalizedText,
                pageCount = pageCount.coerceAtLeast(1),
                usedOcrFallback = usedOcrFallback,
                stops = verified.stops,
                extractedDeparture = verified.extractedDeparture,
                verification = verified.verification
            )
        } finally {
            tempPdf.delete()
        }
    }

    private fun extractSinglePage(doc: PDDocument, pageNumber: Int): PdfPageExtraction {
        val sortedCollector = PageGlyphCollector().apply {
            sortByPosition = true
            startPage = pageNumber
            endPage = pageNumber
        }
        val rawSortedText = normalizePdfText(sortedCollector.getText(doc).orEmpty())

        val streamText = runCatching {
            val streamCollector = PDFTextStripper().apply {
                sortByPosition = false
                startPage = pageNumber
                endPage = pageNumber
            }
            normalizePdfText(streamCollector.getText(doc).orEmpty())
        }.getOrDefault("")

        val glyphs = sortedCollector.glyphs.toList()
        val pageWidth = sortedCollector.pageWidth
        val spans = if (glyphs.isNotEmpty()) buildHorizontalSpans(glyphs) else emptyList()
        val (leftColMaxX, rightColMinX) = detectAdaptiveColumnBounds(spans, pageWidth)

        val tableText = reconstructRouteTableFromSpans(
            spans = spans,
            pageWidth = pageWidth,
            includeHeader = (pageNumber == 1),
            leftColMaxX = leftColMaxX,
            rightColMinX = rightColMinX,
            useSequentialStopFallback = false
        ).orEmpty()

        val structuredFallbackText = if (spans.isNotEmpty()) {
            reconstructStructuredPdfFallbackPage(
                spans = spans,
                leftColMaxX = leftColMaxX,
                rightColMinX = rightColMinX,
                includeHeader = (pageNumber == 1)
            )
        } else {
            rawSortedText
        }

        val primaryText = tableText.ifBlank { structuredFallbackText.ifBlank { rawSortedText } }
        val leadingOrphan = if (pageNumber >= 2) {
            extractLeadingOrphanAboveFirstAnchor(spans, leftColMaxX, rightColMinX)
        } else {
            null
        }

        val anchorCount = countPageRowAnchors(spans, leftColMaxX, rightColMinX)

        return PdfPageExtraction(
            pageNumber = pageNumber,
            primaryText = primaryText,
            structuredFallbackText = structuredFallbackText,
            rawSortedText = rawSortedText,
            rawStreamText = streamText,
            glyphs = glyphs,
            spans = spans,
            pageWidth = pageWidth,
            leftColMaxX = leftColMaxX,
            rightColMinX = rightColMinX,
            anchorCount = anchorCount,
            leadingOrphanText = leadingOrphan
        )
    }

    private suspend fun runOcrOnPdfPages(
        pdfFile: File,
        pageNumbers: List<Int>
    ): Pair<Map<Int, String>, List<DeliveryStop>> {
        val ocrTexts = linkedMapOf<Int, String>()
        val pageExtractions = mutableListOf<SinglePhotoExtraction>()

        val pfd = runCatching {
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
        }.getOrNull() ?: return emptyMap<Int, String>() to emptyList()

        pfd.use { descriptor ->
            val renderer = runCatching { PdfRenderer(descriptor) }.getOrNull()
                ?: return emptyMap<Int, String>() to emptyList()
            renderer.use { pdfRenderer ->
                for (pageNumber in pageNumbers) {
                    val idx = pageNumber - 1
                    if (idx !in 0 until pdfRenderer.pageCount) continue
                    val page = pdfRenderer.openPage(idx)
                    var bitmap: Bitmap? = null
                    try {
                        val targetWidth = 1650
                        val aspect = page.height.coerceAtLeast(1).toFloat() / page.width.coerceAtLeast(1).toFloat()
                        val targetHeight = (targetWidth * aspect).roundToInt().coerceIn(800, 2600)
                        bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888).apply {
                            Canvas(this).drawColor(Color.WHITE)
                        }
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                        val extracted = PhotoManifestExtractor.extractSinglePhotoFromBitmap(
                            bitmap = bitmap,
                            photoIndex = idx,
                            displayName = "Page $pageNumber"
                        )
                        pageExtractions.add(extracted)
                        val bestText = extracted.reconstructedText ?: extracted.rawText
                        if (bestText.isNotBlank()) {
                            ocrTexts[pageNumber] = bestText
                        }
                    } finally {
                        page.close()
                        bitmap?.let { if (!it.isRecycled) it.recycle() }
                    }
                }
            }
        }

        val combinedStops = if (pageExtractions.isNotEmpty()) {
            PhotoManifestExtractor.mergeAndOrderPhotoExtractions(pageExtractions).stops
        } else {
            emptyList()
        }
        return ocrTexts to combinedStops
    }

    internal fun verifyAndRecoverParsedStops(
        primaryPageTexts: List<String>,
        alternatePageGroups: List<List<String>> = emptyList(),
        leadingOrphansByPage: Map<Int, String?> = emptyMap(),
        preExtractedExtraStops: List<DeliveryStop> = emptyList(),
        totalAnchorHints: Int = 0
    ): PdfVerifiedParseResult {
        val primaryCombined = normalizePdfText(primaryPageTexts.filter { it.isNotBlank() }.joinToString("\n\n"))
        val allSources = buildList {
            if (primaryCombined.isNotBlank()) add(primaryCombined)
            addAll(primaryPageTexts.filter { it.isNotBlank() })
            alternatePageGroups.forEach { group ->
                val joined = normalizePdfText(group.filter { it.isNotBlank() }.joinToString("\n\n"))
                if (joined.isNotBlank()) add(joined)
                addAll(group.filter { it.isNotBlank() })
            }
        }

        var workingStops = if (primaryCombined.isNotBlank()) {
            DeliveryParser.parseDeliveryList(primaryCombined).map { it.copy(delivered = false, deliveredAt = null) }
        } else {
            emptyList()
        }

        // Enrich with cross-page orphan fragments if any stop spilled over a page break
        if (leadingOrphansByPage.isNotEmpty() && workingStops.isNotEmpty()) {
            workingStops = applyLeadingOrphans(workingStops, leadingOrphansByPage, primaryPageTexts)
        }

        if (preExtractedExtraStops.isNotEmpty()) {
            workingStops = ManifestVerifier.mergeRecoveredStops(workingStops, preExtractedExtraStops)
        }

        var passesUsed = 0
        var verification = ManifestVerifier.verifyDrops(
            rawTextSources = allSources,
            extractedStops = workingStops,
            anchorCountSeen = totalAnchorHints,
            recoveryPassesUsed = passesUsed
        )

        // Recovery Pass 1: if extracted stops < expected drops OR there are gaps in 1..N,
        // parse each alternate page stream & page-by-page splits, then merge missing drops.
        if (!verification.isVerifiedMatch) {
            passesUsed = 1
            var recoveredStops = workingStops

            // First try parsing each primary page independently (prevents cross-page state bleed)
            for (pageText in primaryPageTexts) {
                if (pageText.isBlank()) continue
                val hasExplicitDrops = EXPLICIT_STOP_OR_DROP_REGEX.containsMatchIn(pageText)
                val pageStops = DeliveryParser.parseDeliveryList(pageText)
                    .map {
                        it.copy(
                            dropNumber = if (hasExplicitDrops) it.dropNumber else null,
                            delivered = false,
                            deliveredAt = null
                        )
                    }
                if (pageStops.isNotEmpty()) {
                    recoveredStops = ManifestVerifier.mergeRecoveredStops(recoveredStops, pageStops)
                }
            }

            // Next try alternate reconstructions (structured column fallback, sorted text, raw stream text)
            for (altGroup in alternatePageGroups) {
                val joinedAlt = normalizePdfText(altGroup.filter { it.isNotBlank() }.joinToString("\n\n"))
                if (joinedAlt.isNotBlank()) {
                    val altStops = DeliveryParser.parseDeliveryList(joinedAlt)
                        .map { it.copy(delivered = false, deliveredAt = null) }
                    if (altStops.isNotEmpty()) {
                        recoveredStops = ManifestVerifier.mergeRecoveredStops(recoveredStops, altStops)
                    }
                }
                for (altPage in altGroup) {
                    if (altPage.isBlank()) continue
                    val hasExplicitDrops = EXPLICIT_STOP_OR_DROP_REGEX.containsMatchIn(altPage)
                    val singlePageStops = DeliveryParser.parseDeliveryList(altPage)
                        .map {
                            it.copy(
                                dropNumber = if (hasExplicitDrops) it.dropNumber else null,
                                delivered = false,
                                deliveredAt = null
                            )
                        }
                    if (singlePageStops.isNotEmpty()) {
                        recoveredStops = ManifestVerifier.mergeRecoveredStops(recoveredStops, singlePageStops)
                    }
                }
            }

            workingStops = recoveredStops
            verification = ManifestVerifier.verifyDrops(
                rawTextSources = allSources,
                extractedStops = workingStops,
                anchorCountSeen = totalAnchorHints,
                recoveryPassesUsed = passesUsed
            )
        }

        val departure = allSources.firstNotNullOfOrNull { DeliveryParser.extractDepartureTime(it) }
        val combinedText = if (passesUsed > 0 && alternatePageGroups.isNotEmpty()) {
            normalizePdfText(
                (listOf(primaryCombined) + alternatePageGroups.flatten()).filter { it.isNotBlank() }.distinct().joinToString("\n\n")
            )
        } else {
            primaryCombined
        }

        return PdfVerifiedParseResult(
            stops = workingStops,
            verification = verification,
            extractedDeparture = departure,
            combinedText = combinedText
        )
    }

    private fun isHeaderOnlyPage(rawText: String): Boolean {
        val nonHeaderLines = rawText.lines()
            .map { it.trim() }
            .filter { it.isNotBlank() && !HEADER_META_REGEX.matches(it) && !NOISE_LINE_REGEX.matches(it) }
        return nonHeaderLines.isEmpty()
    }

    private fun applyLeadingOrphans(
        stops: List<DeliveryStop>,
        leadingOrphansByPage: Map<Int, String?>,
        primaryPageTexts: List<String> = emptyList()
    ): List<DeliveryStop> {
        if (stops.isEmpty()) return stops
        val mutable = stops.toMutableList()
        for ((pageNum, orphan) in leadingOrphansByPage) {
            if (orphan.isNullOrBlank()) continue
            val postcode = UK_POSTCODE_REGEX.find(orphan)?.groupValues?.getOrNull(1)?.replace(" ", "")?.uppercase()
            val formattedPostcode = UK_POSTCODE_REGEX.find(orphan)?.groupValues?.getOrNull(1)?.trim()
            val phone = PHONE_SPAN_REGEX.find(orphan)?.groupValues?.getOrNull(1)?.let { DeliveryParser.cleanPhone(it) }

            // 1. Try matching a stop with same postcode/phone that is incomplete
            var targetIdx = mutable.indexOfFirst { stop ->
                val addrCompact = stop.address.replace(" ", "").uppercase()
                val matchPostcode = !postcode.isNullOrBlank() && addrCompact.contains(postcode)
                val matchPhone = !phone.isNullOrBlank() && phone.length >= 8 && stop.phone == phone
                val incompleteStop = stop.address.startsWith("Central Delivery Stop", ignoreCase = true) || stop.notes.isBlank()
                (matchPostcode || matchPhone) && incompleteStop
            }

            // 2. If Page N-1's last stop was cut off BEFORE its postcode/phone appeared on Page N, locate trailing stop before page N
            if (targetIdx < 0 && pageNum >= 2 && primaryPageTexts.size >= pageNum) {
                val prevStopCount = (0 until (pageNum - 1)).sumOf { idx ->
                    val txt = primaryPageTexts.getOrNull(idx).orEmpty()
                    if (txt.isBlank()) 0 else DeliveryParser.parseDeliveryList(txt).size
                }
                if (prevStopCount in 1..mutable.size) {
                    val candidateIdx = prevStopCount - 1
                    val candidate = mutable[candidateIdx]
                    if (!UK_POSTCODE_REGEX.containsMatchIn(candidate.address) ||
                        candidate.phone.isBlank() ||
                        candidate.timeWindow == null ||
                        candidate.notes.isBlank()
                    ) {
                        targetIdx = candidateIdx
                    }
                }
            }

            if (targetIdx >= 0) {
                val cur = mutable[targetIdx]
                val updatedAddress = if (!formattedPostcode.isNullOrBlank() && !UK_POSTCODE_REGEX.containsMatchIn(cur.address)) {
                    if (cur.address.startsWith("Central Delivery Stop", ignoreCase = true)) {
                        DeliveryParser.cleanAddress(orphan).ifBlank { cur.address }
                    } else {
                        "${cur.address.trimEnd(',', ' ')}, $formattedPostcode"
                    }
                } else {
                    cur.address
                }
                val updatedPhone = if (cur.phone.isBlank() && !phone.isNullOrBlank()) phone else cur.phone
                val orphanClocks = CLOCK_TOKEN_REGEX.findAll(
                    orphan.lines().filterNot {
                        it.contains("Arrival:", ignoreCase = true) ||
                            it.contains("Departure:", ignoreCase = true) ||
                            it.contains("Delivery time:", ignoreCase = true) ||
                            it.contains("BREAK:", ignoreCase = true)
                    }.joinToString("\n")
                ).map { normalizeTwoDigitTime(it.groupValues[1]) }.toList()
                val updatedWindow = cur.timeWindow
                    ?: DeliveryParser.parseTimeSlot(orphan)
                    ?: if (orphanClocks.size >= 2) DeliveryParser.parseTimeSlot("${orphanClocks[0]} - ${orphanClocks[1]}") else null

                val extraNotes = orphan.lines()
                    .filter { line -> NOTES_START_REGEX.containsMatchIn(line) }
                    .joinToString(" ")
                    .trim()
                val mergedNotes = when {
                    extraNotes.isBlank() -> cur.notes
                    cur.notes.isBlank() -> extraNotes
                    cur.notes.contains(extraNotes, ignoreCase = true) -> cur.notes
                    else -> "${cur.notes} $extraNotes".trim()
                }
                mutable[targetIdx] = cur.copy(
                    address = updatedAddress,
                    phone = updatedPhone,
                    timeWindow = updatedWindow,
                    notes = mergedNotes
                )
            }
        }
        return mutable
    }

    private class PageGlyphCollector : PDFTextStripper() {
        val glyphs = mutableListOf<PdfGlyph>()
        var pageWidth: Float = 612f

        override fun startPage(page: PDPage) {
            super.startPage(page)
            glyphs.clear()
            val box = page.cropBox ?: page.mediaBox
            val rawW = box?.width ?: 612f
            val rawH = box?.height ?: 792f
            val rotation = ((page.rotation % 360) + 360) % 360
            pageWidth = if (rotation == 90 || rotation == 270) rawH else rawW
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

    internal fun detectAdaptiveColumnBounds(
        spans: List<PdfTextSpan>,
        pageWidth: Float = 612f
    ): Pair<Float, Float> {
        val orderAnchors = spans.filter { ORDER_ID_ANY_SPAN_REGEX.containsMatchIn(it.text) }
        val minAnchorX = orderAnchors.minOfOrNull { it.x }

        val leftColMaxX = if (minAnchorX != null) {
            val leftInts = spans.filter {
                it.x < minAnchorX - 4f &&
                    (LEFT_DROP_NUM_REGEX.matches(it.text.trim()) ||
                        it.text.trim().matches(Regex("""^\d{1,2}:\d{2}$""")))
            }
            val rightEdgeOfLeftCol = leftInts.maxOfOrNull { it.x + (it.text.length * 5.2f) }
            if (rightEdgeOfLeftCol != null && rightEdgeOfLeftCol < minAnchorX) {
                ((rightEdgeOfLeftCol + minAnchorX) / 2f).coerceIn(0f, pageWidth * 0.28f)
            } else {
                (minAnchorX - 6f).coerceIn(0f, pageWidth * 0.28f)
            }
        } else {
            val leftDropMax = spans
                .filter {
                    it.x < pageWidth * 0.24f &&
                        (LEFT_DROP_NUM_REGEX.matches(it.text.trim()) ||
                            it.text.trim().matches(Regex("""^\d{1,2}:\d{2}$""")))
                }
                .maxOfOrNull { it.x }
            if (leftDropMax != null) (leftDropMax + 14f).coerceIn(0f, pageWidth * 0.26f) else pageWidth * 0.136f
        }

        val rightMarkers = spans.filter {
            it.x > leftColMaxX + pageWidth * 0.25f && RIGHT_COL_MARKER_REGEX.containsMatchIn(it.text)
        }
        val minRightX = rightMarkers.minOfOrNull { it.x }
        val rightColMinX = if (minRightX != null) {
            (minRightX - 8f).coerceIn(leftColMaxX + pageWidth * 0.28f, pageWidth * 0.88f)
        } else {
            pageWidth * 0.67f
        }

        return leftColMaxX to rightColMinX
    }

    private fun countPageRowAnchors(
        spans: List<PdfTextSpan>,
        leftColMaxX: Float,
        rightColMinX: Float
    ): Int {
        val centerRows = groupSpansIntoLines(spans.filter { it.x >= leftColMaxX && it.x < rightColMinX })
        val orderRows = centerRows.count { row ->
            val joined = row.joinToString(" ") { it.text }
            ORDER_ID_ANY_SPAN_REGEX.containsMatchIn(joined)
        }
        if (orderRows > 0) return orderRows

        return spans.count { span ->
            span.x < leftColMaxX &&
                LEFT_DROP_NUM_REGEX.find(span.text.trim())?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { it in 1..300 } == true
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
        leftColMaxX: Float? = null,
        rightColMinX: Float? = null,
        anchorVerticalPadding: Float = 8f,
        useSequentialStopFallback: Boolean = true
    ): String? {
        if (spans.isEmpty()) return null

        val (adaptiveLeft, adaptiveRight) = detectAdaptiveColumnBounds(spans, pageWidth)
        val effectiveLeftMax = leftColMaxX ?: adaptiveLeft
        val effectiveRightMin = rightColMinX ?: adaptiveRight

        // Group center-column spans by visual line first so Name + wide-gapped "(Order ID: ...)" pair cleanly
        val centerSpans = spans.filter { it.x >= effectiveLeftMax && it.x < effectiveRightMin }
        val centerRows = groupSpansIntoLines(centerSpans)

        data class RowAnchor(val y: Float, val lineText: String)

        val primaryAnchors = centerRows.mapNotNull { row ->
            val rowText = row.joinToString(" ") { it.text }.trim()
            if (ORDER_ID_SPAN_REGEX.containsMatchIn(rowText)) {
                RowAnchor(y = row.minOf { it.y }, lineText = rowText)
            } else {
                null
            }
        }.toMutableList()

        // Secondary anchor match: also catch unparenthesized "Order ID: ..." or "Order #..." rows
        if (primaryAnchors.isEmpty()) {
            centerRows.forEach { row ->
                val rowText = row.joinToString(" ") { it.text }.trim()
                if (ORDER_ID_ANY_SPAN_REGEX.containsMatchIn(rowText) &&
                    !RIGHT_COL_MARKER_REGEX.containsMatchIn(rowText.take(24))
                ) {
                    primaryAnchors.add(RowAnchor(y = row.minOf { it.y }, lineText = rowText))
                }
            }
        } else {
            // Merge any additional unparenthesized Order ID rows that didn't use parentheses
            for (row in centerRows) {
                val rowY = row.minOf { it.y }
                val rowText = row.joinToString(" ") { it.text }.trim()
                if (ORDER_ID_ANY_SPAN_REGEX.containsMatchIn(rowText) &&
                    !ORDER_ID_SPAN_REGEX.containsMatchIn(rowText) &&
                    !NOTES_START_REGEX.containsMatchIn(rowText) &&
                    primaryAnchors.none { abs(it.y - rowY) <= 10f }
                ) {
                    primaryAnchors.add(RowAnchor(y = rowY, lineText = rowText))
                }
            }
            primaryAnchors.sortBy { it.y }
        }

        if (primaryAnchors.isEmpty()) return null

        val outputBlocks = mutableListOf<String>()
        var stopRowsAdded = 0

        if (includeHeader) {
            val headerEndY = primaryAnchors.first().y - anchorVerticalPadding
            val headerSpans = spans.filter { it.y < headerEndY }
            val headerLines = groupSpansIntoLines(headerSpans)
                .map { lineSpans -> lineSpans.joinToString(" ") { it.text }.trim() }
                .filter { it.isNotBlank() && !NOISE_LINE_REGEX.matches(it) }
            if (headerLines.isNotEmpty()) {
                outputBlocks.add(headerLines.joinToString("\n"))
            }
        }

        for (i in primaryAnchors.indices) {
            val anchor = primaryAnchors[i]
            val bandTop = anchor.y - anchorVerticalPadding
            val bandBottom = if (i + 1 < primaryAnchors.size) {
                primaryAnchors[i + 1].y - anchorVerticalPadding
            } else {
                Float.MAX_VALUE
            }
            val bandSpans = spans.filter { it.y >= bandTop && it.y < bandBottom }

            // 1. Left column: stop number + stacked booked timeslot (start - end)
            val leftLines = groupSpansIntoLines(bandSpans.filter { it.x < effectiveLeftMax })
                .map { line -> line.joinToString(" ") { it.text }.trim() }
                .filter { it.isNotBlank() }

            var dropNumber: String? = null
            val slotTimes = mutableListOf<String>()
            for (line in leftLines) {
                val leftDrop = if (dropNumber == null) LEFT_DROP_NUM_REGEX.find(line) else null
                val parsedDropInt = leftDrop?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..300 }
                if (parsedDropInt != null) {
                    dropNumber = parsedDropInt.toString()
                } else {
                    CLOCK_TOKEN_REGEX.findAll(line).forEach { m ->
                        slotTimes.add(normalizeTwoDigitTime(m.groupValues[1]))
                    }
                }
            }

            // 2. Right column: customer Phone: (prefer top of row near anchor)
            val rightLines = groupSpansIntoLines(bandSpans.filter { it.x >= effectiveRightMin })
                .map { line -> line.joinToString(" ") { it.text }.trim() }
                .filter { it.isNotBlank() }

            var primaryPhone = ""
            val rightPhones = mutableListOf<String>()
            for (line in rightLines) {
                PHONE_SPAN_REGEX.find(line)?.let { match ->
                    val cleaned = DeliveryParser.cleanPhone(match.groupValues[1])
                    if (cleaned.isNotBlank()) {
                        if (primaryPhone.isBlank()) primaryPhone = cleaned else rightPhones.add(cleaned)
                    }
                }
            }

            // 3. Center column: Customer Name (Order ID: ...) + Address + Notes
            val rawCenterLines = groupSpansIntoLines(
                bandSpans.filter { it.x >= effectiveLeftMax && it.x < effectiveRightMin }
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

            val anchorLine = centerLines.firstOrNull { ORDER_ID_ANY_SPAN_REGEX.containsMatchIn(it) } ?: anchor.lineText
            val orderMatch = ORDER_ID_ANY_SPAN_REGEX.find(anchorLine)
            val orderId = (orderMatch?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
                ?: orderMatch?.groupValues?.getOrNull(2)?.takeIf { it.isNotBlank() })?.trim().orEmpty()
            if (primaryPhone.isBlank()) {
                PHONE_SPAN_REGEX.find(anchorLine)?.let { match ->
                    primaryPhone = DeliveryParser.cleanPhone(match.groupValues[1])
                }
            }

            val rawNamePart = anchorLine
                .replace(ORDER_ID_ANY_SPAN_REGEX, "")
                .replace(NEW_CUSTOMER_BADGE_REGEX, "")
            var customerName = DeliveryParser.cleanName(rawNamePart)

            // If "(Order ID: ...)" wrapped onto line 2 below Customer Name, pull Customer Name from the line above anchor
            if (customerName.isBlank()) {
                val candidateAbove = spans
                    .filter {
                        it.x >= effectiveLeftMax && it.x < effectiveRightMin &&
                            it.y < anchor.y - 1f && it.y >= anchor.y - 22f
                    }
                val aboveLine = groupSpansIntoLines(candidateAbove)
                    .lastOrNull()
                    ?.joinToString(" ") { it.text }
                    ?.trim()
                if (!aboveLine.isNullOrBlank() &&
                    !HEADER_META_REGEX.matches(aboveLine) &&
                    !NOTES_START_REGEX.containsMatchIn(aboveLine) &&
                    !UK_POSTCODE_REGEX.containsMatchIn(aboveLine) &&
                    !RIGHT_COL_MARKER_REGEX.containsMatchIn(aboveLine)
                ) {
                    customerName = DeliveryParser.cleanName(aboveLine)
                }
            }

            val anchorLineIdx = centerLines.indexOfFirst { ORDER_ID_ANY_SPAN_REGEX.containsMatchIn(it) }.coerceAtLeast(0)
            val addressParts = mutableListOf<String>()
            val noteParts = mutableListOf<String>()
            val extraTrailingLines = mutableListOf<String>()
            var reachedNotes = false
            var addressPostcodeFound = false
            var hitTrailingNewStop = false

            for (line in centerLines.drop(anchorLineIdx + 1)) {
                if (hitTrailingNewStop) {
                    extraTrailingLines.add(line)
                    continue
                }
                if (NOTES_START_REGEX.containsMatchIn(line)) {
                    reachedNotes = true
                }
                // Guard against last-row unbounded bands swallowing additional unanchored deliveries
                val looksLikeTrailingNewDelivery = (reachedNotes || addressPostcodeFound) &&
                    (Regex("""^\s*(?:Stop|Drop)\s*#?\s*\d+""", RegexOption.IGNORE_CASE).containsMatchIn(line) ||
                        Regex("""^\s*Customer\s*Name\s*:""", RegexOption.IGNORE_CASE).containsMatchIn(line) ||
                        (reachedNotes && UK_POSTCODE_REGEX.containsMatchIn(line) && !NOTES_START_REGEX.containsMatchIn(line) &&
                            !line.contains("Instructions", ignoreCase = true) && !line.contains("Drop-off", ignoreCase = true)))

                if (looksLikeTrailingNewDelivery) {
                    hitTrailingNewStop = true
                    extraTrailingLines.add(line)
                    continue
                }

                if (reachedNotes) {
                    noteParts.add(line)
                } else {
                    addressParts.add(line)
                    if (UK_POSTCODE_REGEX.containsMatchIn(line)) {
                        addressPostcodeFound = true
                    }
                }
            }

            stopRowsAdded++
            val address = DeliveryParser.cleanAddress(addressParts.joinToString(", "))
            val blockLines = buildList {
                val resolvedStopTag = dropNumber ?: if (useSequentialStopFallback) "$stopRowsAdded" else null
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

            if (extraTrailingLines.isNotEmpty()) {
                val trailingPhones = rightPhones.firstOrNull()?.let { listOf("Phone: $it") } ?: emptyList()
                outputBlocks.add((extraTrailingLines + trailingPhones).joinToString("\n"))
            }
        }

        return outputBlocks.joinToString("\n\n").takeIf { it.isNotBlank() }
    }

    internal fun reconstructStructuredPdfFallbackPage(
        spans: List<PdfTextSpan>,
        leftColMaxX: Float,
        rightColMinX: Float,
        includeHeader: Boolean = true
    ): String {
        val visualRows = groupSpansIntoLines(spans)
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

            val combinedRow = listOf(leftText, centerText, rightText).filter { it.isNotBlank() }.joinToString(" ")
            if (HEADER_META_REGEX.matches(combinedRow)) {
                if (includeHeader || DeliveryParser.extractDepartureTime(combinedRow) != null ||
                    DeliveryParser.extractSummaryReportedDropCount(combinedRow) != null
                ) {
                    if (currentHasBody) flushCurrentBlock()
                    currentBlock.add(combinedRow)
                    flushCurrentBlock()
                }
                continue
            }

            val leftDropMatch = Regex("""^(?:Stop\s*#|Drop\s*#)?(\d{1,3})$""", RegexOption.IGNORE_CASE).find(leftText)
            val centerStartStop = Regex("""^(?:Stop\s*#?\s*\d+\b|Drop\s*#?\s*\d+\b|Customer\s*Name\s*:|\d{1,3}[.)]\s+\D)""", RegexOption.IGNORE_CASE)
                .containsMatchIn(centerText)

            val isNewStop = currentHasBody && (
                yGap > paragraphGapThreshold ||
                    leftDropMatch != null ||
                    centerStartStop ||
                    ORDER_ID_ANY_SPAN_REGEX.containsMatchIn(centerText) ||
                    (currentHasPostcode && centerText.isNotBlank() && !centerText.contains(":") &&
                        !UK_POSTCODE_REGEX.containsMatchIn(centerText) &&
                        !Regex("""^\d{1,2}:\d{2}$""").matches(leftText))
                )
            if (isNewStop) flushCurrentBlock()

            if (leftDropMatch != null) {
                currentBlock.add("Stop #${leftDropMatch.groupValues[1]}")
            } else if (leftText.isNotBlank() && !NOISE_LINE_REGEX.matches(leftText)) {
                currentBlock.add(leftText)
            }

            if (centerText.isNotBlank() && !NOISE_LINE_REGEX.matches(centerText)) {
                currentBlock.add(centerText)
                currentHasBody = true
                if (UK_POSTCODE_REGEX.containsMatchIn(centerText)) {
                    currentHasPostcode = true
                }
            }

            if (rightText.isNotBlank()) {
                PHONE_SPAN_REGEX.find(rightText)?.groupValues?.getOrNull(1)?.let { rawPhone ->
                    val cleaned = DeliveryParser.cleanPhone(rawPhone)
                    if (cleaned.isNotBlank()) currentBlock.add("Phone: $cleaned")
                }
            }
        }
        flushCurrentBlock()
        return blocks.joinToString("\n\n") { it.joinToString("\n") }
    }

    private fun extractLeadingOrphanAboveFirstAnchor(
        spans: List<PdfTextSpan>,
        leftColMaxX: Float,
        rightColMinX: Float
    ): String? {
        val firstAnchor = spans
            .filter { it.x >= leftColMaxX && it.x < rightColMinX && ORDER_ID_ANY_SPAN_REGEX.containsMatchIn(it.text) }
            .minByOrNull { it.y } ?: return null

        val aboveSpans = spans.filter { it.y < firstAnchor.y - 6f }
        if (aboveSpans.isEmpty()) return null

        val lines = groupSpansIntoLines(aboveSpans)
            .map { line -> line.joinToString(" ") { it.text }.trim() }
            .filter { it.isNotBlank() && !HEADER_META_REGEX.matches(it) }

        if (lines.isEmpty()) return null
        val joined = lines.joinToString("\n")
        val hasDeliverySignal = UK_POSTCODE_REGEX.containsMatchIn(joined) ||
            PHONE_SPAN_REGEX.containsMatchIn(joined) ||
            DeliveryParser.parseTimeSlot(joined) != null ||
            CLOCK_TOKEN_REGEX.findAll(joined).count() >= 2 ||
            NOTES_START_REGEX.containsMatchIn(joined)
        return joined.takeIf { hasDeliverySignal }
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
