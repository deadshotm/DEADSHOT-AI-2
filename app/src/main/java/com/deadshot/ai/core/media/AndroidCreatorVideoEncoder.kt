package com.deadshot.ai.core.media

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

data class CreatorVideoEncodeResult(
    val file: File,
    val codecName: String,
    val width: Int,
    val height: Int,
    val frameCount: Long,
    val durationMillis: Long,
    val videoBitrate: Int
)

/**
 * Deterministic ARGB-to-YUV420 conversion for ByteBuffer-input AVC encoders.
 * The encoder chooses either planar I420 or semiplanar NV12 based on advertised support.
 */
object CreatorYuv420Converter {
    const val FORMAT_PLANAR = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar
    const val FORMAT_SEMIPLANAR = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar

    fun convert(
        argb: IntArray,
        width: Int,
        height: Int,
        colorFormat: Int
    ): ByteArray {
        val output = ByteArray(width * height + width * height / 2)
        convertInto(argb, width, height, colorFormat, output)
        return output
    }

    fun convertInto(
        argb: IntArray,
        width: Int,
        height: Int,
        colorFormat: Int,
        output: ByteArray
    ) {
        require(width > 0 && height > 0 && width % 2 == 0 && height % 2 == 0) {
            "YUV420 requires positive even dimensions."
        }
        val pixels = Math.multiplyExact(width, height)
        require(argb.size >= pixels) { "ARGB input does not contain a full frame." }
        require(colorFormat == FORMAT_PLANAR || colorFormat == FORMAT_SEMIPLANAR) {
            "Unsupported YUV420 byte-buffer color format."
        }

        require(output.size >= pixels + pixels / 2) { "YUV420 output buffer is too small." }
        var yIndex = 0
        val chromaSize = pixels / 4
        var uIndex = pixels
        var vIndex = pixels + chromaSize

        for (row in 0 until height step 2) {
            for (column in 0 until width step 2) {
                var redTotal = 0
                var greenTotal = 0
                var blueTotal = 0
                for (dy in 0..1) {
                    val rowOffset = (row + dy) * width
                    for (dx in 0..1) {
                        val color = argb[rowOffset + column + dx]
                        val red = (color shr 16) and 0xff
                        val green = (color shr 8) and 0xff
                        val blue = color and 0xff
                        output[yIndex++] = clamp(((66 * red + 129 * green + 25 * blue + 128) shr 8) + 16).toByte()
                        redTotal += red
                        greenTotal += green
                        blueTotal += blue
                    }
                }
                val red = redTotal / 4
                val green = greenTotal / 4
                val blue = blueTotal / 4
                val u = clamp(((-38 * red - 74 * green + 112 * blue + 128) shr 8) + 128).toByte()
                val v = clamp(((112 * red - 94 * green - 18 * blue + 128) shr 8) + 128).toByte()
                if (colorFormat == FORMAT_PLANAR) {
                    output[uIndex++] = u
                    output[vIndex++] = v
                } else {
                    output[uIndex++] = u
                    output[uIndex++] = v
                }
            }
        }
    }

    private fun clamp(value: Int): Int = value.coerceIn(0, 255)
}

/**
 * Hardware AVC encoder for one rendered frame at a time.
 * This produces a temporary video-only MP4; the final pipeline adds the AAC soundtrack
 * with Android MediaMuxer after both streams have been encoded.
 */
