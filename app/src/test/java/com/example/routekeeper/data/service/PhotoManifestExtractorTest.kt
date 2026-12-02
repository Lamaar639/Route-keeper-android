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
}
