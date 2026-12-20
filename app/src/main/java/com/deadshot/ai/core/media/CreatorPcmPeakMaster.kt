package com.deadshot.ai.core.media

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

data class CreatorPcmMasteringResult(
    val output: File,
    val peakBefore: Float,
    val peakAfter: Float,
    val appliedGain: Float,
    val sampleFrames: Long
)

/**
 * Two-pass, bounded-memory PCM peak stage for offline preview mastering.
 * It never changes duration/sample rate/channel layout and commits only a complete WAV.
 * This is peak normalization, not LUFS loudness mastering or a substitute for listening QC.
 */
class CreatorPcmPeakMaster {
    fun normalizeToWav(
        source: File,
        destination: File,
        targetPeakDbfs: Float = -1.0f,
        maxGain: Float = 4.0f,
        checkActive: () -> Unit = {},
        onProgress: ((Long, Long) -> Unit)? = null
    ): CreatorPcmMasteringResult {
        require(targetPeakDbfs in -12.0f..-0.1f) { "Target peak must be between -12 and -0.1 dBFS." }
        require(maxGain.isFinite() && maxGain in 1.0f..8.0f) { "Maximum gain must be between 1 and 8." }
        val input = CreatorPcmWavReader(source)
        try {
            val format = input.format
            val output = destination.canonicalFile
            require(input.file != output) { "Master output cannot overwrite its source." }
            val parent = output.parentFile ?: throw IllegalArgumentException("Invalid master output path.")
            require(parent.exists() || parent.mkdirs()) { "Could not create mastering directory." }
            val totalBytes = format.dataBytes
            require(parent.usableSpace >= totalBytes + 8L * 1024L * 1024L) {
                "Not enough free space for safe peak mastering."
            }
            val target = Math.pow(10.0, targetPeakDbfs.toDouble() / 20.0).toFloat()
            val buffer = ByteArray(BLOCK_BYTES)
            var peak = 0f
            var position = 0L
            RandomAccessFile(input.file, "r").use { raw ->
                raw.seek(format.dataOffset)
                while (position < totalBytes) {
                    checkActive()
                    val count = min(buffer.size.toLong(), totalBytes - position).toInt()
                    raw.readFully(buffer, 0, count)
                    var i = 0
                    while (i + 1 < count) {
                        val sample = ((buffer[i + 1].toInt() shl 8) or (buffer[i].toInt() and 0xff)).toShort()
                        peak = maxOf(peak, abs(sample.toInt()).toFloat() / 32768f)
                        i += 2
                    }
                    position += count
                    onProgress?.invoke(position, totalBytes * 2L)
                }
            }
            val gain = if (peak <= 0f) 1f else min(maxGain, target / peak)
            val temp = File.createTempFile(".${output.name}.", ".part", parent)
            try {
                FileOutputStream(temp).use { stream ->
                    stream.write(wavHeader(format.sampleRate, format.channels, totalBytes))
                    RandomAccessFile(input.file, "r").use { raw ->
                        raw.seek(format.dataOffset)
                        position = 0L
                        while (position < totalBytes) {
                            checkActive()
                            val count = min(buffer.size.toLong(), totalBytes - position).toInt()
                            raw.readFully(buffer, 0, count)
                            var i = 0
                            while (i + 1 < count) {
                                val sample = ((buffer[i + 1].toInt() shl 8) or (buffer[i].toInt() and 0xff)).toShort().toInt()
                                val normalized = (sample * gain).roundToInt().coerceIn(-32768, 32767)
                                buffer[i] = normalized.toByte()
                                buffer[i + 1] = (normalized shr 8).toByte()
                                i += 2
                            }
                            stream.write(buffer, 0, count)
                            position += count
                            onProgress?.invoke(totalBytes + position, totalBytes * 2L)
                        }
                    }
                    stream.flush()
                }
                RandomAccessFile(temp, "rw").use { file -> file.fd.sync() }
                checkActive()
                try {
                    java.nio.file.Files.move(temp.toPath(), output.toPath(),
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                } catch (_: Exception) {
                    java.nio.file.Files.move(temp.toPath(), output.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                }
                val after = min(1f, peak * gain)
                return CreatorPcmMasteringResult(output, peak, after, gain, format.frameCount)
            } catch (error: Exception) {
                temp.delete()
                throw error
            }
        } finally {
            input.close()
        }
    }

    private fun wavHeader(rate: Int, channels: Int, dataBytes: Long): ByteArray {
        val align = channels * 2
        return ByteArray(44).also { b ->
            fun ascii(at: Int, value: String) { value.toByteArray(Charsets.US_ASCII).copyInto(b, at) }
            fun u16(at: Int, value: Int) { b[at] = value.toByte(); b[at + 1] = (value shr 8).toByte() }
            fun u32(at: Int, value: Long) { for (i in 0..3) b[at + i] = (value shr (8 * i)).toByte() }
            ascii(0, "RIFF"); u32(4, 36L + dataBytes); ascii(8, "WAVE")
            ascii(12, "fmt "); u32(16, 16); u16(20, 1); u16(22, channels)
            u32(24, rate.toLong()); u32(28, rate.toLong() * align); u16(32, align); u16(34, 16)
            ascii(36, "data"); u32(40, dataBytes)
        }
    }

    private companion object { const val BLOCK_BYTES = 32 * 1024 }
}
