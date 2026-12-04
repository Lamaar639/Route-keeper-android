package com.example.routekeeper.data.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfManifestExtractorTest {

    @Test
    fun `reconstructRouteTableFromSpans pairs interleaved multi-column PDF rows cleanly`() {
        val spans = listOf(
            // Header
            PdfTextSpan(40f, 32f, "Route Summary"),
            PdfTextSpan(498f, 23f, "Dispatch: 08:15"),
            PdfTextSpan(41f, 47f, "Route ID: route-5408443"),

            // Row 1
            PdfTextSpan(85f, 111f, "Mrs Mel Brown (Order ID: 1041670695875)"),
            PdfTextSpan(466f, 111f, "Phone: +447849332714"),
            PdfTextSpan(55f, 116.2f, "1"),
            PdfTextSpan(85f, 122.6f, "Millthorpe School, Nunthorpe Avenue, York, YO23 1WF, United Kingdom"),
            PdfTextSpan(44f, 136.2f, "07:30"),
            PdfTextSpan(85f, 136.2f, "Drop-off: Morrisons"),
            PdfTextSpan(432f, 136.2f, "69 kg"),
            PdfTextSpan(469f, 136.2f, "Arrival: 08:24"),
            PdfTextSpan(56f, 143.3f, "-"),
            PdfTextSpan(438f, 148.6f, "5"),
            PdfTextSpan(469f, 148.6f, "Departure: 08:32"),
            PdfTextSpan(44f, 152.2f, "08:30"),
            PdfTextSpan(469f, 160.1f, "Delivery time: 8min"),

            // Row 18-style long instructions containing misleading address & phone + break banner above
            PdfTextSpan(210f, 170f, "BREAK: 15 minutes (12:35 - 12:50)"),
            PdfTextSpan(85f, 185f, "Miss Mickela Clarey (Order ID: 1287805437230) ★ NEW CUSTOMER"),
            PdfTextSpan(466f, 185f, "Phone: +447917541351"),
            PdfTextSpan(53f, 190f, "18"),
            PdfTextSpan(85f, 197f, "121 Hempland Lane, York, YO31 1BB, United Kingdom"),
            PdfTextSpan(44f, 210f, "12:30"),
            PdfTextSpan(85f, 210f, "Drop-off: Morrisons / Instructions: 121, Hempland Lane, York, YO311BB - Coming from the"),
            PdfTextSpan(469f, 210f, "Arrival: 13:23"),
            PdfTextSpan(56f, 217f, "-"),
            PdfTextSpan(85f, 222f, "south up Burnholme Drive, call 07000000000."),
            PdfTextSpan(44f, 226f, "13:30"),
            PdfTextSpan(469f, 226f, "Departure: 13:30")
        )

        val reconstructed = PdfManifestExtractor.reconstructRouteTableFromSpans(
            spans = spans,
            pageWidth = 612f,
            includeHeader = true
        )
        assertNotNull(reconstructed)

        assertEquals("08:15", DeliveryParser.extractDepartureTime(reconstructed!!))

        val stops = DeliveryParser.parseDeliveryList(reconstructed)
        assertEquals(2, stops.size)

        assertEquals("Mrs Mel Brown", stops[0].name)
        assertEquals("+447849332714", stops[0].phone)
        assertEquals("Millthorpe School, Nunthorpe Avenue, York, YO23 1WF, United Kingdom", stops[0].address)
        assertEquals("1041670695875", stops[0].orderId)
        assertEquals("1", stops[0].dropNumber)
        assertEquals("07:30", stops[0].timeWindow?.startTime)
        assertEquals("08:30", stops[0].timeWindow?.endTime)

        assertEquals("Miss Mickela Clarey", stops[1].name)
        assertEquals("+447917541351", stops[1].phone)
        assertEquals("121 Hempland Lane, York, YO31 1BB, United Kingdom", stops[1].address)
        assertEquals("1287805437230", stops[1].orderId)
        assertEquals("18", stops[1].dropNumber)
        assertEquals("12:30", stops[1].timeWindow?.startTime)
        assertEquals("13:30", stops[1].timeWindow?.endTime)
    }

    @Test
    fun `reconstructRouteTableFromSpans handles tight margins wide Order ID gap and wrapped Order ID`() {
        // Simulates shifted left margin (x=72 on A4 595pt < 0.136*595=80.9pt),
        // Name + Order ID split into two horizontal spans, and Order ID wrapped below Name
        val spans = listOf(
            PdfTextSpan(28f, 30f, "Deliveries: 3"),
            // Drop 1: Customer at x=72 (inside old hardcoded 0.136*595=80.9 cutoff!)
            PdfTextSpan(34f, 95f, "1"),
            PdfTextSpan(72f, 90f, "Arthur Pendelton"),
            PdfTextSpan(220f, 90f, "(Order ID: ORD-101)"),
            PdfTextSpan(72f, 104f, "12 Bishopthorpe Road, York, YO23 1JJ"),
            PdfTextSpan(440f, 90f, "Phone: 07700900111"),

            // Drop 2: Customer Name on line 1, "(Order ID: ...)" wrapped on line 2
            PdfTextSpan(34f, 145f, "2"),
            PdfTextSpan(72f, 140f, "Sarah Jenkins"),
            PdfTextSpan(72f, 152f, "(Order ID: ORD-102)"),
            PdfTextSpan(72f, 165f, "44 Bootham, York, YO30 7BL"),
            PdfTextSpan(440f, 140f, "Phone: 07700900222"),

            // Drop 3: Unparenthesized Order ID header
            PdfTextSpan(34f, 205f, "3"),
            PdfTextSpan(72f, 200f, "Gareth Davies"),
            PdfTextSpan(72f, 212f, "Order ID: ORD-103"),
            PdfTextSpan(72f, 224f, "9 Fulford Road, York, YO10 4AA"),
            PdfTextSpan(440f, 200f, "Phone: 07700900333")
        )

        val reconstructed = PdfManifestExtractor.reconstructRouteTableFromSpans(
            spans = spans,
            pageWidth = 595f,
            includeHeader = true
        )
        assertNotNull(reconstructed)
        val stops = DeliveryParser.parseDeliveryList(reconstructed!!)

        assertEquals(3, stops.size)
        assertEquals("Arthur Pendelton", stops[0].name)
        assertEquals("ORD-101", stops[0].orderId)
        assertEquals("Sarah Jenkins", stops[1].name)
        assertEquals("ORD-102", stops[1].orderId)
        assertEquals("Gareth Davies", stops[2].name)
        assertEquals("ORD-103", stops[2].orderId)
    }

    @Test
    fun `extractSummaryReportedDropCount extracts summary totals and ignores weights or durations`() {
        assertEquals(24, DeliveryParser.extractSummaryReportedDropCount("Route Summary\nDeliveries: 24\nTotal packages: 38"))
        assertEquals(18, DeliveryParser.extractSummaryReportedDropCount("Total Stops: 18 · Dispatch: 08:00"))
        assertEquals(15, DeliveryParser.extractSummaryReportedDropCount("15 Drops\n69 kg\nBREAK: 15 minutes"))
        assertNull(DeliveryParser.extractSummaryReportedDropCount("Total packages: 40\nDelivery time: 8min\n69 kg"))
    }

    @Test
    fun `verifyAndRecoverParsedStops double-checks summary count and recovers missing drops from alternate extraction`() {
        // Primary text stopped early at Drop 2 despite summary stating Deliveries: 5
        val primaryPage1 = """
            Route Summary
            Deliveries: 5
            Dispatch: 08:15

            Stop #1
            Customer Name: Alice One
            Order ID: 9001
            Address: 10 Micklegate, York, YO1 6JX

            Stop #2
            Customer Name: Bob Two
            Order ID: 9002
            Address: 20 Coney Street, York, YO1 9NA
        """.trimIndent()

        // Alternate page extraction has Drops 3, 4, 5 that had a different column layout
        val alternatePage1 = """
            Stop #3
            Customer Name: Charlie Three
            Order ID: 9003
            Address: 30 Shambles, York, YO1 7LX

            4. Diana Four
            Order ID: 9004
            Address: 40 Monkgate, York, YO31 7PF

            Stop #5
            Customer Name: Edward Five
            Order ID: 9005
            Address: 50 Walmgate, York, YO1 9TJ
        """.trimIndent()

        val result = PdfManifestExtractor.verifyAndRecoverParsedStops(
            primaryPageTexts = listOf(primaryPage1),
            alternatePageGroups = listOf(listOf(alternatePage1))
        )

        assertEquals(5, result.stops.size)
        assertEquals("08:15", result.extractedDeparture)
        assertTrue(result.verification.isVerifiedMatch)
        assertEquals(5, result.verification.summaryReportedCount)
        assertEquals(5, result.verification.extractedDropCount)
        assertEquals(emptyList<Int>(), result.verification.missingDropNumbers)
        assertTrue(result.verification.recoveryPassesUsed >= 1)
        assertEquals(listOf("1", "2", "3", "4", "5"), result.stops.map { it.dropNumber })
    }

    @Test
    fun `verifyDrops flags missing drop numbers when summary expects more drops than extracted`() {
        val rawSummary = "Route Summary\nDeliveries: 4\nDispatch: 09:00"
        val partialStops = DeliveryParser.parseDeliveryList(
            """
            Stop #1
            Customer Name: Alice
            Address: 1 High St, York, YO1 1AA

            Stop #2
            Customer Name: Bob
            Address: 2 High St, York, YO1 1BB

            Stop #4
            Customer Name: Diana
            Address: 4 High St, York, YO1 1DD
            """.trimIndent()
        )

        val verification = ManifestVerifier.verifyDrops(
            rawTextSources = listOf(rawSummary),
            extractedStops = partialStops
        )

        assertFalse(verification.isVerifiedMatch)
        assertEquals(4, verification.expectedDropCount)
        assertEquals(3, verification.extractedDropCount)
        assertEquals(listOf(3), verification.missingDropNumbers)
        assertTrue(verification.summaryLabel.contains("missing #3"))
    }

    @Test
    fun `reconstructRouteTableFromSpans returns null for non-table generic manifests`() {
        val genericSpans = listOf(
            PdfTextSpan(40f, 50f, "Customer Name: Arthur Pendelton"),
            PdfTextSpan(40f, 65f, "Phone Number: +44 20 7946 0192"),
            PdfTextSpan(40f, 80f, "Address: 10 Downing Street, London, SW1A 2AA"),
            PdfTextSpan(40f, 95f, "Time Slot: 09:00 - 10:00")
        )

        val reconstructed = PdfManifestExtractor.reconstructRouteTableFromSpans(genericSpans, pageWidth = 612f)
        assertNull(reconstructed)
    }

    @Test
    fun `reconstructRouteTableFromSpans recognizes formatted left drop tags and avoids header off-by-one`() {
        val spans = listOf(
            // Header + trailing line above first anchor
            PdfTextSpan(40f, 30f, "Route Summary"),
            PdfTextSpan(40f, 45f, "Deliveries: 3"),
            PdfTextSpan(490f, 30f, "Dispatch: 08:00"),

            // Row 1 with "#1" drop format
            PdfTextSpan(48f, 95f, "#1"),
            PdfTextSpan(90f, 90f, "Alice First (Order ID: 101)"),
            PdfTextSpan(460f, 90f, "Phone: 07700900101"),
            PdfTextSpan(90f, 105f, "10 Micklegate, York, YO1 6JX"),

            // Row 2 with "2." drop format
            PdfTextSpan(48f, 145f, "2."),
            PdfTextSpan(90f, 140f, "Bob Second (Order ID: 102)"),
            PdfTextSpan(460f, 140f, "Phone: 07700900102"),
            PdfTextSpan(90f, 155f, "20 Coney Street, York, YO1 9NA"),

            // Row 3 with "Drop 3" format
            PdfTextSpan(42f, 195f, "Drop 3"),
            PdfTextSpan(90f, 190f, "Charlie Third (Order ID: 103)"),
            PdfTextSpan(460f, 190f, "Phone: 07700900103"),
            PdfTextSpan(90f, 205f, "30 Shambles, York, YO1 7LX")
        )

        val reconstructed = PdfManifestExtractor.reconstructRouteTableFromSpans(
            spans = spans,
            pageWidth = 612f,
            includeHeader = true,
            useSequentialStopFallback = false
        )
        assertNotNull(reconstructed)
        val stops = DeliveryParser.parseDeliveryList(reconstructed!!)
        assertEquals(3, stops.size)
        assertEquals(listOf("1", "2", "3"), stops.map { it.dropNumber })
        assertEquals(listOf("Alice First", "Bob Second", "Charlie Third"), stops.map { it.name })
    }

    @Test
    fun `verifyDrops does not falsely flag earlier drops on shifted afternoon wave`() {
        val rawSummary = "Route Summary\nDeliveries: 4\nDispatch: 15:00"
        val afternoonStops = DeliveryParser.parseDeliveryList(
            """
            Stop #15
            Customer Name: Stop Fifteen
            Address: 15 Station Road, York, YO24 1AA

            Stop #16
            Customer Name: Stop Sixteen
            Address: 16 Station Road, York, YO24 1AB

            Stop #17
            Customer Name: Stop Seventeen
            Address: 17 Station Road, York, YO24 1AC

            Stop #18
            Customer Name: Stop Eighteen
            Address: 18 Station Road, York, YO24 1AD
            """.trimIndent()
        )

        val verification = ManifestVerifier.verifyDrops(
            rawTextSources = listOf(rawSummary),
            extractedStops = afternoonStops
        )

        assertTrue(verification.isVerifiedMatch)
        assertEquals(emptyList<Int>(), verification.missingDropNumbers)
        assertEquals(4, verification.expectedDropCount)
        assertEquals(4, verification.extractedDropCount)
    }

    @Test
    fun `verifyAndRecoverParsedStops preserves multi-page unnumbered stops without colliding as Stop 1`() {
        val page1 = """
            Route Summary
            Deliveries: 4
            Dispatch: 08:30

            Customer Name: Page One Alpha
            Order ID: A1
            Address: 1 Bootham, York, YO30 7BL

            Customer Name: Page One Beta
            Order ID: A2
            Address: 2 Bootham, York, YO30 7BL
        """.trimIndent()

        val page2 = """
            Customer Name: Page Two Gamma
            Order ID: B1
            Address: 3 Gillygate, York, YO31 7EQ

            Customer Name: Page Two Delta
            Order ID: B2
            Address: 4 Gillygate, York, YO31 7EQ
        """.trimIndent()

        val result = PdfManifestExtractor.verifyAndRecoverParsedStops(
            primaryPageTexts = listOf(page1, page2)
        )

        assertEquals(4, result.stops.size)
        assertEquals(
            listOf("Page One Alpha", "Page One Beta", "Page Two Gamma", "Page Two Delta"),
            result.stops.map { it.name }
        )
        assertEquals(listOf("1", "2", "3", "4"), result.stops.map { it.dropNumber })
    }
}
