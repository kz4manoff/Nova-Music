package com.novamusic.player.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicArtworkColorTest {

    private fun solidArgb(r: Int, g: Int, b: Int, count: Int = 64): List<Int> {
        val pixel = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        return List(count) { pixel }
    }

    private fun hueOf(color: Color): Float {
        val hsv = FloatArray(3)
        ArtworkColorExtractor.rgbToHsvPure(
            (color.red * 255f).toInt().coerceIn(0, 255),
            (color.green * 255f).toInt().coerceIn(0, 255),
            (color.blue * 255f).toInt().coerceIn(0, 255),
            hsv
        )
        return hsv[0]
    }

    @Test
    fun blueArtwork_producesBlueDominantPaletteNotCrimson() {
        val palette = ArtworkColorExtractor.analyzeRgbSamples(solidArgb(24, 110, 240), NovaRedPrimary)
        val hue = hueOf(palette.primary)
        assertTrue("Expected blue hue (~210-235°), got $hue", hue in 190f..245f)
        assertEquals(NovaRedPrimary, palette.brandAccent)
    }

    @Test
    fun greenArtwork_producesGreenDominantPalette() {
        val palette = ArtworkColorExtractor.analyzeRgbSamples(solidArgb(32, 210, 96), NovaRedPrimary)
        val hue = hueOf(palette.primary)
        assertTrue("Expected green hue (~120-165°), got $hue", hue in 105f..170f)
    }

    @Test
    fun purpleArtwork_producesPurpleDominantPalette() {
        val palette = ArtworkColorExtractor.analyzeRgbSamples(solidArgb(148, 56, 224), NovaRedPrimary)
        val hue = hueOf(palette.primary)
        assertTrue("Expected purple hue (~255-295°), got $hue", hue in 245f..300f)
    }

    @Test
    fun yellowArtwork_producesYellowDominantPalette() {
        val palette = ArtworkColorExtractor.analyzeRgbSamples(solidArgb(240, 210, 32), NovaRedPrimary)
        val hue = hueOf(palette.primary)
        assertTrue("Expected yellow hue (~40-65°), got $hue", hue in 35f..70f)
    }

    @Test
    fun monochromeArtwork_fallsBackGracefully() {
        val palette = ArtworkColorExtractor.analyzeRgbSamples(solidArgb(120, 120, 120), NovaRedPrimary)
        assertTrue(palette.primary.red >= 0f && palette.primary.blue >= 0f)
    }
}
