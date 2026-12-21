package com.deadshot.ai.core.media

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class CreatorLoudnessMeasurement(
    val integratedLufs: Double,
    val truePeakDbtp: Double,
    val samplePeakDbfs: Double,
    val durationMillis: Long,
    val sampleRate: Int,
    val channels: Int,
    val gatedBlocks: Int
)

data class CreatorLoudnessMasterResult(
    val output: File,
    val before: CreatorLoudnessMeasurement,
    val appliedGainDb: Double,
    val after: CreatorLoudnessMeasurement,
    val targetLufs: Double,
    val truePeakCeilingDbtp: Double,
    val loudnessTargetLimitedByPeak: Boolean
)

/**
 * Offline EBU R128-style integrated loudness and 4x windowed-sinc true-peak mastering.
 * Uses the BS.1770 K-weighting filter and 400 ms blocks with 75% overlap.
 * The master applies one transparent static gain; it is not a look-ahead limiter,
 * compressor, multiband processor or substitute for listening/QC.
 */
class CreatorPcmLoudnessMaster {
    fun measure(file: File, checkActive: () -> Unit = {}): CreatorLoudnessMeasurement {
        CreatorPcmWavReader(file).use { reader ->
            val format = reader.format
            val rate = format.sampleRate
            val channels = format.channels
            val blockFrames = maxOf(1, rate * BLOCK_MILLIS / 1_000)
            val hopFrames = maxOf(1, rate * HOP_MILLIS / 1_000)
            val ring = Array(channels) { DoubleArray(blockFrames) }
            val rolling = DoubleArray(channels)
            val coefficients = kWeighting(format.sampleRate)
            val filters = Array(channels) { Array(2) { Biquad() } }
            val blocks = ArrayList<Double>()
            var peak = 0.0
            var sampleFrame = 0L

            while (sampleFrame < format.frameCount) {
                if (sampleFrame % CHECK_INTERVAL_FRAMES == 0L) checkActive()
                var combinedPower = 0.0
                for (channel in 0 until channels) {
                    val sample = reader.sampleAt(sampleFrame, channel).toDouble()
                    peak = maxOf(peak, abs(sample))
                    val shelf = filters[channel][0].process(sample, coefficients.first)
                    val weighted = filters[channel][1].process(shelf, coefficients.second)
                    val power = weighted * weighted
                    val slot = (sampleFrame % blockFrames).toInt()
                    rolling[channel] += power - ring[channel][slot]
                    ring[channel][slot] = power
                    combinedPower += rolling[channel] / blockFrames
                }
                if (sampleFrame + 1 >= blockFrames &&
                    (sampleFrame + 1 - blockFrames) % hopFrames == 0L
                ) blocks += combinedPower
                sampleFrame++
            }

            val absoluteGate = blocks.filter { loudness(it) >= ABSOLUTE_GATE_LUFS }
            if (absoluteGate.isEmpty()) {
                return CreatorLoudnessMeasurement(
                    Double.NEGATIVE_INFINITY,
                    linearDb(measureTruePeak(reader, peak, checkActive)),
                    linearDb(peak),
                    format.frameCount * 1_000L / rate,
                    rate, channels, 0
                )
            }
            val preliminary = loudness(absoluteGate.average())
            val relativeGate = maxOf(ABSOLUTE_GATE_LUFS, preliminary + RELATIVE_GATE_DB)
            val gated = absoluteGate.filter { loudness(it) >= relativeGate }
            val integrated = if (gated.isEmpty()) preliminary else loudness(gated.average())
            val truePeak = measureTruePeak(reader, peak, checkActive)
            return CreatorLoudnessMeasurement(
                integrated,
                linearDb(truePeak),
                linearDb(peak),
                format.frameCount * 1_000L / rate,
                rate, channels, gated.size
            )
        }
    }

