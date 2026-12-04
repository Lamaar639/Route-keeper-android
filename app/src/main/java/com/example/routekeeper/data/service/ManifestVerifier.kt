package com.example.routekeeper.data.service

import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.model.ManifestDropVerification
import kotlin.math.max

/**
 * Verifies extracted delivery stops against explicit route-summary drop counts, anchor counts,
 * and paperwork drop numbering (1..N), and merges recovered stops without duplicating deliveries.
 */
object ManifestVerifier {

    private val UK_POSTCODE_REGEX = Regex("""\b([A-Z]{1,2}[0-9][A-Z0-9]?\s*[0-9][A-Z]{2})\b""", RegexOption.IGNORE_CASE)
    private val ORDER_ID_ANY_REGEX = Regex(
        """\(\s*Order\s*ID\s*:\s*([^)]+)\)|\bOrder\s*(?:ID|#)\s*[:#-]?\s*([A-Za-z0-9#-]+)""",
        RegexOption.IGNORE_CASE
    )
    private val EXPLICIT_STOP_TAG_REGEX = Regex("""(?:^|\n)\s*(?:Stop|Drop)\s*#?\s*(\d{1,3})\b""", RegexOption.IGNORE_CASE)

    fun countUniqueOrderAnchors(text: String): Int {
        if (text.isBlank()) return 0
        val orderIds = ORDER_ID_ANY_REGEX.findAll(text)
            .mapNotNull { m ->
                (m.groupValues.getOrNull(1)?.takeIf { it.isNotBlank() }
                    ?: m.groupValues.getOrNull(2)?.takeIf { it.isNotBlank() })
                    ?.trim()
                    ?.lowercase()
            }
            .filter { it.length >= 3 }
            .toSet()
        return orderIds.size
    }

    fun countExplicitStopTags(text: String): Int {
        if (text.isBlank()) return 0
        return EXPLICIT_STOP_TAG_REGEX.findAll(text)
            .mapNotNull { it.groupValues[1].toIntOrNull()?.takeIf { n -> n in 1..300 } }
            .toSet()
            .size
    }

