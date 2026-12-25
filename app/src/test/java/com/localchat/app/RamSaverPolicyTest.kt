package com.localchat.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RamSaverPolicyTest {
    @Test
    fun imageDimensionIsClampedToSupportedChoices() {
        assertEquals(256, RamSaverPolicy.normalizeImageDimension(100))
        assertEquals(512, RamSaverPolicy.normalizeImageDimension(500))
        assertEquals(1024, RamSaverPolicy.normalizeImageDimension(4000))
        assertFalse(RamSaverPolicy.isSupportedImageDimension(500))
        assertTrue(RamSaverPolicy.isSupportedImageDimension(512))
    }

    @Test
    fun jpegQualityAndPhotoCountStayWithinSafeRanges() {
        assertEquals(35, RamSaverPolicy.normalizeJpegQuality(0))
        assertEquals(80, RamSaverPolicy.normalizeJpegQuality(80))
        assertEquals(95, RamSaverPolicy.normalizeJpegQuality(100))
        assertEquals(1, RamSaverPolicy.normalizeMaxImages(0))
        assertEquals(4, RamSaverPolicy.normalizeMaxImages(9))
    }

    @Test
    fun contextLimitUsesRecentTurnsAndZeroMeansAll() {
        val turns = (1..25).toList()
        assertEquals(listOf(21, 22, 23, 24, 25),
            RamSaverPolicy.context(turns, 5))
        assertEquals(turns, RamSaverPolicy.context(turns, 0))
        assertEquals(turns.takeLast(RamSaverPolicy.DEFAULT_CONTEXT_TURNS),
            RamSaverPolicy.context(turns, -5))
        assertEquals(turns.takeLast(50), RamSaverPolicy.context(turns, 500))
    }

    @Test
    fun defaultAndLegacyImageSettingsAreExplicit() {
        assertEquals(1024, RamSaverPolicy.DEFAULT_IMAGE_MAX_DIMENSION)
        assertEquals(80, RamSaverPolicy.DEFAULT_JPEG_QUALITY)
        assertEquals(4, RamSaverPolicy.DEFAULT_MAX_IMAGES)
        assertEquals(10, RamSaverPolicy.DEFAULT_CONTEXT_TURNS)
    }
}
