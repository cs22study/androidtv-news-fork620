package io.github.anenasa.news

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VodPlaybackHelperTest {

    @Test
    fun `VOD speeds contain exact 7 options with default 1x`() {
        assertEquals(
            listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f),
            VodPlaybackHelper.VOD_SPEEDS
        )
        assertEquals(1.0f, VodPlaybackHelper.DEFAULT_VOD_SPEED, 0.001f)
        assertEquals("1x", VodPlaybackHelper.formatSpeedLabel(1.0f))
        assertEquals("0.75x", VodPlaybackHelper.formatSpeedLabel(0.75f))
        assertEquals("2x", VodPlaybackHelper.formatSpeedLabel(2.0f))
    }

    @Test
    fun `nextSpeed cycles through all 7 speeds cleanly`() {
        var speed = VodPlaybackHelper.DEFAULT_VOD_SPEED
        val visited = mutableListOf<Float>()
        repeat(7) {
            speed = VodPlaybackHelper.nextSpeed(speed)
            visited.add(speed)
        }
        assertEquals(listOf(1.25f, 1.5f, 1.75f, 2.0f, 0.5f, 0.75f, 1.0f), visited)
    }

    @Test
    fun `computeSeekTarget clamps between 0 and duration`() {
        assertEquals(45_000L, VodPlaybackHelper.computeSeekTarget(30_000L, 15_000L, 120_000L))
        assertEquals(15_000L, VodPlaybackHelper.computeSeekTarget(30_000L, -15_000L, 120_000L))
        assertEquals(0L, VodPlaybackHelper.computeSeekTarget(5_000L, -15_000L, 120_000L))
        assertEquals(120_000L, VodPlaybackHelper.computeSeekTarget(110_000L, 15_000L, 120_000L))
    }

    @Test
    fun `shouldResumeVod validates resume window properly`() {
        assertFalse(VodPlaybackHelper.shouldResumeVod(2_000L, 120_000L))
        assertTrue(VodPlaybackHelper.shouldResumeVod(45_000L, 120_000L))
        assertFalse(VodPlaybackHelper.shouldResumeVod(115_000L, 120_000L))
        assertFalse(VodPlaybackHelper.shouldResumeVod(6_000L, 10_000L))
    }

    @Test
    fun `formatTimeMs and computeProgressPermille format accurately`() {
        assertEquals("00:00", VodPlaybackHelper.formatTimeMs(0L))
        assertEquals("02:05", VodPlaybackHelper.formatTimeMs(125_000L))
        assertEquals("1:01:05", VodPlaybackHelper.formatTimeMs(3_665_000L))
        assertEquals(500, VodPlaybackHelper.computeProgressPermille(60_000L, 120_000L))
    }

    @Test
    fun `isYouTubeUrl recognizes valid YouTube hosts and rejects others`() {
        assertTrue(YouTubeSearcher.isYouTubeUrl("https://www.youtube.com/watch?v=abc123"))
        assertTrue(YouTubeSearcher.isYouTubeUrl("https://youtu.be/abc123"))
        assertTrue(YouTubeSearcher.isYouTubeUrl("https://m.youtube.com/@PTSTaiwan/live"))
        assertFalse(YouTubeSearcher.isYouTubeUrl("https://example.com/live.m3u8"))
        assertFalse(YouTubeSearcher.isYouTubeUrl("javascript:alert(1)"))
    }
}
