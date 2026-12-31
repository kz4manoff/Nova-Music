package com.novamusic.player.audio

import com.novamusic.player.data.model.LyricsSyncPrecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsEnhancedSyncTest {

    @Test
    fun parseRawText_supportsClassicLrcBackwardCompatibly() {
        val raw = """
            [00:10.00]First line here
            [00:15.50]Second line here
        """.trimIndent()

        val lines = LyricsParser.parseRawText(raw)
        assertEquals(2, lines.size)
        assertEquals(10_000L, lines[0].timestampMs)
        assertEquals(15_500L, lines[0].endTimestampMs)
        assertEquals("First line here", lines[0].text)
        assertTrue(lines[0].words.isEmpty())
        assertEquals(LyricsSyncPrecision.LINE, LyricsParser.detectSyncPrecision(lines))
    }

    @Test
    fun parseRawText_parsesEnhancedLrcWordTimestamps() {
        val raw = "[00:12.00]<00:12.00>Hello <00:12.50>nova <00:13.20>world <00:14.00>"
        val lines = LyricsParser.parseRawText(raw)
        assertEquals(1, lines.size)
        val line = lines[0]
        assertEquals("Hello nova world", line.text)
        assertEquals(3, line.words.size)
        assertEquals(12_000L, line.words[0].timestampMs)
        assertEquals(12_500L, line.words[0].endTimestampMs)
        assertFalse(line.words[0].isEstimated)
        assertEquals(14_000L, line.words[2].endTimestampMs)
        assertEquals(LyricsSyncPrecision.WORD_EXACT, LyricsParser.detectSyncPrecision(lines))

        assertEquals(0, LyricsParser.findActiveWordIndex(line, 12_100L))
        assertEquals(1, LyricsParser.findActiveWordIndex(line, 12_600L))
        assertEquals(2, LyricsParser.findActiveWordIndex(line, 13_300L))
    }

    @Test
    fun buildEstimatedWordTimings_marksEstimatedAndPreservesExactWords() {
        val lineSynced = LyricsParser.parseRawText(
            """
            [00:00.00]Short words test
            [00:06.00]Next line starts
            """.trimIndent()
        )
        val estimated = LyricsParser.buildEstimatedWordTimings(lineSynced, trackDurationMs = 12_000L)
        assertEquals(LyricsSyncPrecision.WORD_ESTIMATED, LyricsParser.detectSyncPrecision(estimated))
        assertTrue(estimated[0].words.all { it.isEstimated })
        assertEquals(3, estimated[0].words.size)

        val exact = LyricsParser.parseRawText("[00:00.00]<00:00.10>Exact <00:00.90>word")
        val after = LyricsParser.buildEstimatedWordTimings(exact, trackDurationMs = 5_000L)
        assertEquals(LyricsSyncPrecision.WORD_EXACT, LyricsParser.detectSyncPrecision(after))
        assertFalse(after[0].words[0].isEstimated)
    }

    @Test
    fun translationService_helpersWorkDeterministically() {
        val k1 = LyricsTranslationService.buildCacheKey("track1", LyricsLanguage.AR, listOf("Hello", "World"))
        val k2 = LyricsTranslationService.buildCacheKey("track1", LyricsLanguage.AR, listOf("Hello", "World"))
        val k3 = LyricsTranslationService.buildCacheKey("track1", LyricsLanguage.FR, listOf("Hello", "World"))
        assertEquals(k1, k2)
        assertTrue(k1 != k3)
        assertTrue(LyricsTranslationService.isRtlLanguage("ar"))
        assertFalse(LyricsTranslationService.isRtlLanguage("en"))
        assertEquals("It's & cool", LyricsTranslationService.decodeHtmlEntities("It&#39;s &amp; cool"))
        val parsed = LyricsTranslationService.parseMyMemoryResponse(
            """{"responseStatus":200,"responseData":{"translatedText":"مرحبا"}}"""
        )
        assertEquals("مرحبا", parsed)
    }

    @Test
    fun videoArtworkStore_validatesHttpsContentAndBlocksYouTube() {
        assertTrue(VideoArtworkStore.isValidVideoArtworkUrl("https://cdn.example.com/loop.mp4"))
        assertTrue(VideoArtworkStore.isValidVideoArtworkUrl("content://com.example.provider/video/42"))
        assertFalse(VideoArtworkStore.isValidVideoArtworkUrl("http://insecure.example.com/loop.mp4"))
        assertFalse(VideoArtworkStore.isValidVideoArtworkUrl("https://www.youtube.com/watch?v=abc123"))
        assertFalse(VideoArtworkStore.isValidVideoArtworkUrl("https://youtu.be/abc123"))
        assertFalse(VideoArtworkStore.isValidVideoArtworkUrl(""))
        assertNull(VideoArtworkStore.resolveValidUrl("https://youtube.com/embed/123", null))
    }
}
