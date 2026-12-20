package com.deadshot.ai.core.media

import java.io.RandomAccessFile
import kotlin.math.sqrt

data class CreatorPcmAudioAnalysis(
    val sampleRate: Int,
    val channels: Int,
    val frameCount: Long,
    val durationMillis: Long,
    val samplePeak: Float,
    val rms: Float,
    val clippedSampleCount: Long,
    val silentFrameCount: Long
) {
    val peakDbfs: Float get() = if (samplePeak <= 0f) Float.NEGATIVE_INFINITY else (20.0 * kotlin.math.log10(samplePeak.toDouble())).toFloat()
    val rmsDbfs: Float get() = if (rms <= 0f) Float.NEGATIVE_INFINITY else (20.0 * kotlin.math.log10(rms.toDouble())).toFloat()
}

/** Streaming deterministic PCM sample analyser; reports sample peak/RMS, clipping and digital silence only. */
class CreatorPcmAudioAnalyzer {
    fun analyze(file: java.io.File, checkActive: () -> Unit = {}): CreatorPcmAudioAnalysis {
        val reader = CreatorPcmWavReader(file)
        try {
            val format = reader.format
            val buffer = ByteArray(32 * 1024)
            var bytesRead = 0L
            var sumSquares = 0.0
            var samples = 0L
            var peak = 0f
            var clipped = 0L
            var silentFrames = 0L
            RandomAccessFile(reader.file, "r").use { input ->
                input.seek(format.dataOffset)
                while (bytesRead < format.dataBytes) {
                    checkActive()
                    val count = minOf(buffer.size.toLong(), format.dataBytes - bytesRead).toInt()
                    input.readFully(buffer, 0, count)
                    var frame = 0
                    while (frame < count) {
                        var framePeak = 0f
                        repeat(format.channels) { channel ->
                            val offset = frame + channel * 2
                            val sample = ((buffer[offset + 1].toInt() shl 8) or (buffer[offset].toInt() and 0xff)).toShort().toInt()
                            val normalized = sample / 32768f
                            val magnitude = kotlin.math.abs(normalized)
                            peak = maxOf(peak, magnitude)
                            framePeak = maxOf(framePeak, magnitude)
                            if (sample == Short.MIN_VALUE.toInt() || sample == Short.MAX_VALUE.toInt()) clipped += 1L
                            sumSquares += normalized.toDouble() * normalized.toDouble()
                            samples += 1L
                        }
                        if (framePeak <= SILENCE_THRESHOLD) silentFrames += 1L
                        frame += format.bytesPerFrame
                    }
                    bytesRead += count
                }
            }
            return CreatorPcmAudioAnalysis(
                format.sampleRate, format.channels, format.frameCount,
                format.frameCount * 1_000L / format.sampleRate, peak,
                if (samples == 0L) 0f else sqrt(sumSquares / samples).toFloat(),
                clipped, silentFrames
            )
        } finally { reader.close() }
    }

    private companion object { const val SILENCE_THRESHOLD = 0.0005f }
}
