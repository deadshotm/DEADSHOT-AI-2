package com.deadshot.ai.core.media

import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

enum class CreatorAudioRole { NARRATION, MUSIC, AMBIENCE, SOUND_EFFECT }

data class CreatorAudioMixTrack(
    val file: File,
    val role: CreatorAudioRole,
    /** Offset in output sample frames, not milliseconds. */
    val startFrame: Long = 0L,
    /** Linear multiplier. 1 = unity; accepted range 0..4. */
    val gain: Float = 1f,
    val fadeInFrames: Long = 0L,
    val fadeOutFrames: Long = 0L,
    /** Optional source-duration cap, measured in output sample frames. */
    val maxDurationFrames: Long? = null,
    val sourceStartFrame: Long = 0L
)

data class CreatorPcmWavFormat(
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val dataOffset: Long,
    val dataBytes: Long
) {
    val bytesPerFrame: Int get() = channels * bitsPerSample / 8
    val frameCount: Long get() = dataBytes / bytesPerFrame
}

data class CreatorPcmMixResult(
    val output: File,
    val sampleRate: Int,
    val channels: Int,
    val frameCount: Long,
    val durationMillis: Long,
    val dataBytes: Long
)

/**
 * Basic RIFF/WAVE parser and streaming PCM reader.
 * Supports uncompressed integer PCM, 16-bit mono/stereo, and arbitrary valid fmt/data chunk order.
 */
class CreatorPcmWavReader(file: File) : Closeable {
    val file: File = file.canonicalFile
    val format: CreatorPcmWavFormat
    private val random = RandomAccessFile(this.file, "r")
    private var cacheStartFrame = -1L
    private var cacheFrames = 0
    private var cacheSamples = ShortArray(0)

    init {
        try {
            format = parseHeader(random)
            require(format.sampleRate in MIN_SAMPLE_RATE..MAX_SAMPLE_RATE) {
                "WAV sample rate must be between 8 kHz and 96 kHz."
            }
            require(format.channels in 1..2 && format.bitsPerSample == 16) {
                "Only 16-bit mono/stereo PCM WAV is supported by the local mixer."
            }
        } catch (error: Exception) {
            random.close()
            throw error
        }
    }

    fun sampleAt(frame: Long, channel: Int): Float {
        if (frame < 0L || frame >= format.frameCount) return 0f
        require(channel in 0 until format.channels)
        ensureCache(frame)
        val index = ((frame - cacheStartFrame).toInt() * format.channels) + channel
        return cacheSamples[index].toFloat() / 32768f
    }

    /** Reads a bounded interleaved PCM block for the AAC encoder without loading the full stem. */
    fun readRawFrames(startFrame: Long, maxFrames: Int): ByteArray {
        require(startFrame >= 0L && maxFrames >= 0)
        if (maxFrames == 0 || startFrame >= format.frameCount) return ByteArray(0)
        val count = min(maxFrames.toLong(), format.frameCount - startFrame).toInt()
        val bytes = ByteArray(count * format.bytesPerFrame)
        random.seek(format.dataOffset + startFrame * format.bytesPerFrame)
        random.readFully(bytes)
        return bytes
    }

    private fun ensureCache(frame: Long) {
        if (frame >= cacheStartFrame && frame < cacheStartFrame + cacheFrames) return
        val blockStart = (frame / CACHE_BLOCK_FRAMES) * CACHE_BLOCK_FRAMES
        val available = (format.frameCount - blockStart).coerceAtLeast(0L)
        val count = min(CACHE_BLOCK_FRAMES.toLong(), available).toInt()
        val byteCount = count * format.bytesPerFrame
        val bytes = ByteArray(byteCount)
        random.seek(format.dataOffset + blockStart * format.bytesPerFrame)
        random.readFully(bytes)
        val shorts = ShortArray(byteCount / 2)
        var source = 0
        for (index in shorts.indices) {
            val low = bytes[source++].toInt() and 0xff
            val high = bytes[source++].toInt()
            shorts[index] = ((high shl 8) or low).toShort()
        }
        cacheStartFrame = blockStart
        cacheFrames = count
        cacheSamples = shorts
    }

    override fun close() = random.close()

