package dev.openhands.mobile

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * T12: modern CSS space-separated colour syntax with a slash alpha, e.g. `rgb(0 0 0 / 50%)`.
 *
 * The correct behaviour is that the alpha is read as 0.5 and the colour is flattened onto the
 * fallback, so a half-transparent black over white is mid grey. These tests assert that correct
 * behaviour; they fail while `numbers()` reads the `50` of `50%` as a fourth channel and
 * `resolve()` clamps it to 1.0 (opaque).
 */
class SurfacePaletteAlphaAuditTest {

    private val white = Rgb(255, 255, 255)
    private val black = Rgb(0, 0, 0)

    @Test
    fun spaceSeparatedSlashAlphaIsHalfTransparent() {
        // 50% black over white is mid grey, not solid black.
        assertEquals(
            "rgb(0 0 0 / 50%) must blend 50% onto the fallback, not read as opaque black",
            0xFF808080.toInt(),
            SurfacePalette.resolve("rgb(0 0 0 / 50%)", white).toArgb(),
        )
    }

    @Test
    fun spaceSeparatedSlashAlphaOnWhiteOverBlack() {
        // 50% white over black is mid grey too.
        assertEquals(
            "rgb(255 255 255 / 50%) must blend 50% onto the fallback",
            0xFF808080.toInt(),
            SurfacePalette.resolve("rgb(255 255 255 / 50%)", black).toArgb(),
        )
    }

    @Test
    fun spaceSeparatedSlashAlphaZeroIsTheFallback() {
        // 0% alpha means the surface is fully transparent, so the fallback shows through.
        assertEquals(
            "rgb(0 0 0 / 0%) must resolve to the fallback",
            white.toArgb(),
            SurfacePalette.resolve("rgb(0 0 0 / 0%)", white).toArgb(),
        )
    }
}
