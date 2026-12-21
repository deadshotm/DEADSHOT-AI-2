package com.deadshot.ai.core.media

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

/** Bounded-memory Android platform decoder for MP3, AAC/M4A and FLAC. */
class CreatorCompressedAudioDecoder {
    fun decodeToWav(
        source: File,
        destination: File,
        declaredMime: String,
        checkActive: () -> Unit = {},
        onProgress: ((Long, Long) -> Unit)? = null
    ): File {
        require(source.isFile && source.canRead() && source.length() > 0L) { "Compressed audio source is missing or empty." }
        val allowed = setOf("audio/mpeg", "audio/mp3", "audio/aac", "audio/mp4", "audio/flac", "audio/x-flac")
        require(declaredMime.lowercase() in allowed || source.extension.lowercase() in setOf("mp3", "aac", "m4a", "flac")) {
            "Choose an MP3, AAC/M4A or FLAC file."
        }
        val output = destination.canonicalFile
        require(output != source.canonicalFile) { "Decoded WAV cannot overwrite the compressed source." }
        val parent = output.parentFile ?: error("Invalid decoded audio path.")
        require(parent.exists() || parent.mkdirs()) { "Could not create decoded audio directory." }
        require(parent.usableSpace >= source.length() * 4L + MIN_FREE_SPACE) { "Not enough free space to decode this audio safely." }

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val temp = File.createTempFile(".${output.name}.", ".part", parent)
        try {
            extractor.setDataSource(source.absolutePath)
            val trackIndex = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("No audio track was found in the selected file.")
            val inputFormat = extractor.getTrackFormat(trackIndex)
            val inputMime = inputFormat.getString(MediaFormat.KEY_MIME) ?: error("Audio codec MIME is missing.")
            require(inputMime in DECODER_MIMES) { "Unsupported audio codec reported by Android: $inputMime" }
            extractor.selectTrack(trackIndex)
            codec = MediaCodec.createDecoderByType(inputMime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            var sampleRate = 0
            var channels = 0
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            var formatKnown = false
            var inputEnded = false
            var outputEnded = false
            var dataBytes = 0L
            var lastProgressAt = 0L
            val info = MediaCodec.BufferInfo()
            val timeoutUs = TimeUnit.MILLISECONDS.toMicros(20)

            FileOutputStream(temp).use { stream ->
                stream.write(ByteArray(44))
                while (!outputEnded) {
                    checkActive()
                    if (!inputEnded) {
                        val inputIndex = codec.dequeueInputBuffer(timeoutUs)
                        if (inputIndex >= 0) {
                            val buffer = codec.getInputBuffer(inputIndex) ?: error("Decoder input buffer unavailable.")
                            buffer.clear()
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputEnded = true
                            } else {
                                codec.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime.coerceAtLeast(0L), 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outputIndex = codec.dequeueOutputBuffer(info, timeoutUs)
                    when {
                        outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val format = codec.outputFormat
                            sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            pcmEncoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING))
                                format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                            require(sampleRate in 8_000..96_000) { "Decoded sample rate must be 8–96 kHz." }
                            require(channels in 1..2) { "Only mono or stereo decoded audio is supported." }
                            require(pcmEncoding == AudioFormat.ENCODING_PCM_16BIT || pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                                "Android returned an unsupported PCM output format."
                            }
                            formatKnown = true
                        }
                        outputIndex >= 0 -> {
                            val buffer = codec.getOutputBuffer(outputIndex)
                            if (info.size > 0 && buffer != null) {
                                check(formatKnown) { "Decoder output format was not announced." }
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                val data = buffer.slice().order(ByteOrder.LITTLE_ENDIAN)
                                if (pcmEncoding == AudioFormat.ENCODING_PCM_16BIT) {
                                    val aligned = info.size - info.size % (channels * 2)
                                    if (aligned > 0) {
                                        val bytes = ByteArray(aligned)
                                        data.get(bytes)
                                        stream.write(bytes)
                                        dataBytes += aligned
                                    }
                                } else {
                                    val count = (info.size / 4 / channels) * channels
                                    val bytes = ByteArray(count * 2)
                                    for (index in 0 until count) {
                                        val value = data.float.coerceIn(-1f, 1f)
                                        val sample = (value * 32767f).toInt().coerceIn(-32768, 32767)
                                        bytes[index * 2] = sample.toByte()
                                        bytes[index * 2 + 1] = (sample shr 8).toByte()
                                    }
                                    stream.write(bytes)
                                    dataBytes += bytes.size
                                }
                                val now = System.currentTimeMillis()
                                if (now - lastProgressAt > 250L) {
                                    onProgress?.invoke(dataBytes, source.length())
                                    lastProgressAt = now
                                }
                            }
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputEnded = true
                            codec.releaseOutputBuffer(outputIndex, false)
                        }
                    }
                }
                require(formatKnown && dataBytes > 0L) { "Decoder completed without output audio samples." }
                require(dataBytes % (channels * 2L) == 0L) { "Decoded audio ended on an incomplete PCM frame." }
                stream.flush()
            }
            RandomAccessFile(temp, "rw").use { file ->
                file.seek(0)
                file.write(wavHeader(sampleRate, channels, dataBytes))
                file.fd.sync()
            }
            checkActive()
            try {
                java.nio.file.Files.move(temp.toPath(), output.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Exception) {
                java.nio.file.Files.move(temp.toPath(), output.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }
            onProgress?.invoke(source.length(), source.length())
            return output
        } catch (error: Exception) {
            temp.delete()
            throw error
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun wavHeader(rate: Int, channels: Int, dataBytes: Long): ByteArray {
        require(dataBytes <= 0xffff_ffffL - 36L) { "Decoded WAV exceeds the 4 GB RIFF limit." }
        val align = channels * 2
        return ByteArray(44).also { b ->
            fun ascii(offset: Int, value: String) { value.toByteArray(Charsets.US_ASCII).copyInto(b, offset) }
            fun u16(offset: Int, value: Int) { b[offset] = value.toByte(); b[offset + 1] = (value shr 8).toByte() }
            fun u32(offset: Int, value: Long) { for (i in 0..3) b[offset + i] = (value shr (i * 8)).toByte() }
            ascii(0, "RIFF"); u32(4, 36L + dataBytes); ascii(8, "WAVE")
            ascii(12, "fmt "); u32(16, 16L); u16(20, 1); u16(22, channels)
            u32(24, rate.toLong()); u32(28, rate.toLong() * align); u16(32, align); u16(34, 16)
            ascii(36, "data"); u32(40, dataBytes)
        }
    }

    private companion object {
        const val MIN_FREE_SPACE = 8L * 1024L * 1024L
        val DECODER_MIMES = setOf("audio/mpeg", "audio/mp4a-latm", "audio/aac", "audio/flac")
    }
}