    fun masterToWav(
        source: File,
        destination: File,
        targetLufs: Double = -14.0,
        truePeakCeilingDbtp: Double = -1.0,
        maxGainDb: Double = 12.0,
        checkActive: () -> Unit = {},
        onProgress: ((Long, Long) -> Unit)? = null
    ): CreatorLoudnessMasterResult {
        require(targetLufs in -30.0..-8.0) { "Target loudness must be between -30 and -8 LUFS." }
        require(truePeakCeilingDbtp in -6.0..-0.1) { "True-peak ceiling must be between -6 and -0.1 dBTP." }
        require(maxGainDb.isFinite() && maxGainDb in 0.0..18.0) { "Maximum gain must be between 0 and 18 dB." }
        val input = CreatorPcmWavReader(source)
        try {
            val before = measure(source, checkActive)
            require(before.integratedLufs.isFinite()) { "The source is silent; loudness mastering is not possible." }
            val loudnessGain = targetLufs - before.integratedLufs
            val peakGain = truePeakCeilingDbtp - before.truePeakDbtp
            val applied = min(maxGainDb, min(loudnessGain, peakGain - TRUE_PEAK_SAFETY_DB))
            val linearGain = 10.0.pow(applied / 20.0).toFloat()
            val output = destination.canonicalFile
            require(output != input.file) { "Master output cannot overwrite its source." }
            val parent = output.parentFile ?: error("Invalid mastering output path.")
            require(parent.exists() || parent.mkdirs()) { "Could not create mastering directory." }
            val totalBytes = input.format.dataBytes
            require(parent.usableSpace >= totalBytes + 8L * 1024L * 1024L) { "Not enough free space for safe loudness mastering." }
            val temp = File.createTempFile(".${output.name}.", ".part", parent)
            try {
                FileOutputStream(temp).use { stream ->
                    stream.write(wavHeader(input.format.sampleRate, input.format.channels, totalBytes))
                    val bytes = ByteArray(BLOCK_BYTES)
                    var position = 0L
                    RandomAccessFile(input.file, "r").use { raw ->
                        raw.seek(input.format.dataOffset)
                        while (position < totalBytes) {
                            checkActive()
                            val count = min(bytes.size.toLong(), totalBytes - position).toInt()
                            raw.readFully(bytes, 0, count)
                            var index = 0
                            while (index + 1 < count) {
                                val sample = ((bytes[index + 1].toInt() shl 8) or (bytes[index].toInt() and 0xff)).toShort().toInt()
                                val mastered = (sample * linearGain).toInt().coerceIn(-32768, 32767)
                                bytes[index] = mastered.toByte()
                                bytes[index + 1] = (mastered shr 8).toByte()
                                index += 2
                            }
                            stream.write(bytes, 0, count)
                            position += count
                            onProgress?.invoke(position, totalBytes)
                        }
                    }
                    stream.flush()
                }
                RandomAccessFile(temp, "rw").use { it.fd.sync() }
                checkActive()
                try {
                    java.nio.file.Files.move(temp.toPath(), output.toPath(),
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                } catch (_: Exception) {
                    java.nio.file.Files.move(temp.toPath(), output.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                }
            } catch (error: Exception) {
                temp.delete()
                throw error
            }
            val after = measure(output, checkActive)
            return CreatorLoudnessMasterResult(
                output, before, applied, after, targetLufs, truePeakCeilingDbtp,
                applied + 0.05 < loudnessGain
            )
        } finally {
            input.close()
        }
    }

    private fun measureTruePeak(reader: CreatorPcmWavReader, samplePeak: Double, checkActive: () -> Unit): Double {
        if (samplePeak <= 0.0) return 0.0
        val channels = reader.format.channels
        val frames = reader.format.frameCount
        val candidateThreshold = samplePeak * TRUE_PEAK_CANDIDATE_THRESHOLD
        var peak = samplePeak
        for (frame in 0 until frames) {
            if (frame % CHECK_INTERVAL_FRAMES == 0L) checkActive()
            for (channel in 0 until channels) {
                val current = reader.sampleAt(frame, channel).toDouble()
                val magnitude = abs(current)
                if (magnitude < candidateThreshold) continue
                val previous = abs(reader.sampleAt(frame - 1L, channel).toDouble())
                val next = abs(reader.sampleAt(frame + 1L, channel).toDouble())
                if (magnitude < previous || magnitude < next) continue
                for (phase in 1 until OVERSAMPLE_FACTOR) {
                    val fraction = phase.toDouble() / OVERSAMPLE_FACTOR
                    var value = 0.0
                    var normalization = 0.0
                    for (tap in -SINC_RADIUS..SINC_RADIUS) {
                        val x = tap.toDouble() - fraction
                        val sinc = if (abs(x) < 1e-12) 1.0 else sin(PI * x) / (PI * x)
                        val window = 0.5 + 0.5 * cos(PI * x / (SINC_RADIUS + 1))
                        val coefficient = sinc * window
                        value += reader.sampleAt(frame + tap, channel) * coefficient
                        normalization += coefficient
                    }
                    if (abs(normalization) > 1e-12) peak = maxOf(peak, abs(value / normalization))
                }
            }
        }
        return peak
    }
    private fun loudness(meanSquare: Double): Double =
        if (meanSquare <= 0.0) Double.NEGATIVE_INFINITY else -0.691 + 10.0 * kotlin.math.log10(meanSquare)

    private fun linearDb(value: Double): Double =
        if (value <= 0.0) Double.NEGATIVE_INFINITY else 20.0 * kotlin.math.log10(value)

    private class Biquad {
        private var x1 = 0.0
        private var x2 = 0.0
        private var y1 = 0.0
        private var y2 = 0.0
        fun process(input: Double, c: DoubleArray): Double {
            val output = c[0] * input + c[1] * x1 + c[2] * x2 - c[3] * y1 - c[4] * y2
            x2 = x1; x1 = input; y2 = y1; y1 = output
            return output
        }
    }

    private fun wavHeader(rate: Int, channels: Int, dataBytes: Long): ByteArray {
        val align = channels * 2
        return ByteArray(44).also { b ->
            fun ascii(at: Int, text: String) { text.toByteArray(Charsets.US_ASCII).copyInto(b, at) }
            fun u16(at: Int, value: Int) { b[at] = value.toByte(); b[at + 1] = (value shr 8).toByte() }
            fun u32(at: Int, value: Long) { for (i in 0..3) b[at + i] = (value shr (8 * i)).toByte() }
            ascii(0, "RIFF"); u32(4, 36L + dataBytes); ascii(8, "WAVE")
            ascii(12, "fmt "); u32(16, 16); u16(20, 1); u16(22, channels)
            u32(24, rate.toLong()); u32(28, rate.toLong() * align); u16(32, align); u16(34, 16)
            ascii(36, "data"); u32(40, dataBytes)
        }
    }

    private fun kWeighting(sampleRate: Int): Pair<DoubleArray, DoubleArray> {
        val shelfGainDb = 3.999843853973347
        val shelfFrequency = 1_681.974450955533
        val shelfQ = 0.7071752369554196
        val w0 = 2.0 * PI * shelfFrequency / sampleRate
        val cosine = cos(w0)
        val alpha = sin(w0) / (2.0 * shelfQ)
        val amplitude = 10.0.pow(shelfGainDb / 40.0)
        val rootAmplitude = sqrt(amplitude)
        val shelfA0 = (amplitude + 1.0) - (amplitude - 1.0) * cosine + 2.0 * rootAmplitude * alpha
        val shelf = doubleArrayOf(
            amplitude * ((amplitude + 1.0) + (amplitude - 1.0) * cosine + 2.0 * rootAmplitude * alpha) / shelfA0,
            -2.0 * amplitude * ((amplitude - 1.0) + (amplitude + 1.0) * cosine) / shelfA0,
            amplitude * ((amplitude + 1.0) + (amplitude - 1.0) * cosine - 2.0 * rootAmplitude * alpha) / shelfA0,
            2.0 * ((amplitude - 1.0) - (amplitude + 1.0) * cosine) / shelfA0,
            ((amplitude + 1.0) - (amplitude - 1.0) * cosine - 2.0 * rootAmplitude * alpha) / shelfA0
        )

        val highPassFrequency = 38.13547087602444
        val highPassQ = 0.5003270373238773
        val hpW0 = 2.0 * PI * highPassFrequency / sampleRate
        val hpCosine = cos(hpW0)
        val hpAlpha = sin(hpW0) / (2.0 * highPassQ)
        val hpA0 = 1.0 + hpAlpha
        val highPass = doubleArrayOf(
            ((1.0 + hpCosine) / 2.0) / hpA0,
            (-(1.0 + hpCosine)) / hpA0,
            ((1.0 + hpCosine) / 2.0) / hpA0,
            (-2.0 * hpCosine) / hpA0,
            (1.0 - hpAlpha) / hpA0
        )
        return shelf to highPass
    }

    private companion object {
        const val BLOCK_MILLIS = 400
        const val HOP_MILLIS = 100
        const val ABSOLUTE_GATE_LUFS = -70.0
        const val RELATIVE_GATE_DB = -10.0
        const val OVERSAMPLE_FACTOR = 4
        const val SINC_RADIUS = 3
        const val TRUE_PEAK_CANDIDATE_THRESHOLD = 0.80
        const val BLOCK_BYTES = 32 * 1024
        const val CHECK_INTERVAL_FRAMES = 16_384L
        const val TRUE_PEAK_SAFETY_DB = 0.05
    }
}