    companion object {
        private const val CACHE_BLOCK_FRAMES = 8_192
        const val MIN_SAMPLE_RATE = 8_000
        const val MAX_SAMPLE_RATE = 96_000

        fun inspect(file: File): CreatorPcmWavFormat =
            CreatorPcmWavReader(file).use { it.format }

        internal fun parseHeader(random: RandomAccessFile): CreatorPcmWavFormat {
            require(random.length() >= 44L) { "WAV file is too short to contain a PCM header." }
            random.seek(0)
            val riff = readAscii(random, 4)
            val riffSize = readUInt32(random)
            val wave = readAscii(random, 4)
            require(riff == "RIFF" && wave == "WAVE") { "Narration/audio input is not a RIFF/WAVE file." }
            require(riffSize + 8L <= random.length()) { "WAV RIFF size exceeds the file length." }

            var sampleRate = 0
            var channels = 0
            var bits = 0
            var blockAlign = 0
            var pcmTag = 0
            var dataOffset = -1L
            var dataBytes = -1L

            while (random.filePointer + 8L <= min(random.length(), riffSize + 8L)) {
                val chunkId = readAscii(random, 4)
                val chunkSize = readUInt32(random)
                val chunkStart = random.filePointer
                val chunkEnd = chunkStart + chunkSize
                require(chunkEnd <= random.length() && chunkEnd <= riffSize + 8L) {
                    "WAV chunk '$chunkId' extends beyond the declared file boundary."
                }
                when (chunkId) {
                    "fmt " -> {
                        require(chunkSize >= 16L) { "WAV fmt chunk is incomplete." }
                        pcmTag = readUInt16(random)
                        channels = readUInt16(random)
                        sampleRate = readUInt32(random).toInt()
                        readUInt32(random) // average bytes per second
                        blockAlign = readUInt16(random)
                        bits = readUInt16(random)
                    }
                    "data" -> {
                        dataOffset = chunkStart
                        dataBytes = chunkSize
                    }
                }
                random.seek(chunkEnd + (chunkSize and 1L))
            }

            require(pcmTag == 1) { "Compressed/float WAV is not supported; input must be linear PCM." }
            require(channels in 1..2 && bits == 16) { "Input must be 16-bit mono or stereo PCM WAV." }
            require(sampleRate in MIN_SAMPLE_RATE..MAX_SAMPLE_RATE) { "WAV sample rate is outside the supported range." }
            require(blockAlign == channels * 2) { "WAV block alignment is invalid." }
            require(dataOffset >= 0L && dataBytes >= 0L && dataBytes % blockAlign == 0L) {
                "WAV data chunk is missing or does not contain complete PCM frames."
            }
            return CreatorPcmWavFormat(sampleRate, channels, bits, dataOffset, dataBytes)
        }

        private fun readAscii(input: RandomAccessFile, count: Int): String {
            val bytes = ByteArray(count)
            input.readFully(bytes)
            return String(bytes, Charsets.US_ASCII)
        }

        private fun readUInt16(input: RandomAccessFile): Int {
            val a = input.read()
            val b = input.read()
            if (a < 0 || b < 0) throw IOException("Unexpected end of WAV header.")
            return a or (b shl 8)
        }

        private fun readUInt32(input: RandomAccessFile): Long {
            val bytes = ByteArray(4)
            input.readFully(bytes)
            return (bytes[0].toLong() and 0xff) or
                ((bytes[1].toLong() and 0xff) shl 8) or
                ((bytes[2].toLong() and 0xff) shl 16) or
                ((bytes[3].toLong() and 0xff) shl 24)
        }
    }
}

/**
 * Memory-bounded offline mixer. Each source file is read through a small rolling cache;
 * all inputs are linearly resampled to the chosen output rate and mono is duplicated to stereo.
 */
