package com.example

import com.example.services.MediaService
import com.example.services.SemanticVersion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateServiceTest {

    @Test
    fun `normalizeTag strips leading v or V`() {
        assertEquals("1.1.0", SemanticVersion.normalizeTag("v1.1.0"))
        assertEquals("2.0.3", SemanticVersion.normalizeTag("V2.0.3"))
        assertEquals("1.5.2", SemanticVersion.normalizeTag(" 1.5.2 "))
    }

    @Test
    fun `semantic comparison handles multi-digit versions accurately`() {
        val v120 = SemanticVersion.parse("v1.2.0")
        val v1100 = SemanticVersion.parse("V1.10.0")
        val v121 = SemanticVersion.parse("1.2.1")

        assertTrue(v1100 > v120)
        assertTrue(v121 > v120)
        assertEquals(SemanticVersion.parse("v1.1.0"), SemanticVersion.parse("1.1.0"))
    }

    @Test
    fun `mediaService generates both audio and video formats`() {
        val service = MediaService()
        val formats = service.generateFormatsForDuration(240)
        assertTrue(formats.any { it.label == "MP3 70K" })
        assertTrue(formats.any { it.label == "MP3 320K" })
        assertTrue(formats.any { it.label == "M4A 128K" })
        assertTrue(formats.any { it.label == "720p HD MP4" })
        assertTrue(formats.any { it.label == "1080p Full HD MP4" })
    }
}
