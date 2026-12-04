package com.example.routekeeper.data.service

import com.example.routekeeper.data.model.DeliveryStop
import com.example.routekeeper.data.model.DeliveryTimeWindow
import com.example.routekeeper.data.model.GeocodeStatus
import java.util.UUID

object DeliveryParser {

    private val PHONE_LABEL = Regex(
        """\b(?:phone|tel|telephone|mobile|contact|cell)(?:\s+number)?\s*[:#-]?\s*(\+?\s*\d[\d\s().-]{7,})""",
        RegexOption.IGNORE_CASE
    )
    private val GENERIC_PHONE = Regex(
        """(\+?44\s*\d[\d\s().-]{8,}|\b0[1278]\d{2}[\s.-]?\d{3}[\s.-]?\d{3,4}\b|\b07\d{3}[\s.-]?\d{4,6}\b|\+?\d{1,3}[\s.-]?\(?\d{2,4}\)?[\s.-]?\d{3,4}[\s.-]?\d{3,4})"""
    )
    private val ORDER_ID = Regex(
        """\b(?:order\s*id|order\s*#|ref\s*#|job\s*#|invoice\s*#)\s*[:#-]?\s*([a-zA-Z0-9#-]+)|\(\s*order\s*id\s*:\s*([^)]+)\)""",
        RegexOption.IGNORE_CASE
    )
    private val UK_POSTCODE = Regex("""\b([A-Z]{1,2}[0-9][A-Z0-9]?\s*[0-9][A-Z]{2})\b""", RegexOption.IGNORE_CASE)
    private val ROAD_KEYWORDS = Regex(
        """\b(?:street|st|road|rd|avenue|ave|lane|ln|drive|dr|close|cl|way|court|ct|crescent|cres|terrace|square|sq|hill|walk|park|place|pl|gardens|gdns|boulevard|blvd|broadway|row|gate|wharf|quay)\b""",
        RegexOption.IGNORE_CASE
    )
    private val DROP_NUMBER_REGEX = Regex(
        """(?:drop|stop|delivery|job|task)\s*(?:#|no\.?|num\.?)?\s*(\d+)|^(\d+)[.:)]\s+""",
        RegexOption.IGNORE_CASE
    )

    private val ORDER_ID_RECORD_LINE = Regex("""\(\s*Order\s*ID\s*:\s*[^)]+\)""", RegexOption.IGNORE_CASE)
    private val STANDALONE_ORDER_LABEL_LINE = Regex("""^\s*(?:Order\s*ID|Order\s*#)\s*[:#-]?\s*[a-zA-Z0-9#-]+""", RegexOption.IGNORE_CASE)
    private val STANDALONE_INT_REGEX = Regex("""^\d{1,3}$""")
    private val STANDALONE_DASH_REGEX = Regex("""^[-–—]+$""")
    private val LEADING_CLOCK_TOKEN_REGEX = Regex("""^\s*(\d{1,2}[:.]\d{2})\b(?:\s+|$)""")
    private val NOTES_LINE_REGEX = Regex(
        """^\s*(?:delivery\s*notes|driver\s*notes|drop-off|instructions|notes?)\s*:""",
        RegexOption.IGNORE_CASE
    )
    private val TELEMETRY_OR_BREAK_LINE_REGEX = Regex(
        """^\s*(?:arrival\s*:|departure\s*:|delivery\s+time\s*:|break\s*:|\d+(?:\.\d+)?\s*kg\b|\d+\s+departure\s*:).*""",
        RegexOption.IGNORE_CASE
    )
    private val HEADER_FOOTER_LINE = Regex(
        """^\s*(?:route\s*manifest|route\s*summary|route\s*id\s*:|status\s*:|deliveries\s*:|total\s*(?:deliveries|stops|drops|orders)\s*:|stops\s*:|drops\s*:|driver\s*:|vehicle\s*:|dispatch\s*:|return\s*:|total\s*packages|page\s+\d+(?:\s+of\s+\d+)?|printed\s+on|generated\s+on|date\s*:|\*{2,}\s*confidential.*|these\s+orders\s+contain\s+age-restricted.*|(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)\s*,).*""",
        RegexOption.IGNORE_CASE
    )
    private val NEW_STOP_LINE = Regex(
        """^\s*(?:(?:customer\s*name|recipient|client|deliver\s*to|name)\s*:|(?:stop|drop|delivery|job)\s*#?\s*\d+(?:\s*[:.\-–]|\s+[a-zA-Z]|$)|\d{1,3}\s*[.)]\s+(?!.*\b(?:kg|min|minutes|hrs|hours|am|pm)\b)[a-zA-Z])""",
        RegexOption.IGNORE_CASE
    )
    private val SUMMARY_DROP_LABEL_COUNT = Regex(
        """\b(?:total\s+(?:deliveries|stops|drops|orders)|(?:deliveries|stops|drops|orders)\s+count|number\s+of\s+(?:deliveries|stops|drops)|deliveries|stops|drops)\s*[:=#-]?\s*(\d{1,3})\b""",
        RegexOption.IGNORE_CASE
    )
    private val SUMMARY_COUNT_BEFORE_WORD = Regex(
        """\b(\d{1,3})\s+(?:deliveries|stops|drops)\b""",
        RegexOption.IGNORE_CASE
    )