class AndroidCreatorVideoEncoder {
    fun encode(
        project: CreatorTimelineProject,
        destination: File,
        renderer: CreatorTimelineCanvasRenderer,
        trust: CreatorTimelineTrustContext,
        checkActive: () -> Unit = {},
        onFrame: ((Long, Long) -> Unit)? = null
    ): CreatorVideoEncodeResult {
        val canvas = project.canvas
        val width = canvas.width
        val height = canvas.height
        require(width % 2 == 0 && height % 2 == 0) {
            "AVC export requires even canvas dimensions."
        }
        require(width <= 2_560 && height <= 2_560 && min(width, height) <= 1_440) {
            "Video dimensions exceed the 2K output ceiling."
        }
        require(canvas.frameRateNumerator > 0 && canvas.frameRateDenominator > 0) {
            "Project frame rate is invalid."
        }
        val framesPerSecond = (canvas.frameRateNumerator.toDouble() / canvas.frameRateDenominator)
            .toInt().coerceIn(1, 60)
        require(project.durationFrames in 1..MAX_EXPORT_FRAMES) {
            "Project duration is outside the supported export range."
        }

        val codecChoice = selectAvcEncoder()
        val framePixels = Math.multiplyExact(width, height)
        val yuvBytes = Math.multiplyExact(framePixels, 3) / 2
        val bitrate = (width.toLong() * height * framesPerSecond * BITS_PER_PIXEL_FRAME)
            .toLong().coerceIn(MIN_VIDEO_BITRATE.toLong(), MAX_VIDEO_BITRATE.toLong()).toInt()

        val output = destination.canonicalFile
        val parent = output.parentFile ?: throw IOException("Invalid video output path.")
        if (!parent.exists() && !parent.mkdirs()) throw IOException("Could not create video output directory.")
        val temp = File.createTempFile(".${output.name}.", ".part", parent)
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var codecStarted = false
        var muxerStarted = false
        var videoTrackIndex = -1
        var outputEos = false
        val info = MediaCodec.BufferInfo()
        val argb = IntArray(framePixels)
        val yuv = ByteArray(yuvBytes)

        try {
            val activeCodec = MediaCodec.createByCodecName(codecChoice.first.name)
            codec = activeCodec
            val activeMuxer = MediaMuxer(temp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = activeMuxer

            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, codecChoice.second)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, framesPerSecond)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, GOP_SECONDS)
                if (android.os.Build.VERSION.SDK_INT >= 29) setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                if (android.os.Build.VERSION.SDK_INT >= 21) {
                    setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                }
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
                            check(videoTrackIndex < 0) { "AVC encoder changed output format more than once." }
                            videoTrackIndex = activeMuxer.addTrack(activeCodec.outputFormat)
                            activeMuxer.start()
                            muxerStarted = true
                        }
                        outputIndex == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> Unit
                        outputIndex >= 0 -> {
                            val buffer = activeCodec.getOutputBuffer(outputIndex)
                            if (info.size > 0) {
                                check(muxerStarted && videoTrackIndex >= 0) {
                                    "AVC encoder produced data before its output format was ready."
                                }
                                require(buffer != null) { "AVC encoder returned an empty output buffer." }
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                activeMuxer.writeSampleData(videoTrackIndex, buffer, info)
                            }
                            val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            activeCodec.releaseOutputBuffer(outputIndex, false)
                            if (eos) return true
                        }
                    }
                }
            }

            for (frameIndex in 0 until project.durationFrames) {
                checkActive()
                val startedAt = SystemClock.elapsedRealtime()
                var inputIndex = activeCodec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                while (inputIndex < 0) {
                    drain(CODEC_TIMEOUT_US)
                    checkActive()
                    if (SystemClock.elapsedRealtime() - startedAt > INPUT_TIMEOUT_MS) {
                        throw IOException("Timed out waiting for an AVC encoder input buffer.")
                    }
                    inputIndex = activeCodec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                }

                val rendered = renderer.renderFrame(project, frameIndex, trust)
                try {
                    val bitmap = rendered.bitmap
                    require(bitmap.width == width && bitmap.height == height) {
                        "Rendered frame dimensions do not match the project canvas."
                    }
                    bitmap.getPixels(argb, 0, width, 0, 0, width, height)
                    CreatorYuv420Converter.convertInto(
                        argb, width, height, codecChoice.second, yuv
                    )

                    val input = activeCodec.getInputBuffer(inputIndex)
                        ?: throw IOException("AVC encoder input buffer is unavailable.")
                    input.clear()
                    require(input.remaining() >= yuv.size) {
                        "AVC encoder input buffer is smaller than one YUV420 frame."
                    }
                    input.put(yuv)
                    val pts = frameIndex.toDouble() * 1_000_000.0 *
                        canvas.frameRateDenominator / canvas.frameRateNumerator
                    activeCodec.queueInputBuffer(inputIndex, 0, yuv.size, pts.toLong(), 0)
                } finally {
                    rendered.close()
                }

                drain(0L)
                onFrame?.invoke(frameIndex + 1L, project.durationFrames)
            }

            checkActive()
            val eosStartedAt = SystemClock.elapsedRealtime()
            var eosQueued = false
            while (!eosQueued) {
                val inputIndex = activeCodec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                if (inputIndex >= 0) {
                    activeCodec.queueInputBuffer(
                        inputIndex, 0, 0,
                        (project.durationFrames.toDouble() * 1_000_000.0 *
                            canvas.frameRateDenominator / canvas.frameRateNumerator).toLong(),
                        MediaCodec.BUFFER_FLAG_END_OF_STREAM
                    )
                    eosQueued = true
                } else {
                    drain(CODEC_TIMEOUT_US)
                }
                if (SystemClock.elapsedRealtime() - eosStartedAt > EOS_TIMEOUT_MS) {
                    throw IOException("Timed out while closing the AVC encoder input stream.")
                }
            }

            while (!outputEos) {
                checkActive()
                outputEos = drain(CODEC_TIMEOUT_US)
                if (SystemClock.elapsedRealtime() - eosStartedAt > EOS_TIMEOUT_MS) {
                    throw IOException("Timed out while draining the final AVC encoder frames.")
                }
            }
            check(muxerStarted && videoTrackIndex >= 0) {
                "AVC encoder did not expose a valid video output format."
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
                "AVC encoder did not produce a valid non-empty MP4 file."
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

            val duration = (project.durationFrames.toDouble() *
                canvas.frameRateDenominator * 1_000.0 / canvas.frameRateNumerator).toLong()
            return CreatorVideoEncodeResult(
                output, codecChoice.first.name, width, height,
                project.durationFrames, duration, bitrate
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

    private fun selectAvcEncoder(): Pair<MediaCodecInfo, Int> {
        val candidates = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder && it.supportedTypes.any { type -> type.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) } }
        val ranked = candidates.sortedByDescending { info ->
            if (android.os.Build.VERSION.SDK_INT >= 29 && info.isHardwareAccelerated) 1 else 0
        }
        for (info in ranked) {
            val capabilities = runCatching {
                info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
            }.getOrNull() ?: continue
            val formats = capabilities.colorFormats.toSet()
            val selected = when {
                CreatorYuv420Converter.FORMAT_SEMIPLANAR in formats ->
                    CreatorYuv420Converter.FORMAT_SEMIPLANAR
                CreatorYuv420Converter.FORMAT_PLANAR in formats ->
                    CreatorYuv420Converter.FORMAT_PLANAR
                else -> null
            }
            if (selected != null) return info to selected
        }
        throw IOException("No AVC encoder advertises planar or semiplanar YUV420 byte-buffer input.")
    }

    private companion object {
        const val BITS_PER_PIXEL_FRAME = 0.12
        const val MIN_VIDEO_BITRATE = 1_500_000
        const val MAX_VIDEO_BITRATE = 18_000_000
        const val GOP_SECONDS = 2
        const val CODEC_TIMEOUT_US = 10_000L
        const val INPUT_TIMEOUT_MS = 30_000L
        const val EOS_TIMEOUT_MS = 60_000L
        const val MIN_VALID_MP4_BYTES = 1_024L
        const val MAX_EXPORT_FRAMES = 60L * 60L * 60L * 30L
    }
}