    fun verifyDrops(
        rawTextSources: List<String>,
        extractedStops: List<DeliveryStop>,
        anchorCountSeen: Int = 0,
        recoveryPassesUsed: Int = 0
    ): ManifestDropVerification {
        val combinedSources = rawTextSources.filter { it.isNotBlank() }
        val summaryReportedCount = combinedSources
            .mapNotNull { DeliveryParser.extractSummaryReportedDropCount(it) }
            .maxOrNull()

        val computedAnchorCount = max(
            anchorCountSeen,
            combinedSources.maxOfOrNull { max(countUniqueOrderAnchors(it), countExplicitStopTags(it)) } ?: 0
        )

        val explicitDropInts = extractedStops
            .mapNotNull { it.dropNumber?.trim()?.toIntOrNull()?.takeIf { n -> n in 1..300 } }
        val rawStopTagMax = combinedSources
            .flatMap { EXPLICIT_STOP_TAG_REGEX.findAll(it).toList() }
            .mapNotNull { it.groupValues[1].toIntOrNull()?.takeIf { n -> n in 1..300 } }
            .maxOrNull()

        val highestStopDrop = explicitDropInts.maxOrNull()
        val lowestStopDrop = explicitDropInts.minOrNull()
        val highestDropSeen = listOfNotNull(highestStopDrop, rawStopTagMax).maxOrNull()
            ?.takeIf { maxVal ->
                // Guard against a stray misread year/postcode integer inflating expected count
                val reasonableUpperBound = max(extractedStops.size * 2 + 12, (lowestStopDrop ?: 0) + extractedStops.size + 12)
                maxVal <= max(reasonableUpperBound, summaryReportedCount ?: 0).coerceAtLeast(30)
            }

        val isShiftedWave = lowestStopDrop != null && lowestStopDrop > 2 &&
            summaryReportedCount != null && explicitDropInts.size >= summaryReportedCount

        val expectedDropCount = when {
            summaryReportedCount != null && computedAnchorCount > summaryReportedCount -> computedAnchorCount
            summaryReportedCount != null -> summaryReportedCount
            isShiftedWave -> explicitDropInts.size
            highestDropSeen != null && lowestStopDrop != null && lowestStopDrop > 2 &&
                explicitDropInts.size >= (highestDropSeen - lowestStopDrop + 1) ->
                max(explicitDropInts.size, computedAnchorCount)
            highestDropSeen != null && computedAnchorCount > 0 -> max(highestDropSeen, computedAnchorCount)
            computedAnchorCount > 0 -> computedAnchorCount
            highestDropSeen != null -> highestDropSeen
            else -> extractedStops.size.takeIf { it > 0 }
        }

        val upperRange = expectedDropCount ?: extractedStops.size
        val seenDropSet = explicitDropInts.toSet()
        val missingDrops = if (upperRange in 1..300 && explicitDropInts.size >= (extractedStops.size / 2).coerceAtLeast(1)) {
            if (isShiftedWave && highestStopDrop != null) {
                (lowestStopDrop!!..highestStopDrop).filter { it !in seenDropSet }
            } else if (!isShiftedWave && lowestStopDrop != null && lowestStopDrop > 2 && summaryReportedCount == null && highestStopDrop != null) {
                (lowestStopDrop..highestStopDrop).filter { it !in seenDropSet }
            } else {
                (1..upperRange).filter { it !in seenDropSet }
            }
        } else {
            emptyList()
        }

        val extractedCount = extractedStops.size
        val countShort = expectedDropCount != null && extractedCount < expectedDropCount
        val hasMissingNumbers = missingDrops.isNotEmpty() &&
            (countShort || (!isShiftedWave && highestDropSeen != null && seenDropSet.size < upperRange))
        val isVerifiedMatch = !countShort && !hasMissingNumbers && extractedCount > 0

        val summaryLabel = buildVerificationSummaryLabel(
            summaryReportedCount = summaryReportedCount,
            expectedDropCount = expectedDropCount,
            extractedCount = extractedCount,
            missingDrops = missingDrops,
            recoveryPassesUsed = recoveryPassesUsed,
            isVerifiedMatch = isVerifiedMatch
        )

        return ManifestDropVerification(
            summaryReportedCount = summaryReportedCount,
            highestDropNumberSeen = highestDropSeen,
            anchorCountSeen = computedAnchorCount,
            expectedDropCount = expectedDropCount,
            extractedDropCount = extractedCount,
            missingDropNumbers = missingDrops,
            recoveryPassesUsed = recoveryPassesUsed,
            isVerifiedMatch = isVerifiedMatch,
            summaryLabel = summaryLabel
        )
    }

    private fun buildVerificationSummaryLabel(
        summaryReportedCount: Int?,
        expectedDropCount: Int?,
        extractedCount: Int,
        missingDrops: List<Int>,
        recoveryPassesUsed: Int,
        isVerifiedMatch: Boolean
    ): String {
        val recoveredNote = if (recoveryPassesUsed > 0) " (auto-recovered)" else ""
        return when {
            extractedCount == 0 ->
                if (expectedDropCount != null) "Route summary lists $expectedDropCount drops · none extracted"
                else "No drops extracted"
            summaryReportedCount != null && isVerifiedMatch ->
                "Verified $extractedCount/$summaryReportedCount drops match route summary$recoveredNote"
            summaryReportedCount != null && !isVerifiedMatch -> {
                val missingPreview = if (missingDrops.isNotEmpty()) {
                    " (missing #${missingDrops.take(5).joinToString(", #")}${if (missingDrops.size > 5) "…" else ""})"
                } else ""
                "Route summary shows $summaryReportedCount drops · extracted $extractedCount$missingPreview"
            }
            expectedDropCount != null && isVerifiedMatch ->
                "Verified all $extractedCount drops across route$recoveredNote"
            expectedDropCount != null -> {
                val missingPreview = if (missingDrops.isNotEmpty()) {
                    " (missing #${missingDrops.take(5).joinToString(", #")}${if (missingDrops.size > 5) "…" else ""})"
                } else ""
                "Detected $expectedDropCount expected drops · extracted $extractedCount$missingPreview"
            }
            else -> "Verified $extractedCount drops extracted"
        }
    }

