package com.deadshot.ai.core.media

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import java.io.File
import java.io.IOException

data class CreatorAacEncodeResult(
    val file: File,
    val codecName: String,
    val sampleRate: Int,
    val channels: Int,
    val inputFrames: Long,
    val durationMillis: Long,
    val bitrate: Int
)

/** Encodes a mixed PCM16 WAV stem into an AAC-LC audio-only MP4 stream. */
class AndroidCreatorAacEncoder {
    fun encodePcmWav(inputWav: File, destination: File): CreatorAacEncodeResult {
        val output = destination.canonicalFile
        val parent = output.parentFile ?: throw IOException("Invalid AAC output path.")
        if (!parent.exists() && !parent.mkdirs()) throw IOException("Could not create AAC output directory.")

        CreatorPcmWavReader(inputWav).use { reader ->
            val pcm = reader.format
            require(pcm.bitsPerSample == 16 && pcm.channels in 1..2) {
                "AAC input must be 16-bit mono or stereo PCM."
            }
            val frames = pcm.frameCount
            require(frames > 0L) { "AAC input WAV contains no samples." }

            val codecInfo = selectAacEncoder()
            val bitrate = if (pcm.channels == 1) MONO_BITRATE else STEREO_BITRATE
            val temp = File.createTempFile(".${output.name}.", ".part", parent)
            var codec: MediaCodec? = null
            var muxer: MediaMuxer? = null
            var codecStarted = false
            var muxerStarted = false
            var audioTrackIndex = -1
            val info = MediaCodec.BufferInfo()

            try {
                val activeCodec = MediaCodec.createByCodecName(codecInfo.name)
                codec = activeCodec
                val activeMuxer = MediaMuxer(temp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                muxer = activeMuxer
                val format = MediaFormat.createAudioFormat(
                    MediaFormat.MIMETYPE_AUDIO_AAC, pcm.sampleRate, pcm.channels
                ).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, MAX_INPUT_BYTES)
                }
                activeCodec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                activeCodec.start()
                codecStarted = true

                fun drain(timeoutUs: Long): Boolean {
                    while (true) {
                        val outputIndex = activeCodec.dequeueOutputBuffer(info, timeoutUs)
                        when {
                            outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> return false
                            outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                check(audioTrackIndex < 0) { "AAC encoder changed output format more than once." }
                                audioTrackIndex = activeMuxer.addTrack(activeCodec.outputFormat)
                                activeMuxer.start()
                                muxerStarted = true
                            }
                            outputIndex == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> Unit
                            outputIndex >= 0 -> {
                                val buffer = activeCodec.getOutputBuffer(outputIndex)
                                if (info.size > 0) {
                                    check(muxerStarted && audioTrackIndex >= 0) {
                                        "AAC encoder produced data before its output format was ready."
                                    }
                                    require(buffer != null) { "AAC encoder returned an empty output buffer." }
                                    buffer.position(info.offset)
                                    buffer.limit(info.offset + info.size)
                                    activeMuxer.writeSampleData(audioTrackIndex, buffer, info)
                                }
                                val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                                activeCodec.releaseOutputBuffer(outputIndex, false)
                                if (eos) return true
                            }
                        }
                    }
                }

                var framePosition = 0L
                while (framePosition < frames) {
                    val startedAt = SystemClock.elapsedRealtime()
                    var inputIndex = activeCodec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    while (inputIndex < 0) {
                        drain(CODEC_TIMEOUT_US)
                        if (SystemClock.elapsedRealtime() - startedAt > INPUT_TIMEOUT_MS) {
                            throw IOException("Timed out waiting for an AAC encoder input buffer.")
                        }
                        inputIndex = activeCodec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    }

                    val input = activeCodec.getInputBuffer(inputIndex)
                        ?: throw IOException("AAC encoder input buffer is unavailable.")
                    input.clear()
                    val framesAvailable = input.remaining() / pcm.bytesPerFrame
                    require(framesAvailable > 0) { "AAC encoder input buffer cannot fit one PCM frame." }
                    val framesToSend = minOf(framesAvailable.toLong(), frames - framePosition).toInt()
                    val bytes = reader.readRawFrames(framePosition, framesToSend)
                    require(bytes.isNotEmpty()) { "PCM reader ended before its declared WAV duration." }
                    input.put(bytes)
                    val ptsUs = framePosition * 1_000_000L / pcm.sampleRate
                    activeCodec.queueInputBuffer(inputIndex, 0, bytes.size, ptsUs, 0)
                    framePosition += framesToSend
                    drain(0L)
                }

                val eosStarted = SystemClock.elapsedRealtime()
                var eosQueued = false
                while (!eosQueued) {
                    val inputIndex = activeCodec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inputIndex >= 0) {
                        activeCodec.queueInputBuffer(
                            inputIndex, 0, 0,
                            frames * 1_000_000L / pcm.sampleRate,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM
                        )
                        eosQueued = true
                    } else {
                        drain(CODEC_TIMEOUT_US)
                    }
                    if (SystemClock.elapsedRealtime() - eosStarted > EOS_TIMEOUT_MS) {
                        throw IOException("Timed out while closing the AAC encoder input stream.")
                    }
                }

                var outputEos = false
                while (!outputEos) {
                    outputEos = drain(CODEC_TIMEOUT_US)
                    if (SystemClock.elapsedRealtime() - eosStarted > EOS_TIMEOUT_MS) {
                        throw IOException("Timed out while draining the final AAC frames.")
                    }
                }

                check(muxerStarted && audioTrackIndex >= 0) {
                    "AAC encoder did not expose a valid audio output format."
                }
                activeCodec.stop()
                codecStarted = false
                activeCodec.release()
                codec = null
                activeMuxer.stop()
                muxerStarted = false
                activeMuxer.release()
                muxer = null

                require(temp.isFile && temp.length() > MIN_VALID_MP4_BYTES) {
                    "AAC encoder did not produce a valid non-empty audio MP4."
                }
                try {
                    java.nio.file.Files.move(
                        temp.toPath(), output.toPath(),
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING
                    )
                } catch (_: Exception) {
                    java.nio.file.Files.move(
                        temp.toPath(), output.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING
                    )
                }
                return CreatorAacEncodeResult(
                    output, codecInfo.name, pcm.sampleRate, pcm.channels, frames,
                    frames * 1_000L / pcm.sampleRate, bitrate
                )
            } catch (error: Exception) {
                temp.delete()
                throw error
            } finally {
                if (codecStarted) runCatching { codec?.stop() }
                runCatching { codec?.release() }
                if (muxerStarted) runCatching { muxer?.stop() }
                runCatching { muxer?.release() }
                if (temp.exists()) temp.delete()
            }
        }
    }

    private fun selectAacEncoder(): MediaCodecInfo {
        val candidates = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder && it.supportedTypes.any { type -> type.equals(MediaFormat.MIMETYPE_AUDIO_AAC, true) } }
        return candidates.sortedByDescending { info ->
            if (android.os.Build.VERSION.SDK_INT >= 29 && info.isHardwareAccelerated) 1 else 0
        }.firstOrNull() ?: throw IOException("No Android AAC encoder is available on this device.")
    }

    private companion object {
        const val MONO_BITRATE = 96_000
        const val STEREO_BITRATE = 160_000
        const val MAX_INPUT_BYTES = 64 * 1024
        const val CODEC_TIMEOUT_US = 10_000L
        const val INPUT_TIMEOUT_MS = 30_000L
        const val EOS_TIMEOUT_MS = 60_000L
        const val MIN_VALID_MP4_BYTES = 256L
    }
}
