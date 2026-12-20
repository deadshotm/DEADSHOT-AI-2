package com.deadshot.ai.core.media

import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.IOException

data class CreatorVideoFacts(
    val width: Int,
    val height: Int,
    val durationMillis: Long,
    val videoMime: String,
    val audioMime: String,
    val audioSampleRate: Int,
    val audioChannelCount: Int,
    val frameRate: Int
)

fun interface CreatorVideoMediaProbe {
    fun inspect(file: File): CreatorVideoFacts
}

/**
 * Uses Android's demuxer to inspect real MP4 tracks before final packaging.
 * This validates container metadata and codec declarations, not visual quality.
 */
class AndroidCreatorVideoMediaProbe : CreatorVideoMediaProbe {
    override fun inspect(file: File): CreatorVideoFacts {
        require(file.isFile && file.canRead()) { "Video file is missing or unreadable." }
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            var video: MediaFormat? = null
            var audio: MediaFormat? = null
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.stringOrEmpty(MediaFormat.KEY_MIME)
                when {
                    mime.startsWith("video/") && video == null -> video = format
                    mime.startsWith("audio/") && audio == null -> audio = format
                }
            }
            val videoFormat = video ?: throw IOException("MP4 has no readable video track.")
            val audioFormat = audio ?: throw IOException("MP4 has no audio track.")
            val videoMime = videoFormat.stringOrEmpty(MediaFormat.KEY_MIME)
            val audioMime = audioFormat.stringOrEmpty(MediaFormat.KEY_MIME)
            return CreatorVideoFacts(
                width = videoFormat.intOrZero(MediaFormat.KEY_WIDTH),
                height = videoFormat.intOrZero(MediaFormat.KEY_HEIGHT),
                durationMillis = videoFormat.longOrZero(MediaFormat.KEY_DURATION) / 1_000L,
                videoMime = videoMime,
                audioMime = audioMime,
                audioSampleRate = audioFormat.intOrZero(MediaFormat.KEY_SAMPLE_RATE),
                audioChannelCount = audioFormat.intOrZero(MediaFormat.KEY_CHANNEL_COUNT),
                frameRate = videoFormat.intOrZero(MediaFormat.KEY_FRAME_RATE)
            )
        } finally {
            extractor.release()
        }
    }

    private fun MediaFormat.stringOrEmpty(key: String): String =
        runCatching { getString(key).orEmpty() }.getOrDefault("")

    private fun MediaFormat.intOrZero(key: String): Int =
        runCatching { getInteger(key) }.getOrDefault(0)

    private fun MediaFormat.longOrZero(key: String): Long =
        runCatching { getLong(key) }.getOrDefault(0L)
}
