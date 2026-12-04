package com.example.routekeeper.data.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class PhotoManifestExtractorTest {

    private fun lineWords(
        text: String,
        startX: Float,
        topY: Float,
        height: Float = 26f,
        charWidth: Float = 13f,
        angleDeg: Float = 0f
    ): List<OcrWordBox> {
        var cursorX = startX
        return text.split(" ").filter { it.isNotEmpty() }.map { token ->
            val width = token.length * charWidth
            val box = OcrWordBox(
                text = token,
                left = cursorX,
                top = topY,
                right = cursorX + width,
                bottom = topY + height,
                angleDeg = angleDeg
            )
            cursorX += width + charWidth
            box
        }
    }

    @Test
    fun `extractSinglePhotoFromWords reconstructs landscape PC screen table with desk margins`() {
        // 1920x1080 landscape photo of a monitor sitting in the middle horizontally (x ~ 240..1680)
        val words = buildList {
            addAll(lineWords("Route Summary", startX = 280f, topY = 80f))
            addAll(lineWords("Dispatch: 08:15", startX = 1360f, topY = 80f))

            // Row 1
            addAll(lineWords("1", startX = 290f, topY = 188f))
            addAll(lineWords("Mrs Mel Brown (Order ID: 1041670695875)", startX = 460f, topY = 180f))
            addAll(lineWords("Phone: +447849332714", startX = 1320f, topY = 180f))
            addAll(lineWords("07:30", startX = 270f, topY = 225f))
            addAll(lineWords("Millthorpe School, Nunthorpe Avenue, York, YO23 1WF", startX = 460f, topY = 218f))
            addAll(lineWords("Arrival: 08:24", startX = 1320f, topY = 218f))
            addAll(lineWords("08:30", startX = 270f, topY = 264f))
            addAll(lineWords("Drop-off: Reception desk", startX = 460f, topY = 256f))
        }

        val extraction = PhotoManifestExtractor.extractSinglePhotoFromWords(
            photoIndex = 0,
            displayName = "pc_monitor.jpg",
            imageWidth = 1920,
            imageHeight = 1080,
            words = words
        )

        assertEquals("Landscape", extraction.orientationLabel)
        assertEquals("08:15", extraction.departureTime)
        assertEquals(1, extraction.stops.size)

        val stop = extraction.stops.first()
        assertEquals("Mrs Mel Brown", stop.name)
        assertEquals("1041670695875", stop.orderId)
        assertEquals("1", stop.dropNumber)
        assertEquals("+447849332714", stop.phone)
        assertEquals("Millthorpe School, Nunthorpe Avenue, York, YO23 1WF", stop.address)
        assertEquals("07:30", stop.timeWindow?.startTime)
        assertEquals("08:30", stop.timeWindow?.endTime)
    }

    @Test
    fun `mergeAndOrderPhotoExtractions reorders out-of-order photos and deduplicates overlaps`() {
        // Photo 1 captured later drops first (#12, #15)
        val photo1Words = buildList {
            addAll(lineWords("Page 3 of 3", startX = 100f, topY = 40f))
            addAll(lineWords("12", startX = 80f, topY = 160f))
            addAll(lineWords("Miss Clarey (Order ID: 888012)", startX = 220f, topY = 152f))
            addAll(lineWords("Phone: +447917541351", startX = 1020f, topY = 152f))
            addAll(lineWords("12:30", startX = 65f, topY = 198f))
            addAll(lineWords("121 Hempland Lane, York, YO31 1BB", startX = 220f, topY = 190f))
            addAll(lineWords("13:30", startX = 65f, topY = 236f))

            addAll(lineWords("15", startX = 80f, topY = 340f))
            addAll(lineWords("Mr Patel (Order ID: 888015)", startX = 220f, topY = 332f))
            addAll(lineWords("Phone: +447700900115", startX = 1020f, topY = 332f))
            addAll(lineWords("14:00", startX = 65f, topY = 378f))
            addAll(lineWords("44 Bishopthorpe Road, York, YO23 1JS", startX = 220f, topY = 370f))
            addAll(lineWords("15:00", startX = 65f, topY = 416f))
        }

        // Photo 2 captured header + Drops #1 and #2 (out of order!)
        val photo2Words = buildList {
            addAll(lineWords("Route Summary", startX = 80f, topY = 40f))
            addAll(lineWords("Dispatch: 07:45", startX = 1020f, topY = 40f))
            addAll(lineWords("Page 1 of 3", startX = 80f, topY = 75f))

            addAll(lineWords("1", startX = 80f, topY = 160f))
            addAll(lineWords("Ms Taylor (Order ID: 888001)", startX = 220f, topY = 152f))
            addAll(lineWords("Phone: +447700900101", startX = 1020f, topY = 152f))
            addAll(lineWords("08:00", startX = 65f, topY = 198f))
            addAll(lineWords("10 Bootham, York, YO30 7BL", startX = 220f, topY = 190f))
            addAll(lineWords("09:00", startX = 65f, topY = 236f))

            addAll(lineWords("2", startX = 80f, topY = 340f))
            addAll(lineWords("Mr Green (Order ID: 888002)", startX = 220f, topY = 332f))
            addAll(lineWords("09:00", startX = 65f, topY = 378f))
            addAll(lineWords("22 Gillygate, York, YO31 7EQ", startX = 220f, topY = 370f))
            addAll(lineWords("10:00", startX = 65f, topY = 416f))
        }

        // Photo 3 captured Drops #5 and #12 (overlapping Drop #12 with extra note!)
        val photo3Words = buildList {
            addAll(lineWords("Page 2 of 3", startX = 80f, topY = 40f))

            addAll(lineWords("5", startX = 80f, topY = 160f))
            addAll(lineWords("Dr Khan (Order ID: 888005)", startX = 220f, topY = 152f))
            addAll(lineWords("10:30", startX = 65f, topY = 198f))
            addAll(lineWords("8 Coney Street, York, YO1 9NA", startX = 220f, topY = 190f))
            addAll(lineWords("11:30", startX = 65f, topY = 236f))

            addAll(lineWords("12", startX = 80f, topY = 340f))
            addAll(lineWords("Miss Clarey (Order ID: 888012)", startX = 220f, topY = 332f))
            addAll(lineWords("121 Hempland Lane, York, YO31 1BB", startX = 220f, topY = 370f))
            addAll(lineWords("Drop-off: Ring side bell", startX = 220f, topY = 408f))
        }

        val ext1 = PhotoManifestExtractor.extractSinglePhotoFromWords(0, "shot1.jpg", 1400, 1800, words = photo1Words)
        val ext2 = PhotoManifestExtractor.extractSinglePhotoFromWords(1, "shot2.jpg", 1400, 1800, words = photo2Words)
        val ext3 = PhotoManifestExtractor.extractSinglePhotoFromWords(2, "shot3.jpg", 1400, 1800, words = photo3Words)

        val result = PhotoManifestExtractor.mergeAndOrderPhotoExtractions(listOf(ext1, ext2, ext3))

        assertEquals(3, result.photoCount)
        assertEquals("07:45", result.extractedDeparture)
        assertEquals(listOf("1", "2", "5", "12", "15"), result.stops.map { it.dropNumber })
        assertEquals(listOf(1, 2, 3, 4, 5), result.stops.map { it.sourceSequence })

        // Overlapping Drop #12 keeps Phone from photo1 AND Notes from photo3
        val drop12 = result.stops.first { it.dropNumber == "12" }
        assertEquals("+447917541351", drop12.phone)
        assertEquals("12:30", drop12.timeWindow?.startTime)
        assert(drop12.notes.contains("Ring side bell", ignoreCase = true))
    }

    @Test
    fun `mergeAndOrderPhotoExtractions stitches delivery split across bottom of photo A and top of photo B`() {
        // Photo A cuts off Drop #4 after street address (missing postcode, phone, slot, notes)
        val photoAWords = buildList {
            addAll(lineWords("4", startX = 80f, topY = 200f))
            addAll(lineWords("Mr Arthur Pendelton (Order ID: 555004)", startX = 220f, topY = 192f))
            addAll(lineWords("10 Downing Street", startX = 220f, topY = 230f))
        }

        // Photo B begins with orphan bottom half of Drop #4 above Drop #5!
        val photoBWords = buildList {
            addAll(lineWords("London, SW1A 2AA", startX = 220f, topY = 60f))
            addAll(lineWords("Phone: +442079460192", startX = 1020f, topY = 60f))
            addAll(lineWords("10:00", startX = 65f, topY = 98f))
            addAll(lineWords("Drop-off: Leave with concierge", startX = 220f, topY = 98f))
            addAll(lineWords("11:00", startX = 65f, topY = 136f))

            addAll(lineWords("5", startX = 80f, topY = 240f))
            addAll(lineWords("Mrs Mel Brown (Order ID: 555005)", startX = 220f, topY = 232f))
            addAll(lineWords("Phone: +447849332714", startX = 1020f, topY = 232f))
            addAll(lineWords("Millthorpe School, York, YO23 1WF", startX = 220f, topY = 270f))
        }

        val extA = PhotoManifestExtractor.extractSinglePhotoFromWords(0, "top_half.jpg", 1400, 1800, words = photoAWords)
        val extB = PhotoManifestExtractor.extractSinglePhotoFromWords(1, "bottom_half.jpg", 1400, 1800, words = photoBWords)

        val merged = PhotoManifestExtractor.mergeAndOrderPhotoExtractions(listOf(extA, extB))
        assertEquals(2, merged.stops.size)

        val drop4 = merged.stops[0]
        assertEquals("4", drop4.dropNumber)
        assertEquals("Mr Arthur Pendelton", drop4.name)
        assertEquals("+442079460192", drop4.phone)
        assertEquals("10 Downing Street, SW1A 2AA", drop4.address)
        assertNotNull(drop4.timeWindow)
        assertEquals("10:00", drop4.timeWindow?.startTime)
        assertEquals("11:00", drop4.timeWindow?.endTime)
        assert(drop4.notes.contains("Leave with concierge", ignoreCase = true))

        val drop5 = merged.stops[1]
        assertEquals("5", drop5.dropNumber)
        assertEquals("Mrs Mel Brown", drop5.name)
    }

    @Test
    fun `extractSinglePhotoFromWords separates tightly spaced lines and inline merged columns with OCR typos`() {
        // Tight vertical spacing (~28px with 26px height) + OCR confusions: "Order lD;" and "Phone;" close to center
        val words = buildList {
            addAll(lineWords("1", startX = 120f, topY = 100f))
            addAll(lineWords("Mrs Mel Brown (Order lD; 1041670695875)", startX = 240f, topY = 100f))
            addAll(lineWords("Phone; +447849332714", startX = 1040f, topY = 100f))
            addAll(lineWords("07:30", startX = 110f, topY = 128f))
            addAll(lineWords("Millthorpe School, Nunthorpe Avenue, York, YO23 1WF", startX = 240f, topY = 128f))
            addAll(lineWords("Arrival; 08:24", startX = 1040f, topY = 128f))
            addAll(lineWords("08:30", startX = 110f, topY = 156f))
            addAll(lineWords("Drop-off; Reception desk", startX = 240f, topY = 156f))

            addAll(lineWords("2", startX = 120f, topY = 192f))
            addAll(lineWords("Miss Clarey (0rder ID: 888012)", startX = 240f, topY = 192f))
            addAll(lineWords("Phone: +447917541351", startX = 1040f, topY = 192f))
            addAll(lineWords("09:00", startX = 110f, topY = 220f))
            addAll(lineWords("121 Hempland Lane, York, YO31 1BB", startX = 240f, topY = 220f))
            addAll(lineWords("Arrival: 09:14", startX = 1040f, topY = 220f))
            addAll(lineWords("10:00", startX = 110f, topY = 248f))
            addAll(lineWords("Drop-off; Leave in porch", startX = 240f, topY = 248f))
        }

        val extraction = PhotoManifestExtractor.extractSinglePhotoFromWords(
            photoIndex = 0,
            displayName = "tight_ocr.jpg",
            imageWidth = 1920,
            imageHeight = 1080,
            words = words
        )

        assertEquals(2, extraction.stops.size)
        val first = extraction.stops[0]
        assertEquals("1", first.dropNumber)
        assertEquals("Mrs Mel Brown", first.name)
        assertEquals("1041670695875", first.orderId)
        assertEquals("+447849332714", first.phone)
        assertEquals("Millthorpe School, Nunthorpe Avenue, York, YO23 1WF", first.address)
        assertEquals("07:30", first.timeWindow?.startTime)
        assertEquals("08:30", first.timeWindow?.endTime)
        assert(first.notes.contains("Reception desk", ignoreCase = true))

        val second = extraction.stops[1]
        assertEquals("2", second.dropNumber)
        assertEquals("Miss Clarey", second.name)
        assertEquals("888012", second.orderId)
        assertEquals("+447917541351", second.phone)
        assertEquals("121 Hempland Lane, York, YO31 1BB", second.address)
    }

    @Test
    fun `extractSinglePhotoFromWords separates multi-column summary without Order IDs instead of merging onto one line`() {
        val words = buildList {
            addAll(lineWords("1", startX = 60f, topY = 100f))
            addAll(lineWords("Mrs Mel Brown", startX = 210f, topY = 100f))
            addAll(lineWords("Phone: +447849332714", startX = 1050f, topY = 100f))
            addAll(lineWords("08:00", startX = 50f, topY = 132f))
            addAll(lineWords("Millthorpe School, York, YO23 1WF", startX = 210f, topY = 132f))
            addAll(lineWords("Arrival: 08:20", startX = 1050f, topY = 132f))
            addAll(lineWords("09:00", startX = 50f, topY = 164f))
            addAll(lineWords("Drop-off: Main office", startX = 210f, topY = 164f))

            addAll(lineWords("2", startX = 60f, topY = 230f))
            addAll(lineWords("Mr David Green", startX = 210f, topY = 230f))
            addAll(lineWords("Phone: +447700900101", startX = 1050f, topY = 230f))
            addAll(lineWords("09:30", startX = 50f, topY = 262f))
            addAll(lineWords("22 Gillygate, York, YO31 7EQ", startX = 210f, topY = 262f))
            addAll(lineWords("10:30", startX = 50f, topY = 294f))
        }

        val extraction = PhotoManifestExtractor.extractSinglePhotoFromWords(
            photoIndex = 0,
            displayName = "no_order_id_summary.jpg",
            imageWidth = 1400,
            imageHeight = 900,
            words = words
        )

        val result = PhotoManifestExtractor.mergeAndOrderPhotoExtractions(listOf(extraction))
        assertEquals(2, result.stops.size)
        assertEquals("Mrs Mel Brown", result.stops[0].name)
        assertEquals("Millthorpe School, York, YO23 1WF", result.stops[0].address)
        assertEquals("+447849332714", result.stops[0].phone)
        assertEquals("08:00", result.stops[0].timeWindow?.startTime)
        assertEquals("09:00", result.stops[0].timeWindow?.endTime)
        assertEquals("Mr David Green", result.stops[1].name)
        assertEquals("22 Gillygate, York, YO31 7EQ", result.stops[1].address)
        assertEquals("+447700900101", result.stops[1].phone)
        assert(result.reconstructedText.contains("\n\n"))
        assert(result.reconstructedText.contains("Customer Name: Mrs Mel Brown\n"))
        assert(result.reconstructedText.contains("Customer Name: Mr David Green\n"))
    }

    @Test
    fun `extractSinglePhotoFromWords handles cropped photo starting at left margin without drop column`() {
        val words = buildList {
            addAll(lineWords("Mrs Mel Brown (Order ID: 1041670695875)", startX = 20f, topY = 100f))
            addAll(lineWords("Phone: +447849332714", startX = 950f, topY = 100f))
            addAll(lineWords("Millthorpe School, York, YO23 1WF", startX = 20f, topY = 136f))

            addAll(lineWords("Miss Clarey (Order ID: 888012)", startX = 20f, topY = 200f))
            addAll(lineWords("Phone: +447917541351", startX = 950f, topY = 200f))
            addAll(lineWords("121 Hempland Lane, York, YO31 1BB", startX = 20f, topY = 236f))
        }

        val extraction = PhotoManifestExtractor.extractSinglePhotoFromWords(
            photoIndex = 0,
            displayName = "cropped.jpg",
            imageWidth = 1280,
            imageHeight = 720,
            words = words
        )

        assertEquals(2, extraction.stops.size)
        assertEquals("Mrs Mel Brown", extraction.stops[0].name)
        assertEquals("Millthorpe School, York, YO23 1WF", extraction.stops[0].address)
        assertEquals("Miss Clarey", extraction.stops[1].name)
        assertEquals("121 Hempland Lane, York, YO31 1BB", extraction.stops[1].address)
    }

    @Test
    fun `mergeAndOrderPhotoExtractions stitches unnumbered top orphan onto incomplete last stop of previous photo`() {
        // Cropped Photo 1 ends with a stop missing its booked slot and postcode
        val photo1Words = buildList {
            addAll(lineWords("Mrs Mel Brown (Order ID: 1041670695875)", startX = 20f, topY = 140f))
            addAll(lineWords("10 Downing Street", startX = 20f, topY = 176f))
        }

        // Photo 2 begins with orphan continuation (time window only, no postcode/phone) above next stop
        val photo2Words = buildList {
            addAll(lineWords("11:00", startX = 10f, topY = 40f))
            addAll(lineWords("12:00", startX = 10f, topY = 72f))
            addAll(lineWords("Drop-off: Leave at reception", startX = 140f, topY = 40f))

            addAll(lineWords("Miss Clarey (Order ID: 888012)", startX = 140f, topY = 180f))
            addAll(lineWords("121 Hempland Lane, York, YO31 1BB", startX = 140f, topY = 216f))
        }

        val ext1 = PhotoManifestExtractor.extractSinglePhotoFromWords(0, "crop1.jpg", 1280, 960, words = photo1Words)
        val ext2 = PhotoManifestExtractor.extractSinglePhotoFromWords(1, "crop2.jpg", 1280, 960, words = photo2Words)

        val merged = PhotoManifestExtractor.mergeAndOrderPhotoExtractions(listOf(ext1, ext2))
        assertEquals(2, merged.stops.size)
        val first = merged.stops[0]
        assertEquals("Mrs Mel Brown", first.name)
        assertNotNull(first.timeWindow)
        assertEquals("11:00", first.timeWindow?.startTime)
        assertEquals("12:00", first.timeWindow?.endTime)
    }
}