    /**
     * Merges a secondary/recovery list of stops into [primary], enriching incomplete fields
     * on matching deliveries and appending genuinely missing stops, then orders cleanly
     * by numeric drop number / source order.
     */
    fun mergeRecoveredStops(
        primary: List<DeliveryStop>,
        recovered: List<DeliveryStop>
    ): List<DeliveryStop> {
        val validRecovered = recovered.filterNot { isLowInfoPlaceholderStop(it) }
        val validPrimary = primary.filterNot { isLowInfoPlaceholderStop(it) }
        if (validPrimary.isEmpty()) return resequenceStops(validRecovered.ifEmpty { recovered })
        if (validRecovered.isEmpty()) return resequenceStops(validPrimary)

        val merged = validPrimary.toMutableList()
        for (candidate in validRecovered) {
            val matchIdx = merged.indexOfFirst { existing ->
                areSameStop(existing, candidate)
            }
            if (matchIdx >= 0) {
                merged[matchIdx] = mergeStopFields(merged[matchIdx], candidate)
            } else {
                merged.add(candidate)
            }
        }
        return resequenceStops(merged)
    }

    private fun isLowInfoPlaceholderStop(stop: DeliveryStop): Boolean {
        val placeholderName = stop.name.isBlank() || stop.name.startsWith("Customer #", ignoreCase = true)
        val placeholderAddr = stop.address.isBlank() || stop.address.startsWith("Central Delivery Stop", ignoreCase = true)
        val placeholderOrder = stop.orderId.isNullOrBlank() || stop.orderId.startsWith("ORD-", ignoreCase = true)
        val noPhone = stop.phone.count { it.isDigit() } < 7
        return placeholderName && placeholderAddr && placeholderOrder && noPhone
    }

    private fun resequenceStops(stops: List<DeliveryStop>): List<DeliveryStop> {
        val sorted = stops.withIndex().sortedWith(
            compareBy<IndexedValue<DeliveryStop>>(
                { it.value.dropNumber?.trim()?.toIntOrNull() ?: Int.MAX_VALUE },
                { it.index }
            )
        )
        return sorted.mapIndexed { idx, indexed ->
            val stop = indexed.value
            val seq = idx + 1
            stop.copy(
                sourceSequence = seq,
                dropNumber = stop.dropNumber?.takeIf { it.isNotBlank() } ?: seq.toString(),
                delivered = false,
                deliveredAt = null
            )
        }
    }

    private fun areSameStop(a: DeliveryStop, b: DeliveryStop): Boolean {
        val aOrder = a.orderId?.trim()?.takeIf { it.isNotBlank() && !it.startsWith("ORD-", ignoreCase = true) }
        val bOrder = b.orderId?.trim()?.takeIf { it.isNotBlank() && !it.startsWith("ORD-", ignoreCase = true) }
        if (aOrder != null && bOrder != null && aOrder.equals(bOrder, ignoreCase = true)) {
            return true
        }

        val aDrop = a.dropNumber?.trim()?.toIntOrNull()
        val bDrop = b.dropNumber?.trim()?.toIntOrNull()
        val aNameNorm = normalizeName(a.name)
        val bNameNorm = normalizeName(b.name)
        val aAddrNorm = normalizeAddr(a.address)
        val bAddrNorm = normalizeAddr(b.address)

        if (aDrop != null && bDrop != null && aDrop == bDrop) {
            val namesMatch = aNameNorm.isBlank() || bNameNorm.isBlank() ||
                aNameNorm == bNameNorm || aNameNorm.contains(bNameNorm) || bNameNorm.contains(aNameNorm)
            val addrMatch = aAddrNorm.isBlank() || bAddrNorm.isBlank() ||
                aAddrNorm.take(10) == bAddrNorm.take(10)
            if (namesMatch || addrMatch) return true
        }

        val aPhone = a.phone.filter { it.isDigit() }
        val bPhone = b.phone.filter { it.isDigit() }
        if (aPhone.length >= 8 && aPhone == bPhone && (aNameNorm == bNameNorm || aNameNorm.isBlank() || bNameNorm.isBlank())) {
            return true
        }

        val aPostcode = UK_POSTCODE_REGEX.find(a.address)?.groupValues?.getOrNull(1)?.replace(" ", "")?.uppercase()
        val bPostcode = UK_POSTCODE_REGEX.find(b.address)?.groupValues?.getOrNull(1)?.replace(" ", "")?.uppercase()
        if (aNameNorm.length >= 4 && aNameNorm == bNameNorm) {
            if (aPostcode != null && aPostcode == bPostcode) return true
            if (aAddrNorm.length >= 10 && aAddrNorm.take(14) == bAddrNorm.take(14)) return true
        }

        return false
    }

