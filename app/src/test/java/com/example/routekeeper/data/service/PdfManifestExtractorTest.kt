package com.example.routekeeper.data.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PdfManifestExtractorTest {

    @Test
    fun `reconstructRouteTableFromSpans pairs interleaved multi-column PDF rows cleanly`() {
        // Coordinates mirror actual 612x792 dispatch PDF layout (yDirAdj increases top-to-bottom):
        // Stop # appears ~5pt below Customer Name, stacked timeslot interleaves with Address & Arrival/Departure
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
}
