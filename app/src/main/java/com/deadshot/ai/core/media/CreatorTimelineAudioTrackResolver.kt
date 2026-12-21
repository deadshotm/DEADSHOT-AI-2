package com.deadshot.ai.core.media

import java.math.BigInteger

/** Shared fail-closed resolver for project MUSIC, AMBIENCE and SOUND_EFFECTS clips. */
data class CreatorResolvedTimelineAudioStem(
    val clipId: String,
    val track: CreatorAudioMixTrack,
    val role: CreatorAudioRole,
    val record: CreatorTrustedAssetRecord
)

object CreatorTimelineAudioTrackResolver {
    const val DEFAULT_OUTPUT_SAMPLE_RATE = 48_000
    private const val MUSIC_BASE_GAIN = 0.22f
    private const val AMBIENCE_BASE_GAIN = 0.30f
    private const val SFX_BASE_GAIN = 0.40f
    private val LONG_MIN = BigInteger.valueOf(Long.MIN_VALUE)
    private val LONG_MAX = BigInteger.valueOf(Long.MAX_VALUE)

    fun resolve(project: CreatorTimelineProject, assetLibrary: CreatorTrustedAssetLibrary,
                outputSampleRate: Int = DEFAULT_OUTPUT_SAMPLE_RATE): List<CreatorResolvedTimelineAudioStem> {
        require(outputSampleRate in 8_000..96_000) { "Unsupported output sample rate." }
        val n = project.canvas.frameRateNumerator
        val d = project.canvas.frameRateDenominator
        require(n > 0 && d > 0 && n.toDouble() / d.toDouble() <= 60.0) { "Timeline frame rate is invalid." }
        val clips = project.clips.filter {
            it.track == CreatorTimelineTrack.MUSIC || it.track == CreatorTimelineTrack.AMBIENCE ||
                it.track == CreatorTimelineTrack.SOUND_EFFECTS
        }
        if (clips.isEmpty()) return emptyList()
        val assets = project.assets.associateBy { it.id }
        require(assets.size == project.assets.size) { "Timeline contains duplicate asset IDs." }

        return clips.map { clip ->
            val end = Math.addExact(clip.startFrame, clip.durationFrames)
            val totalFade = Math.addExact(clip.audioFadeInFrames, clip.audioFadeOutFrames)
            require(clip.startFrame >= 0L && clip.durationFrames > 0L && end <= project.durationFrames) {
                "Audio clip ${clip.id} is outside project duration."
            }
            require(clip.audioGain.isFinite() && clip.audioGain in 0f..4f &&
                clip.audioFadeInFrames >= 0L && clip.audioFadeOutFrames >= 0L && totalFade <= clip.durationFrames) {
                "Audio clip ${clip.id} has invalid gain or fades."
            }
            require(clip.assetIds.size == 1) { "Audio clip ${clip.id} must reference exactly one WAV asset." }
            val id = clip.assetIds.single()
            val declared = assets[id] ?: throw IllegalArgumentException("Audio clip ${clip.id} references an undeclared asset.")
            val record = assetLibrary.record(id)
            require(record.rights == CreatorAssetRights.CLEARED_FOR_COMMERCIAL_USE &&
                !record.licenseEvidence.isNullOrBlank()) {
                "Audio asset $id is not cleared for commercial use with recorded licence evidence."
            }
            require(record.sha256.equals(declared.sha256, true) && record.sourceReference == declared.sourceReference) {
                "Audio asset $id does not match timeline provenance/hash."
            }
            require(record.mimeType == "audio/wav") {
                "Audio asset $id is not WAV. Compressed audio decoding is not supported."
            }
            val file = assetLibrary.resolve(id)
            val format = CreatorPcmWavReader.inspect(file)
            require(format.channels in 1..2 && format.bitsPerSample == 16) {
                "Audio asset $id must be 16-bit mono/stereo PCM WAV."
            }
            val role = when (clip.track) {
                CreatorTimelineTrack.MUSIC -> CreatorAudioRole.MUSIC
                CreatorTimelineTrack.AMBIENCE -> CreatorAudioRole.AMBIENCE
                CreatorTimelineTrack.SOUND_EFFECTS -> CreatorAudioRole.SOUND_EFFECT
                else -> error("Unsupported timeline audio role.")
            }
            val baseGain = when (role) {
                CreatorAudioRole.MUSIC -> MUSIC_BASE_GAIN
                CreatorAudioRole.AMBIENCE -> AMBIENCE_BASE_GAIN
                CreatorAudioRole.SOUND_EFFECT -> SFX_BASE_GAIN
                CreatorAudioRole.NARRATION -> 1f
            }
            CreatorResolvedTimelineAudioStem(
                clipId = clip.id,
                track = CreatorAudioMixTrack(
                    file = file, role = role,
                    startFrame = toSamples(clip.startFrame, n, d, outputSampleRate),
                    gain = (baseGain * clip.audioGain).coerceIn(0f, 4f),
                    fadeInFrames = toSamples(clip.audioFadeInFrames, n, d, outputSampleRate),
                    fadeOutFrames = toSamples(clip.audioFadeOutFrames, n, d, outputSampleRate),
                    maxDurationFrames = toSamples(clip.durationFrames, n, d, outputSampleRate)
                ),
                role = role,
                record = record
            )
        }
    }

    private fun toSamples(frames: Long, fpsNumerator: Int, fpsDenominator: Int, sampleRate: Int): Long {
        require(frames >= 0L)
        val denominator = BigInteger.valueOf(fpsNumerator.toLong())
        val numerator = BigInteger.valueOf(frames).multiply(BigInteger.valueOf(sampleRate.toLong()))
            .multiply(BigInteger.valueOf(fpsDenominator.toLong()))
        val rounded = numerator.add(denominator.divide(BigInteger.valueOf(2L))).divide(denominator)
        require(rounded >= LONG_MIN && rounded <= LONG_MAX) {
            "Audio sample position exceeds the supported Long range."
        }
        return rounded.toLong()
    }
}