class CreatorPcmAudioMixer {
    fun mixToWav(
        tracks: List<CreatorAudioMixTrack>,
        destination: File,
        outputSampleRate: Int = 48_000,
        outputChannels: Int = 2,
        onProgress: ((Long, Long) -> Unit)? = null,
        checkActive: () -> Unit = {}
    ): CreatorPcmMixResult {
        require(tracks.isNotEmpty()) { "At least one audio track is required." }
        require(tracks.any { it.role == CreatorAudioRole.NARRATION }) {
            "A documentary mix must contain a narration track."
        }
        require(outputSampleRate in CreatorPcmWavReader.MIN_SAMPLE_RATE..CreatorPcmWavReader.MAX_SAMPLE_RATE) {
            "Output sample rate must be between 8 kHz and 96 kHz."
        }
        require(outputChannels in 1..2) { "Output must be mono or stereo." }
        tracks.forEach { track ->
            require(track.file.isFile && track.file.canRead()) { "Audio source is missing or unreadable." }
            require(track.startFrame >= 0L && track.fadeInFrames >= 0L && track.fadeOutFrames >= 0L &&
                (track.maxDurationFrames == null || track.maxDurationFrames > 0L) && track.sourceStartFrame >= 0L) {
                "Audio offsets, source offsets and fade durations cannot be negative."
            }
            require(track.gain.isFinite() && track.gain in 0f..4f) {
                "Track gain must be a finite value between 0 and 4."
            }
        }

        val readers = tracks.map { CreatorPcmWavReader(it.file) }
        return try {
            val outputFrames = tracks.indices.maxOf { index ->
                val format = readers[index].format
                val sourceFrames = format.frameCount
                val duration = outputDurationFrames(readers[index], tracks[index], outputSampleRate)
                Math.addExact(tracks[index].startFrame, duration)
            }
            require(outputFrames > 0L) { "Audio sources contain no PCM frames." }
            val dataBytes = Math.multiplyExact(
                Math.multiplyExact(outputFrames, outputChannels.toLong()), 2L
            )
            require(dataBytes <= MAX_RIFF_DATA_BYTES) {
                "Mixed WAV exceeds the classic RIFF 4 GB limit; split the soundtrack into shorter reels."
            }

            val output = destination.canonicalFile
            require(readers.none { it.file == output }) { "Mixer output cannot overwrite an input audio file." }
            val parent = output.parentFile ?: throw IOException("Invalid audio output path.")
            if (!parent.exists() && !parent.mkdirs()) throw IOException("Could not create the audio output directory.")
            require(parent.usableSpace >= dataBytes + MIN_FREE_SPACE_BYTES) {
                "Not enough free space to write the mixed WAV safely."
            }
            val temporary = File.createTempFile(".${output.name}.", ".part", parent)
            try {
                FileOutputStream(temporary).use { stream ->
                    stream.write(wavHeader(outputSampleRate, outputChannels, 0L))
                    val chunkFrames = CHUNK_FRAMES
                    val mixed = FloatArray(chunkFrames * outputChannels)
                    val encoded = ByteArray(chunkFrames * outputChannels * 2)
                    var framePosition = 0L

                    while (framePosition < outputFrames) {
                        checkActive()
                        val framesThisChunk = min(chunkFrames.toLong(), outputFrames - framePosition).toInt()
                        java.util.Arrays.fill(mixed, 0, framesThisChunk * outputChannels, 0f)

                        val narrationActive = BooleanArray(framesThisChunk) { localFrame ->
                            val absoluteFrame = framePosition + localFrame
                            tracks.indices.any { index ->
                                val track = tracks[index]
                                if (track.role != CreatorAudioRole.NARRATION) {
                                    false
                                } else {
                                    val durationFrames = outputDurationFrames(readers[index], track, outputSampleRate)
                                    val relative = absoluteFrame - track.startFrame
                                    relative >= 0L && relative < durationFrames
                                }
                            }
                        }

                        tracks.forEachIndexed { index, track ->
                            val reader = readers[index]
                            val sourceDuration = outputDurationFrames(reader, track, outputSampleRate)
                            for (localFrame in 0 until framesThisChunk) {
                                val absoluteFrame = framePosition + localFrame
                                val relativeFrame = absoluteFrame - track.startFrame
                                if (relativeFrame < 0L || relativeFrame >= sourceDuration) continue

                                var gain = track.gain
                                if (track.fadeInFrames > 0L && relativeFrame < track.fadeInFrames) {
                                    gain *= (relativeFrame.toFloat() / track.fadeInFrames).coerceIn(0f, 1f)
                                }
                                val remaining = sourceDuration - relativeFrame
                                if (track.fadeOutFrames > 0L && remaining < track.fadeOutFrames) {
                                    gain *= (remaining.toFloat() / track.fadeOutFrames).coerceIn(0f, 1f)
                                }
                                if (track.role == CreatorAudioRole.MUSIC && narrationActive[localFrame]) {
                                    gain *= MUSIC_DUCK_GAIN
                                }

                                for (channel in 0 until outputChannels) {
                                    val sample = interpolatedSample(
                                        reader, relativeFrame, track.sourceStartFrame, outputSampleRate, channel, outputChannels
                                    )
                                    val offset = localFrame * outputChannels + channel
                                    mixed[offset] += sample * gain
                                }
                            }
                        }

                        val samples = framesThisChunk * outputChannels
                        for (index in 0 until samples) {
                            val value = (mixed[index].coerceIn(-1f, 1f) * 32767f).toInt()
                            val outputIndex = index * 2
                            encoded[outputIndex] = value.toByte()
                            encoded[outputIndex + 1] = (value shr 8).toByte()
                        }
                        stream.write(encoded, 0, samples * 2)
                        framePosition += framesThisChunk
                        onProgress?.invoke(framePosition, outputFrames)
                    }
                    checkActive()
                    stream.flush()
                }

                RandomAccessFile(temporary, "rw").use { file ->
                    file.seek(0)
                    file.write(wavHeader(outputSampleRate, outputChannels, dataBytes))
                    file.fd.sync()
                }
                checkActive()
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

                CreatorPcmMixResult(
                    output, outputSampleRate, outputChannels, outputFrames,
                    outputFrames * 1_000L / outputSampleRate, dataBytes
                )
            } catch (error: Exception) {
                temporary.delete()
                throw error
            }
        } finally {
            readers.forEach { runCatching { it.close() } }
        }
    }