    private fun mergeStopFields(primary: DeliveryStop, secondary: DeliveryStop): DeliveryStop {
        val primaryNamePlaceholder = primary.name.isBlank() || primary.name.startsWith("Customer #", ignoreCase = true)
        val secondaryNamePlaceholder = secondary.name.isBlank() || secondary.name.startsWith("Customer #", ignoreCase = true)
        val bestName = when {
            primaryNamePlaceholder && !secondaryNamePlaceholder -> secondary.name
            !primaryNamePlaceholder && secondaryNamePlaceholder -> primary.name
            secondary.name.length > primary.name.length -> secondary.name
            else -> primary.name
        }

        val primaryOrderFake = primary.orderId.isNullOrBlank() || primary.orderId.startsWith("ORD-", ignoreCase = true)
        val secondaryOrderFake = secondary.orderId.isNullOrBlank() || secondary.orderId.startsWith("ORD-", ignoreCase = true)
        val bestOrder = when {
            !primaryOrderFake -> primary.orderId
            !secondaryOrderFake -> secondary.orderId
            else -> primary.orderId ?: secondary.orderId
        }

        val primaryAddrPlaceholder = primary.address.isBlank() || primary.address.startsWith("Central Delivery Stop", ignoreCase = true)
        val secondaryAddrPlaceholder = secondary.address.isBlank() || secondary.address.startsWith("Central Delivery Stop", ignoreCase = true)
        val bestAddr = when {
            primaryAddrPlaceholder && !secondaryAddrPlaceholder -> secondary.address
            !primaryAddrPlaceholder && secondaryAddrPlaceholder -> primary.address
            UK_POSTCODE_REGEX.containsMatchIn(secondary.address) && !UK_POSTCODE_REGEX.containsMatchIn(primary.address) -> secondary.address
            secondary.address.length > primary.address.length + 4 -> secondary.address
            else -> primary.address
        }

        val bestPhone = if (secondary.phone.count { it.isDigit() } > primary.phone.count { it.isDigit() }) {
            secondary.phone
        } else {
            primary.phone
        }

        val bestNotes = when {
            primary.notes.isBlank() -> secondary.notes
            secondary.notes.isBlank() -> primary.notes
            primary.notes.contains(secondary.notes, ignoreCase = true) -> primary.notes
            secondary.notes.contains(primary.notes, ignoreCase = true) -> secondary.notes
            else -> "${primary.notes} · ${secondary.notes}"
        }

        return primary.copy(
            name = bestName,
            orderId = bestOrder,
            dropNumber = primary.dropNumber ?: secondary.dropNumber,
            phone = bestPhone,
            address = bestAddr,
            timeWindow = primary.timeWindow ?: secondary.timeWindow,
            notes = bestNotes
        )
    }

    private fun normalizeName(value: String): String {
        if (value.startsWith("Customer #", ignoreCase = true)) return ""
        return value.lowercase().replace(Regex("""[^a-z0-9]"""), "")
    }

    private fun normalizeAddr(value: String): String {
        if (value.startsWith("Central Delivery Stop", ignoreCase = true)) return ""
        return value.lowercase().replace(Regex("""[^a-z0-9]"""), "")
    }
}
