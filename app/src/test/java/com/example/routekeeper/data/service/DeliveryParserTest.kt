package com.example.routekeeper.data.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeliveryParserTest {

    @Test
    fun `structured delivery note parses all 6 stops unmarked as delivered`() {
        val sampleNote = """
            ROUTE MANIFEST: CENTRAL DISPATCH
            --------------------------------------------------
            Customer Name: Arthur Pendelton
            Phone Number: +44 20 7946 0192 (Order ID: ORD-9921)
            Address: 10 Downing Street, London, SW1A 2AA
            Time Slot: 09:00 - 10:00 (1h slot)

            Customer Name: Beatrice Higgins
            Phone Number: +44 20 7946 0843 (Order ID: ORD-9922)
            Address: 221B Baker Street, Marylebone, London, NW1 6XE
            Time Slot: 10:00 - 11:00 (1h slot)

            Customer Name: Charles Montgomery
            Phone Number: +44 20 7946 0521 (Order ID: ORD-9923)
            Address: Russell Square, Bloomsbury, London, WC1B 5EH
            Time Slot: 11:00 - 12:00 (1h slot)

            Customer Name: Eleanor Vance
            Phone Number: +44 20 7946 0317 (Order ID: ORD-9924)
            Address: Covent Garden Piazza, London, WC2E 8HD
            Time Slot: 13:00 - 17:00 (4h slot)

            Customer Name: David Sterling
            Phone Number: +44 20 7946 0462 (Order ID: ORD-9925)
            Address: Trafalgar Square, Westminster, London, WC2N 5DN
            Time Slot: 13:00 - 17:00 (4h slot)

            Customer Name: Fiona Gallagher
            Phone Number: +44 20 7946 0779 (Order ID: ORD-9926)
            Address: Borough Market, Southwark, London, SE1 1TL
            Time Slot: 17:00 - 18:00 (1h slot)
        """.trimIndent()
        val stops = DeliveryParser.parseDeliveryList(sampleNote)
        assertEquals(6, stops.size)
        assertTrue(stops.none { it.delivered })
        assertEquals("Arthur Pendelton", stops[0].name)
        assertEquals("+442079460192", stops[0].phone)
        assertEquals("09:00", stops[0].timeWindow?.startTime)
        assertEquals("10:00", stops[0].timeWindow?.endTime)
    }

    @Test
    fun `house and flat number ranges are not misparsed as time windows`() {
        val text = """
            Customer Name: Alice Brown
            Address: Flat 1-2, 12 - 14 Oak Street, London, NW1 8AB
        """.trimIndent()

        val stops = DeliveryParser.parseDeliveryList(text)
        assertEquals(1, stops.size)
        assertNull("Street/flat range should not become a booked slot", stops[0].timeWindow)
        assertEquals("", stops[0].phone)
    }

    @Test
    fun `extracts explicit military and Dispatch header departure times while ignoring per-stop Departure`() {
        assertEquals("07:45", DeliveryParser.extractDepartureTime("Depot Departure: 07:45\nStop 1: Bob"))
        assertEquals("08:30", DeliveryParser.extractDepartureTime("Route Start Time: 0830\nCustomer Name: Bob"))
        assertEquals("00:15", DeliveryParser.extractDepartureTime("Dispatch Time: 12:15 am"))
        assertEquals("08:15", DeliveryParser.extractDepartureTime("Route Summary\nDispatch: 08:15\nArrival: 08:24\nDeparture: 08:32\nDelivery time: 8min"))
        assertEquals("16:00", DeliveryParser.extractDepartureTime("Tuesday, 24 November 2026\nDispatch: 16:00\nReturn: 20:55"))
        assertNull(DeliveryParser.extractDepartureTime("Customer Name: Jane Doe\nAddress: 10 Downing Street\nTime Slot: 10:00 - 11:00"))
        assertNull(DeliveryParser.extractDepartureTime("Arrival: 08:24\nDeparture: 08:32\nDelivery time: 8min"))
    }

    @Test
    fun `splits uncoloned stop headers and appends multiline UK postcode`() {
        val text = """
            Stop #1 - John Smith
            221B Baker Street
            Marylebone, London NW1 6XE
            Time Slot: 0900 - 1030
            Stop #2 - Jane Doe
            Russell Square
            London WC1B 5EH
            Between 1:00 pm and 2:30 pm
        """.trimIndent()

        val stops = DeliveryParser.parseDeliveryList(text)
        assertEquals(2, stops.size)
        assertEquals("John Smith", stops[0].name)
        assertTrue(stops[0].address.contains("NW1 6XE"))
        assertEquals("09:00", stops[0].timeWindow?.startTime)
        assertEquals("10:30", stops[0].timeWindow?.endTime)

        assertEquals("Jane Doe", stops[1].name)
        assertTrue(stops[1].address.contains("WC1B 5EH"))
        assertEquals("13:00", stops[1].timeWindow?.startTime)
        assertEquals("14:30", stops[1].timeWindow?.endTime)
    }

    @Test
    fun `parses raw dispatch route summary OCR text with stacked timeslots, breaks, and notes`() {
        val rawManifestText = """
            *** CONFIDENTIAL. Do not distribute. Destroy after use. ***
            69 kg Arrival: 08:24
            5 Departure: 08:32
            Delivery time: 8min
            Route Summary
            Route ID: route-5408443
            Status: Dispatched
            Deliveries: 25
            Driver: Karl Ellis
            Vehicle: YK21KKV
            Monday, 30 November 2026
            Dispatch: 08:15
            Return: 15:13
            1
            07:30
            -
            08:30
            Mrs Mel Brown (Order ID: 1041670695875) Phone: +447849332714
            Millthorpe School, Nunthorpe Avenue, York, YO23 1WF, United Kingdom
            Drop-off: Morrisons
            6
            09:00
            -
            10:00
            Mr Paul Entwisle (Order ID: 1106597960619) Phone: +447733249876
            5 Hollybank House, 127 Holgate Road, York, YO24 4DE, United Kingdom
            Drop-off: Morrisons / Instructions: Please phone 07733249876 when outside. Don't want
            substitutes for any items please.
            Driver notes: Flats / Apartments, Customer permission to park on drive, flat 5
            12
            10:00
            -
            11:00
            Mrs Teresa Dickinson (Order ID: 1613518482729) Phone: +447874047375
            122 Tudor road york yo243az
            Drop-off: Morrisons / Instructions: please deliver to side door
            14
            11:30
            -
            12:30
            Ms Jo Smart (Order ID: 1794038447815) ★ NEW CUSTOMER Phone: +447538300986
            Belvedere House, Main Street, Sutton on Derwent, York, YO41 4BT, United Kingdom
            Drop-off: Morrisons
            BREAK: 15 minutes (11:40 - 11:55)
            19
            10:00
            -
            14:00
            Theresa Kay (Order ID: 1950053486841) Phone: +447547289037
            22 St. Benedict Road, York, YO23 1YA, United Kingdom
            Drop-off: Morrisons
        """.trimIndent()

        assertEquals("08:15", DeliveryParser.extractDepartureTime(rawManifestText))

        val stops = DeliveryParser.parseDeliveryList(rawManifestText)
        assertEquals(5, stops.size)

        // Stop 1
        assertEquals("Mrs Mel Brown", stops[0].name)
        assertEquals("+447849332714", stops[0].phone)
        assertEquals("Millthorpe School, Nunthorpe Avenue, York, YO23 1WF, United Kingdom", stops[0].address)
        assertEquals("1041670695875", stops[0].orderId)
        assertEquals("1", stops[0].dropNumber)
        assertEquals("07:30", stops[0].timeWindow?.startTime)
        assertEquals("08:30", stops[0].timeWindow?.endTime)

        // Stop 6: primary +44 phone preserved despite instruction text containing 07733249876 and flat 5
        assertEquals("Mr Paul Entwisle", stops[1].name)
        assertEquals("+447733249876", stops[1].phone)
        assertEquals("5 Hollybank House, 127 Holgate Road, York, YO24 4DE, United Kingdom", stops[1].address)
        assertEquals("09:00", stops[1].timeWindow?.startTime)
        assertEquals("10:00", stops[1].timeWindow?.endTime)

        // Stop 12: spaceless lowercase postcode
        assertEquals("Mrs Teresa Dickinson", stops[2].name)
        assertEquals("+447874047375", stops[2].phone)
        assertEquals("122 Tudor road york yo243az", stops[2].address)
        assertEquals("10:00", stops[2].timeWindow?.startTime)
        assertEquals("11:00", stops[2].timeWindow?.endTime)

        // Stop 14: NEW CUSTOMER badge stripped cleanly
        assertEquals("Ms Jo Smart", stops[3].name)
        assertEquals("+447538300986", stops[3].phone)
        assertEquals("Belvedere House, Main Street, Sutton on Derwent, York, YO41 4BT, United Kingdom", stops[3].address)
        assertEquals("11:30", stops[3].timeWindow?.startTime)
        assertEquals("12:30", stops[3].timeWindow?.endTime)

        // Stop 19: break row ignored, 4h slot duration preserved, no-title name preserved
        assertEquals("Theresa Kay", stops[4].name)
        assertEquals("+447547289037", stops[4].phone)
        assertEquals("22 St. Benedict Road, York, YO23 1YA, United Kingdom", stops[4].address)
        assertNotNull(stops[4].timeWindow)
        assertEquals("10:00", stops[4].timeWindow?.startTime)
        assertEquals("14:00", stops[4].timeWindow?.endTime)
        assertEquals(4, stops[4].timeWindow?.durationHours)
    }

    @Test
    fun `parses interleaved sortByPosition dispatch text when stop number follows customer name`() {
        val interleaved = """
            Route Summary
            Dispatch: 16:00
            Mrs Mel Brown (Order ID: 1041670695875) Phone: +447849332714
            1
            Millthorpe School, Nunthorpe Avenue, York, YO23 1WF, United Kingdom
            07:30 Drop-off: Morrisons 69 kg Arrival: 08:24
            -
            5 Departure: 08:32
            08:30
            Delivery time: 8min
            Miss Katie Hatfield (Order ID: 1594986428709) Phone: +447912530272
            6
            Fishergate, YO104AP, United Kingdom
            09:00 Drop-off: Morrisons / Instructions: Funfishers club 26 kg Arrival: 09:11
            -
            3 Departure: 09:19
            10:00
            Delivery time: 8min
        """.trimIndent()

        assertEquals("16:00", DeliveryParser.extractDepartureTime(interleaved))

        val stops = DeliveryParser.parseDeliveryList(interleaved)
        assertEquals(2, stops.size)

        assertEquals("Mrs Mel Brown", stops[0].name)
        assertEquals("+447849332714", stops[0].phone)
        assertEquals("Millthorpe School, Nunthorpe Avenue, York, YO23 1WF, United Kingdom", stops[0].address)
        assertEquals("07:30", stops[0].timeWindow?.startTime)
        assertEquals("08:30", stops[0].timeWindow?.endTime)

        assertEquals("Miss Katie Hatfield", stops[1].name)
        assertEquals("+447912530272", stops[1].phone)
        assertEquals("Fishergate, YO104AP, United Kingdom", stops[1].address)
        assertEquals("09:00", stops[1].timeWindow?.startTime)
        assertEquals("10:00", stops[1].timeWindow?.endTime)
    }

    @Test
    fun `preserves building or business name line before street line in multi-line address`() {
        val text = """
            Stop #1
            Customer Name: Hotel Reception
            Address: The Grand Hotel
            Station Rise, York, YO1 6GD
            Time Slot: 09:00 - 10:00
        """.trimIndent()

        val stops = DeliveryParser.parseDeliveryList(text)
        assertEquals(1, stops.size)
        assertEquals("The Grand Hotel, Station Rise, York, YO1 6GD", stops[0].address)
    }
}
