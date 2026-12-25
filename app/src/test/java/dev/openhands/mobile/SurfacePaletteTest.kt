package dev.openhands.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SurfacePaletteTest {

    @Test
    fun parsesRgb() {
        assertEquals(0xFF181818.toInt(), SurfacePalette.parse("rgb(24, 24, 24)")?.toArgb())
        assertEquals(
            0xFF181818.toInt(),
            SurfacePalette.resolve("rgb(24, 24, 24)", Rgb(255, 255, 255)).toArgb(),
        )
    }

    @Test
    fun parsesRgbaWithAlpha() {
        assertEquals(0xFFFFFFFF.toInt(), SurfacePalette.parse("rgba(255, 255, 255, 0.5)")?.toArgb())
        assertEquals(
            0xFF808080.toInt(),
            SurfacePalette.resolve("rgba(255, 255, 255, 0.5)", Rgb(0, 0, 0)).toArgb(),
        )
    }

    @Test
    fun parsesHex() {
        assertEquals(0xFF181818.toInt(), SurfacePalette.parse("#181818")?.toArgb())
        assertEquals(0xFFFFFFFF.toInt(), SurfacePalette.parse("#fff")?.toArgb())
        assertEquals(0xFF123456.toInt(), SurfacePalette.parse("#123456")?.toArgb())
    }

    @Test
    fun treatsTransparentAsTheFallback() {
        val fallback = Rgb(255, 255, 255)
        assertEquals(fallback.toArgb(), SurfacePalette.resolve("transparent", fallback).toArgb())
    }

    @Test
    fun rejectsInvalidValues() {
        assertNull(SurfacePalette.parse(null))
        assertNull(SurfacePalette.parse(""))
        assertNull(SurfacePalette.parse("not-a-colour"))
        assertNull(SurfacePalette.parse("rgb(1, 2)"))
        assertNull(SurfacePalette.parse("#12345"))
        assertNull(SurfacePalette.parse("rgb(a, b, c)"))
    }

    @Test
    fun resolvesTransparencyOntoTheFallback() {
        val fallback = Rgb(255, 255, 255)
        assertEquals(fallback.toArgb(), SurfacePalette.resolve("rgba(0, 0, 0, 0)", fallback).toArgb())
        assertEquals(fallback.toArgb(), SurfacePalette.resolve("nonsense", fallback).toArgb())
        assertEquals(0xFF808080.toInt(), SurfacePalette.resolve("rgba(0, 0, 0, 0.5)", fallback).toArgb())
        assertEquals(0xFF181818.toInt(), SurfacePalette.resolve("#181818", fallback).toArgb())
    }

    @Test
    fun luminanceMatchesTheKnownExtremes() {
        assertEquals(0.0, SurfacePalette.luminance(Rgb(0, 0, 0)), 0.0001)
        assertEquals(1.0, SurfacePalette.luminance(Rgb(255, 255, 255)), 0.0001)
    }

    @Test
    fun contrastOfBlackOnWhiteIsTwentyOne() {
        assertEquals(21.0, SurfacePalette.contrast(Rgb(0, 0, 0), Rgb(255, 255, 255)), 0.01)
    }

    @Test
    fun picksWhiteTextOnADarkSurface() {
        assertEquals(SurfacePalette.LIGHT_TEXT.toArgb(), SurfacePalette.textColorFor(Rgb(24, 24, 24)).toArgb())
    }

    @Test
    fun picksBlackTextOnALightSurface() {
        assertEquals(SurfacePalette.DARK_TEXT.toArgb(), SurfacePalette.textColorFor(Rgb(245, 245, 245)).toArgb())
    }

    @Test
    fun textAlwaysClearsFourPointFiveToOne() {
        // The worst case is the luminance where white and black are equally readable (0.1791).
        for (value in 0..255) {
            val surface = Rgb(value, value, value)
            val text = SurfacePalette.textColorFor(surface)
            val ratio = SurfacePalette.contrast(surface, text)
            assertTrue("grey $value only reached $ratio", ratio >= 4.5)
        }
    }

    @Test
    fun separationShiftKeepsTheContrastFloor() {
        for (value in 0..255) {
            val surface = Rgb(value, value, value)
            val text = SurfacePalette.textColorFor(surface)
            val header = SurfacePalette.shiftForSeparation(surface, text)
            val ratio = SurfacePalette.contrast(header, text)
            assertTrue("grey $value shifted to ${header.r} only reached $ratio", ratio >= 4.5)
        }
    }

    @Test
    fun separationShiftMovesAwayFromTheTextColour() {
        val dark = SurfacePalette.shiftForSeparation(Rgb(24, 24, 24), SurfacePalette.LIGHT_TEXT)
        assertTrue("dark surface should get darker, got ${dark.r}", dark.r <= 24)

        val light = SurfacePalette.shiftForSeparation(Rgb(245, 245, 245), SurfacePalette.DARK_TEXT)
        assertTrue("light surface should get lighter, got ${light.r}", light.r >= 245)
    }
}
