package io.github.anenasa.news

import kotlin.math.abs

/**
 * Pure Kotlin helpers for VOD seek, resume validation, time formatting, and playback speed control.
 */
object VodPlaybackHelper {
    val VOD_SPEEDS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
    const val DEFAULT_VOD_SPEED = 1.0f
    const val SEEK_STEP_MS = 15_000L
    const val RESUME_MIN_MS = 5_000L
    const val RESUME_END_MARGIN_MS = 10_000L

    fun computeSeekTarget(currentMs: Long, deltaMs: Long, durationMs: Long): Long {
        if (durationMs <= 0L) return 0L
        return (currentMs + deltaMs).coerceIn(0L, durationMs)
    }

    fun shouldResumeVod(savedMs: Long, durationMs: Long): Boolean {
        if (durationMs <= RESUME_MIN_MS + RESUME_END_MARGIN_MS) return false
        return savedMs in RESUME_MIN_MS until (durationMs - RESUME_END_MARGIN_MS)
    }

    fun normalizeSpeed(speed: Float): Float {
        return VOD_SPEEDS.minByOrNull { abs(it - speed) } ?: DEFAULT_VOD_SPEED
    }

    fun nextSpeed(currentSpeed: Float): Float {
        val normalized = normalizeSpeed(currentSpeed)
        val idx = VOD_SPEEDS.indexOfFirst { abs(it - normalized) < 0.01f }
        return if (idx == -1) DEFAULT_VOD_SPEED else VOD_SPEEDS[(idx + 1) % VOD_SPEEDS.size]
    }

    fun formatSpeedLabel(speed: Float): String {
        return when {
            abs(speed - 0.5f) < 0.01f -> "0.5x"
            abs(speed - 0.75f) < 0.01f -> "0.75x"
            abs(speed - 1.0f) < 0.01f -> "1x"
            abs(speed - 1.25f) < 0.01f -> "1.25x"
            abs(speed - 1.5f) < 0.01f -> "1.5x"
            abs(speed - 1.75f) < 0.01f -> "1.75x"
            abs(speed - 2.0f) < 0.01f -> "2x"
            else -> "${speed}x"
        }
    }

    fun formatTimeMs(ms: Long): String {
        val safeSec = (ms.coerceAtLeast(0L)) / 1000L
        val hours = safeSec / 3600L
        val minutes = (safeSec % 3600L) / 60L
        val seconds = safeSec % 60L
        return if (hours > 0L) {
            String.format("%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format("%02d:%02d", minutes, seconds)
        }
    }

    fun computeProgressPermille(positionMs: Long, durationMs: Long): Int {
        if (durationMs <= 0L) return 0
        return ((positionMs.coerceIn(0L, durationMs) * 1000L) / durationMs).toInt()
    }
}