    private fun outputDurationFrames(
        reader: CreatorPcmWavReader,
        track: CreatorAudioMixTrack,
        outputRate: Int
    ): Long {
        val remainingSourceFrames = (reader.format.frameCount - track.sourceStartFrame).coerceAtLeast(0L)
        val natural = ceil(
            remainingSourceFrames.toDouble() * outputRate / reader.format.sampleRate
        ).toLong()
        return track.maxDurationFrames?.let { min(natural, it) } ?: natural
    }

    private fun interpolatedSample(
        reader: CreatorPcmWavReader,
        outputFrame: Long,
        sourceStartFrame: Long,
        outputRate: Int,
        outputChannel: Int,
        outputChannels: Int
    ): Float {
        val sourcePosition = sourceStartFrame.toDouble() + outputFrame.toDouble() * reader.format.sampleRate / outputRate
        val first = floor(sourcePosition).toLong()
        val fraction = (sourcePosition - first).toFloat()
        val next = min(first + 1L, reader.format.frameCount - 1L)

        fun sourceValue(frame: Long): Float {
            val value = if (reader.format.channels == 1) {
                reader.sampleAt(frame, 0)
            } else if (outputChannels == 1) {
                (reader.sampleAt(frame, 0) + reader.sampleAt(frame, 1)) * 0.5f
            } else {
                reader.sampleAt(frame, outputChannel.coerceIn(0, 1))
            }
            return value
        }

        val left = sourceValue(first)
        val right = sourceValue(next)
        return left + (right - left) * fraction
    }

    private fun wavHeader(sampleRate: Int, channels: Int, dataBytes: Long): ByteArray {
        val blockAlign = channels * 2
        val byteRate = sampleRate * blockAlign
        return ByteArray(44).also { bytes ->
            fun putAscii(offset: Int, value: String) {
                value.toByteArray(Charsets.US_ASCII).copyInto(bytes, offset)
            }
            fun put16(offset: Int, value: Int) {
                bytes[offset] = value.toByte()
                bytes[offset + 1] = (value shr 8).toByte()
            }
            fun put32(offset: Int, value: Long) {
                for (i in 0..3) bytes[offset + i] = (value shr (8 * i)).toByte()
            }
            putAscii(0, "RIFF")
            put32(4, 36L + dataBytes)
            putAscii(8, "WAVE")
            putAscii(12, "fmt ")
            put32(16, 16L)
            put16(20, 1)
            put16(22, channels)
            put32(24, sampleRate.toLong())
            put32(28, byteRate.toLong())
            put16(32, blockAlign)
            put16(34, 16)
            putAscii(36, "data")
            put32(40, dataBytes)
        }
    }

    private companion object {
        const val CHUNK_FRAMES = 4_096
        const val MAX_RIFF_DATA_BYTES = 0xffff_ffffL - 36L
        const val MIN_FREE_SPACE_BYTES = 8L * 1024L * 1024L
        const val MUSIC_DUCK_GAIN = 0.28f
    }
}