    fun cleanName(value: String): String {
        return value
            .replace(ORDER_ID, "")
            .replace(PHONE_LABEL, "")
            .replace(Regex("""\b(?:stop|drop|delivery|job|task)\s*#?\s*\d+\s*[:.-]?\s*""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""[★☆]?\s*\bnew\s+customer\b""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\b(?:customer|client|recipient|name)\s*:\s*""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""[★☆•▪■|]"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', ',', ';', ':', '-', '.', '(', ')')
    }

    fun cleanPhone(value: String): String {
        val compact = value.trim().replace(Regex("""[^\d+]"""), "")
        return if (compact.startsWith("+")) {
            "+" + compact.substring(1).replace("+", "")
        } else {
            compact.replace("+", "")
        }
    }

    fun cleanAddress(value: String): String {
        return value
            .replace(Regex("""^\s*(?:address|delivery\s+address|location)\s*[:#-]?\s*""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""^\s*\d{1,2}:\d{2}\s+"""), "")
            .replace(Regex("""\b(?:time\s*slot|delivery\s*window|slot|window|eta|between|deliver\s+between)\s*[:#-]?\s*[^,;|\n]+""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\b\d{1,2}[:.]\d{2}\s*(?:am|pm)?\s*(?:[-–—~]|to|and)\s*\d{1,2}[:.]\d{2}\s*(?:am|pm)?""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\b(?:morning|afternoon|evening)\s*(?:slot|window)?\b""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+(?:phone|tel|telephone|mobile|contact|drop-off|arrival|departure|delivery\s+time|driver\s+notes|delivery\s+notes|instructions)\s*:.*""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\(\s*Order\s*ID\s*:[^)]*\)""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\(\s*\)"""), "")
            .replace(Regex("""\s*,\s*,+\s*"""), ", ")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', ',', ';', ':', '-', '(', ')')
    }

    fun parseTimeSlot(text: String): DeliveryTimeWindow? {
        if (text.isBlank()) return null
        if (TELEMETRY_OR_BREAK_LINE_REGEX.matches(text) || HEADER_FOOTER_LINE.matches(text)) {
            return null
        }
        val clean = text
            .replace(Regex("""\b\d{1,2}[/-]\d{1,2}[/-]\d{2,4}\b"""), " ")
            .replace(Regex("""\b\d{4}[/-]\d{1,2}[/-]\d{1,2}\b"""), " ")
            .trim()

        if (Regex("""\b(?:morning|am\s*slot|am\s*window|am\s*delivery)\b""", RegexOption.IGNORE_CASE).containsMatchIn(clean)) {
            return DeliveryTimeWindow("09:00", "13:00", 4, "09:00 – 13:00 (4h)")
        }
        if (Regex("""\b(?:afternoon|pm\s*slot|pm\s*window|pm\s*delivery)\b""", RegexOption.IGNORE_CASE).containsMatchIn(clean)) {
            return DeliveryTimeWindow("13:00", "17:00", 4, "13:00 – 17:00 (4h)")
        }
        if (Regex("""\b(?:evening|evening\s*slot)\b""", RegexOption.IGNORE_CASE).containsMatchIn(clean)) {
            return DeliveryTimeWindow("17:00", "21:00", 4, "17:00 – 21:00 (4h)")
        }

        val rangeRegex = Regex(
            """((?:slot|window|time|delivery|between|deliver\s*between|eta|expected|target|period|booked)\s*[:#-]?\s*)?(\d{1,2}[:.]\d{2}\s*(?:am|pm)?|\d{4}|\d{1,2}\s*(?:am|pm)?)\s*(?:[-–—~]|to|and|until)\s*(\d{1,2}[:.]\d{2}\s*(?:am|pm)?|\d{4}|\d{1,2}\s*(?:am|pm)?)""",
            RegexOption.IGNORE_CASE
        )
        val match = rangeRegex.find(clean)
        if (match != null) {
            val hasKeyword = match.groupValues[1].isNotBlank()
            val startRaw = match.groupValues[2].trim()
            val endRaw = match.groupValues[3].trim()
            val hasTimeMarker = hasKeyword ||
                listOf(startRaw, endRaw).any {
                    it.contains(":") || it.contains(".") ||
                        it.contains("am", ignoreCase = true) ||
                        it.contains("pm", ignoreCase = true)
                }
            if (hasTimeMarker) {
                val startTime = normalizeClockOrNull(startRaw)
                val endTime = normalizeClockOrNull(endRaw)
                if (startTime != null && endTime != null) {
                    val durationHours = computeWindowHours(startTime, endTime)
                    return DeliveryTimeWindow(startTime, endTime, durationHours, "$startTime – $endTime")
                }
            }
        }
        return null
    }

    private fun computeWindowHours(startTime: String, endTime: String): Int {
        val startMins = clockToMinutes(startTime) ?: return 1
        val endMins = clockToMinutes(endTime) ?: return 1
        val diff = endMins - startMins
        return if (diff >= 60) (diff / 60).coerceAtLeast(1) else 1
    }

    private fun clockToMinutes(clock: String): Int? {
        val parts = clock.split(":")
        val h = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val m = parts.getOrNull(1)?.toIntOrNull() ?: return null
        return h * 60 + m
    }

    private val ROUTE_LEVEL_DEPARTURE_TIME = Regex(
        """(?:depot\s+departure|departure\s+time|route\s+start(?:\s+time)?|start\s+time|shift\s+start|dispatch(?:\s+time)?|leave\s+time|leave\s+depot|etd)\s*[:#=-]?\s*(\d{1,2}[:.]\d{2}\s*(?:am|pm)?|\d{4}|\d{1,2}\s*(?:am|pm))""",
        RegexOption.IGNORE_CASE
    )
    private val GENERIC_DEPARTURE_TIME = Regex(
        """\bdeparture\s*[:#=-]?\s*(\d{1,2}[:.]\d{2}\s*(?:am|pm)?|\d{4}|\d{1,2}\s*(?:am|pm))""",
        RegexOption.IGNORE_CASE
    )
    private val ROUTE_SUMMARY_WINDOW = Regex(
        """^(?:total\s+packages|route\s+summary|shift|manifest|dispatch).*?(?:delivery\s*window|route\s*window|shift\s*window)\s*[:#-]?\s*(\d{1,2}[:.]\d{2}\s*(?:am|pm)?|\d{4}|\d{1,2}\s*(?:am|pm))""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Auto-extracts a route-level departure/start time (24h "HH:mm") if present in the manifest/PDF.
     * Returns null if no departure time is found so the UI prompts the driver to choose an exact time.
     */
    fun extractDepartureTime(text: String): String? {
        if (text.isBlank()) return null
        val lines = text.lines().map { it.trim() }.filter { it.isNotBlank() }

        // 1. Prioritize explicit route-level departure / dispatch / start time labels
        for (line in lines) {
            ROUTE_LEVEL_DEPARTURE_TIME.find(line)?.let { match ->
                val raw = match.groupValues[1].trim()
                normalizeClockOrNull(raw)?.let { return it }
            }
        }

        // 2. Fallback to route-level summary window line
        for (line in lines) {
            ROUTE_SUMMARY_WINDOW.find(line)?.let { match ->
                val raw = match.groupValues[1].trim()
                normalizeClockOrNull(raw)?.let { return it }
            }
        }

        // 3. Fallback to standalone "Departure:" only when it's not a per-stop telemetry row (paired with Arrival/Delivery time)
        val hasPerStopTelemetry = lines.any {
            it.contains("Arrival:", ignoreCase = true) || it.contains("Delivery time:", ignoreCase = true)
        }
        if (!hasPerStopTelemetry) {
            for (line in lines) {
                GENERIC_DEPARTURE_TIME.find(line)?.let { match ->
                    val raw = match.groupValues[1].trim()
                    normalizeClockOrNull(raw)?.let { return it }
                }
            }
        }

        return null
    }

    /**
     * Extracts the total delivery/drop count explicitly stated in the route summary header or footer
     * (e.g. "Deliveries: 24", "Total Stops: 18", "22 Drops"). Returns null if not explicitly reported.
     */
    fun extractSummaryReportedDropCount(text: String): Int? {
        if (text.isBlank()) return null
        val lines = text.lines().map { it.trim() }.filter { it.isNotBlank() }

        for (line in lines) {
            if (line.contains("Order ID", ignoreCase = true) ||
                line.contains("Delivery time", ignoreCase = true) ||
                line.contains("total packages", ignoreCase = true) && !line.contains("deliveries", ignoreCase = true) && !line.contains("stops", ignoreCase = true) && !line.contains("drops", ignoreCase = true)
            ) {
                if (!SUMMARY_DROP_LABEL_COUNT.containsMatchIn(line)) continue
            }
            SUMMARY_DROP_LABEL_COUNT.find(line)?.let { match ->
                val count = match.groupValues[1].toIntOrNull()
                if (count != null && count in 1..300) {
                    return count
                }
            }
        }

        for (line in lines) {
            if (line.contains("Stop #", ignoreCase = true) || line.contains("Drop #", ignoreCase = true)) continue
            SUMMARY_COUNT_BEFORE_WORD.find(line)?.let { match ->
                val count = match.groupValues[1].toIntOrNull()
                if (count != null && count in 1..300) {
                    return count
                }
            }
        }

        return null
    }

    private fun normalizeClockOrNull(raw: String): String? {
        var clean = raw.trim().lowercase()
        val isPm = clean.contains("pm")
        val isAm = clean.contains("am")
        clean = clean.replace("am", "").replace("pm", "").trim()

        var hour: Int
        val min: Int
        if (!clean.contains(":") && !clean.contains(".") && clean.length == 4 && clean.all { it.isDigit() }) {
            hour = clean.substring(0, 2).toIntOrNull() ?: return null
            min = clean.substring(2, 4).toIntOrNull() ?: return null
        } else {
            val parts = clean.split(":", ".")
            hour = parts[0].toIntOrNull() ?: return null
            min = if (parts.size > 1) parts[1].toIntOrNull() ?: return null else 0
        }

        if (min !in 0..59) return null
        if (isPm && hour in 1..11) hour += 12
        if (isAm && hour == 12) hour = 0
        if (hour !in 0..23) return null
        return "%02d:%02d".format(hour, min)
    }

    fun parseDeliveryList(text: String): List<DeliveryStop> {
        val stops = mutableListOf<DeliveryStop>()
        val rawBlocks = text.split(Regex("""\n\s*[-=]{3,}\s*\n|\n{2,}"""))

        var sequence = 1

        fun commitStop(
            name: String,
            phone: String,
            address: String,
            orderId: String?,
            dropNum: String?,
            timeWindow: DeliveryTimeWindow?,
            pendingTimes: List<String>,
            notes: String
        ) {
            val resolvedWindow = timeWindow ?: if (pendingTimes.size >= 2) {
                val start = pendingTimes[0]
                val end = pendingTimes[1]
                DeliveryTimeWindow(start, end, computeWindowHours(start, end), "$start – $end")
            } else null

            if (address.isNotBlank() || name.isNotBlank()) {
                stops.add(
                    DeliveryStop(
                        id = UUID.randomUUID().toString(),
                        name = name.ifBlank { "Customer #$sequence" },
                        phone = phone,
                        address = address.ifBlank { "Central Delivery Stop #$sequence" },
                        orderId = orderId ?: "ORD-${9920 + sequence}",
                        sourceSequence = sequence,
                        dropNumber = dropNum ?: sequence.toString(),
                        geocodeStatus = GeocodeStatus.PENDING,
                        delivered = false,
                        timeWindow = resolvedWindow,
                        notes = notes
                    )
                )
                sequence++
            }
        }

        for (block in rawBlocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotBlank() }
            if (lines.isEmpty()) continue

            var name = ""
            var phone = ""
            var address = ""
            var orderId: String? = null
            var dropNum: String? = null
            var timeWindow: DeliveryTimeWindow? = null
            val pendingTimes = mutableListOf<String>()
            val notesBuilder = mutableListOf<String>()
            var inNotesSection = false

            fun resetAndCommit() {
                commitStop(
                    name = name,
                    phone = phone,
                    address = address,
                    orderId = orderId,
                    dropNum = dropNum,
                    timeWindow = timeWindow,
                    pendingTimes = pendingTimes,
                    notes = notesBuilder.joinToString(" ").trim()
                )
                name = ""
                phone = ""
                address = ""
                orderId = null
                dropNum = null
                timeWindow = null
                pendingTimes.clear()
                notesBuilder.clear()
                inNotesSection = false
            }

            for (line in lines) {
                if (HEADER_FOOTER_LINE.matches(line) || TELEMETRY_OR_BREAK_LINE_REGEX.matches(line)) {
                    continue
                }
                if (STANDALONE_DASH_REGEX.matches(line)) {
                    continue
                }

                // Standalone stop number line ("1", "2", ...):
                // If previous stop already has both name & address, this begins a new stop.
                // If an orphan/parcel integer landed before any name/address, allow replacing it with the real stop #.
                if (STANDALONE_INT_REGEX.matches(line)) {
                    val intVal = line.toIntOrNull()
                    if (intVal != null && intVal in 1..300) {
                        if (name.isNotBlank() && address.isNotBlank()) {
                            resetAndCommit()
                        }
                        if (dropNum == null || (name.isBlank() && address.isBlank() && orderId == null)) {
                            dropNum = line
                        }
                    }
                    continue
                }

                // Start a new stop if we encounter a new stop header or "(Order ID:" customer header
                val isOrderRecordHeader = ORDER_ID_RECORD_LINE.containsMatchIn(line) &&
                    !line.startsWith("Phone", ignoreCase = true)
                val isStandaloneOrderHeader = STANDALONE_ORDER_LABEL_LINE.containsMatchIn(line)
                val isExplicitNumberedStopHeader = Regex("""^\s*(?:stop|drop|delivery|job)\s*#?\s*\d+""", RegexOption.IGNORE_CASE).containsMatchIn(line) ||
                    Regex("""^\s*\d{1,3}\s*[.)]\s+[a-zA-Z]""").containsMatchIn(line)
                val isNewStopTrigger = NEW_STOP_LINE.containsMatchIn(line) ||
                    isOrderRecordHeader ||
                    (isStandaloneOrderHeader && (orderId != null || address.isNotBlank()))

                val shouldSplitPreviousStop = address.isNotBlank() ||
                    (name.isNotBlank() && (phone.isNotBlank() || orderId != null || isExplicitNumberedStopHeader))
                if (isNewStopTrigger && shouldSplitPreviousStop) {
                    resetAndCommit()
                }

                DROP_NUMBER_REGEX.find(line)?.let { match ->
                    val num = match.groupValues.drop(1).firstOrNull { it.isNotBlank() }
                    if (num != null && dropNum == null) dropNum = num
                }

                ORDER_ID.find(line)?.let { match ->
                    val ord = match.groupValues.drop(1).firstOrNull { it.isNotBlank() }
                    if (ord != null && orderId == null) orderId = ord
                }

                if (line.startsWith("Order ID:", ignoreCase = true)) {
                    continue
                }

                if (NOTES_LINE_REGEX.containsMatchIn(line)) {
                    inNotesSection = true
                    val noteContent = line.replace(Regex("""^\s*Delivery\s*Notes\s*:\s*""", RegexOption.IGNORE_CASE), "").trim()
                    if (noteContent.isNotBlank()) notesBuilder.add(noteContent)
                    // Only capture leading clock token if sortByPosition interleaved stacked timeslot with Drop-off line
                    LEADING_CLOCK_TOKEN_REGEX.find(line)?.let { clockMatch ->
                        normalizeClockOrNull(clockMatch.groupValues[1])?.let { clock ->
                            if (timeWindow == null && pendingTimes.size < 2) pendingTimes.add(clock)
                        }
                    }
                    // Fallback phone only if primary Phone: was missing
                    if (phone.isBlank()) {
                        PHONE_LABEL.find(line)?.let { phone = cleanPhone(it.groupValues[1]) }
                    }
                    continue
                }

                // Phone extraction: always prefer explicit Phone: label; only fallback to generic phone if not in notes
                PHONE_LABEL.find(line)?.let { match ->
                    val extracted = cleanPhone(match.groupValues[1])
                    if (extracted.isNotBlank()) phone = extracted
                } ?: if (!inNotesSection && phone.isBlank()) {
                    GENERIC_PHONE.find(line)?.let { match ->
                        phone = cleanPhone(match.groupValues[1])
                    }
                } else Unit

                // Time slot extraction (single-line slot or stacked/interleaved clock tokens)
                if (timeWindow == null && !inNotesSection) {
                    val directWindow = parseTimeSlot(line)
                    if (directWindow != null) {
                        timeWindow = directWindow
                    } else {
                        val clockMatch = LEADING_CLOCK_TOKEN_REGEX.find(line)
                        if (clockMatch != null) {
                            normalizeClockOrNull(clockMatch.groupValues[1])?.let { clock ->
                                if (pendingTimes.size < 2) pendingTimes.add(clock)
                            }
                            // If line was ONLY the time token (e.g. "07:30"), done with this line
                            if (line.removeRange(clockMatch.range).trim().isEmpty()) {
                                continue
                            }
                        }
                    }
                }

                // Field assignment
                if (
                    line.contains("Customer Name:", ignoreCase = true) ||
                    line.contains("Recipient:", ignoreCase = true) ||
                    line.contains("Client:", ignoreCase = true) ||
                    line.contains("Deliver To:", ignoreCase = true) ||
                    line.startsWith("Name:", ignoreCase = true)
                ) {
                    inNotesSection = false
                    name = cleanName(line.substringAfter(":"))
                } else if (isOrderRecordHeader) {
                    inNotesSection = false
                    val rawBeforeOrder = line.substringBefore("(")
                    val parsedName = cleanName(rawBeforeOrder)
                    if (parsedName.isNotBlank()) {
                        name = parsedName
                    }
                } else if (
                    line.contains("Delivery Address:", ignoreCase = true) ||
                    line.contains("Address:", ignoreCase = true)
                ) {
                    inNotesSection = false
                    address = cleanAddress(line.substringAfter(":"))
                } else if (line.startsWith("Time Slot:", ignoreCase = true)) {
                    inNotesSection = false
                } else if (line.startsWith("Phone", ignoreCase = true)) {
                    // Phone-only line already handled above
                } else if (inNotesSection) {
                    notesBuilder.add(line)
                } else if (
                    name.isBlank() &&
                    !line.contains(":") &&
                    !UK_POSTCODE.containsMatchIn(line) &&
                    !ROAD_KEYWORDS.containsMatchIn(line)
                ) {
                    name = cleanName(line)
                } else if (
                    address.isBlank() &&
                    (UK_POSTCODE.containsMatchIn(line) ||
                        ROAD_KEYWORDS.containsMatchIn(line) ||
                        line.contains("United Kingdom", ignoreCase = true) ||
                        (name.isNotBlank() && line.contains(",")))
                ) {
                    address = cleanAddress(line)
                } else if (
                    name.isNotBlank() &&
                    !line.contains(":") &&
                    PHONE_LABEL.find(line) == null &&
                    GENERIC_PHONE.find(line) == null
                ) {
                    val cleanedPart = cleanAddress(line)
                    if (cleanedPart.isNotBlank()) {
                        address = when {
                            address.isBlank() -> cleanedPart
                            !UK_POSTCODE.containsMatchIn(address) -> "$address, $cleanedPart"
                            else -> address
                        }
                    }
                }
            }

            commitStop(
                name = name,
                phone = phone,
                address = address,
                orderId = orderId,
                dropNum = dropNum,
                timeWindow = timeWindow,
                pendingTimes = pendingTimes,
                notes = notesBuilder.joinToString(" ").trim()
            )
        }
        return stops
    }
}
