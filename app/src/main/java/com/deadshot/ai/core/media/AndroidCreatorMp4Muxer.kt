package com.deadshot.ai.core.media

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaExtractor
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

data class CreatorMp4MuxResult(
    val file: File,
    val videoMime: String,
    val audioMime: String,
    val videoDurationUs: Long,
    val audioDurationUs: Long
)

/**
 * Combines the already-encoded AVC and AAC tracks into one standard MP4 container.
 * Source tracks are copied; they are not decoded or re-encoded in this stage.
 */
class AndroidCreatorMp4Muxer {
    fun mux(videoOnlyMp4: File, audioOnlyMp4: File, destination: File): CreatorMp4MuxResult {
        require(videoOnlyMp4.isFile && audioOnlyMp4.isFile) {
            "Both an encoded video stream and an encoded audio stream are required."
        }
        val output = destination.canonicalFile
        require(output != videoOnlyMp4.canonicalFile && output != audioOnlyMp4.canonicalFile) {
            "Final MP4 cannot overwrite either encoded source stream."
        }
        val parent = output.parentFile ?: throw IOException("Invalid final MP4 destination.")
        if (!parent.exists() && !parent.mkdirs()) throw IOException("Could not create final MP4 directory.")
        val temporary = File.createTempFile(".${output.name}.", ".part", parent)

        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var started = false
        try {
            videoExtractor.setDataSource(videoOnlyMp4.absolutePath)
            audioExtractor.setDataSource(audioOnlyMp4.absolutePath)

            val videoSourceTrack = findTrack(videoExtractor, true)
                ?: throw IOException("Video-only MP4 has no video track.")
            val audioSourceTrack = findTrack(audioExtractor, false)
                ?: throw IOException("AAC-only MP4 has no audio track.")
            val videoFormat = videoExtractor.getTrackFormat(videoSourceTrack)
            val audioFormat = audioExtractor.getTrackFormat(audioSourceTrack)
            val videoMime = videoFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            val audioMime = audioFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            require(videoMime == MediaFormat.MIMETYPE_VIDEO_AVC) {
                "Video stream must be H.264/AVC; found $videoMime."
            }
            require(audioMime == MediaFormat.MIMETYPE_AUDIO_AAC) {
                "Audio stream must be AAC; found $audioMime."
            }

            muxer = MediaMuxer(temporary.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val finalVideoTrack = muxer.addTrack(videoFormat)
            val finalAudioTrack = muxer.addTrack(audioFormat)
            muxer.start()
            started = true

            copySelectedTrack(videoExtractor, videoSourceTrack, finalVideoTrack, muxer)
            copySelectedTrack(audioExtractor, audioSourceTrack, finalAudioTrack, muxer)

            muxer.stop()
            started = false
            muxer.release()
            muxer = null

            val videoDuration = if (videoFormat.containsKey(MediaFormat.KEY_DURATION)) {
                videoFormat.getLong(MediaFormat.KEY_DURATION)
            } else 0L
            val audioDuration = if (audioFormat.containsKey(MediaFormat.KEY_DURATION)) {
                audioFormat.getLong(MediaFormat.KEY_DURATION)
            } else 0L
            require(temporary.isFile && temporary.length() > MIN_VALID_MP4_BYTES) {
                "MediaMuxer did not produce a valid MP4."
            }

            try {
                java.nio.file.Files.move(
                    temporary.toPath(), output.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: Exception) {
                java.nio.file.Files.move(
                    temporary.toPath(), output.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING
                )
            }
            return CreatorMp4MuxResult(output, videoMime, audioMime, videoDuration, audioDuration)
        } catch (error: Exception) {
            temporary.delete()
            throw error
        } finally {
            if (started) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            videoExtractor.release()
            audioExtractor.release()
            if (temporary.exists()) temporary.delete()
        }
    }

    private fun findTrack(extractor: MediaExtractor, wantVideo: Boolean): Int? {
        for (index in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME).orEmpty()
            if (if (wantVideo) mime.startsWith("video/") else mime.startsWith("audio/")) {
                return index
            }
        }
        return null
    }

    private fun copySelectedTrack(
        extractor: MediaExtractor,
        sourceTrack: Int,
        destinationTrack: Int,
        muxer: MediaMuxer
    ) {
        extractor.selectTrack(sourceTrack)
        val buffer = ByteBuffer.allocateDirect(MAX_SAMPLE_BYTES)
        val info = MediaCodec.BufferInfo()
        while (true) {
            val sampleSize = extractor.sampleSize
            if (sampleSize < 0L) break
            require(sampleSize <= buffer.capacity().toLong()) {
                "An encoded MP4 sample exceeds the safe muxer buffer limit."
            }
            buffer.clear()
            val read = extractor.readSampleData(buffer, 0)
            if (read < 0) break
            info.offset = 0
            info.size = read
            info.presentationTimeUs = extractor.sampleTime
            info.flags = mapExtractorSampleFlagsToCodecBufferFlags(extractor.sampleFlags)
            muxer.writeSampleData(destinationTrack, buffer, info)
            extractor.advance()
        }
        extractor.unselectTrack(sourceTrack)
    }

    private companion object {
        const val MAX_SAMPLE_BYTES = 8 * 1024 * 1024
        const val MIN_VALID_MP4_BYTES = 1_024L
    }
}

/**
 * MediaExtractor and MediaCodec use different flag domains. Translate only the
 * semantically equivalent flags instead of copying integer bits between APIs.
 * Encrypted samples cannot be safely copied by this clear-content MP4 muxer.
 */
internal fun mapExtractorSampleFlagsToCodecBufferFlags(sampleFlags: Int): Int {
    if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED) != 0) {
        throw IOException("Encrypted media samples are not supported by the local MP4 preview muxer.")
    }

    val supportedExtractorFlags =
        MediaExtractor.SAMPLE_FLAG_SYNC or MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME
    val unsupportedFlags = sampleFlags and supportedExtractorFlags.inv()
    if (unsupportedFlags != 0) {
        throw IOException("MP4 sample contains unsupported extractor flags: 0x${unsupportedFlags.toString(16)}.")
    }

    var codecFlags = 0
    if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
        codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_KEY_FRAME
    }
    if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) {
        codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
    }
    return codecFlags
}
