package com.deadshot.ai

import com.deadshot.ai.core.media.CreatorAudioMixTrack
import com.deadshot.ai.core.media.CreatorAudioRole
import com.deadshot.ai.core.media.CreatorPcmAudioMixer
import com.deadshot.ai.core.media.CreatorPcmWavReader
import com.deadshot.ai.core.media.CreatorNarrationManifestLoader
import com.deadshot.ai.core.media.CreatorPreviewApproval
import com.deadshot.ai.core.media.CreatorPreviewApprovalStore
import com.deadshot.ai.core.media.CreatorNarrationBeat
import com.deadshot.ai.core.media.CreatorNarrationRole
import com.deadshot.ai.core.media.CreatorTimelineAsset
import com.deadshot.ai.core.media.CreatorTimelineCanvas
import com.deadshot.ai.core.media.CreatorTimelineClip
import com.deadshot.ai.core.media.CreatorTimelineProject
import com.deadshot.ai.core.media.CreatorTimelineProjectCodec
import com.deadshot.ai.core.media.CreatorTimelineProjectStore
import com.deadshot.ai.core.media.CreatorTimelineTrack
import com.deadshot.ai.core.media.CreatorVisualTreatment
import com.deadshot.ai.core.media.CreatorYuv420Converter
import com.deadshot.ai.core.workflow.CreatorProjectDataProtector
import com.deadshot.ai.core.workflow.CreatorYouTubeMetadata
import com.deadshot.ai.core.workflow.CreatorYouTubeChapter
import com.deadshot.ai.core.workflow.CreatorYouTubeVisibility
import com.deadshot.ai.core.workflow.CreatorYouTubePublishApproval
import com.deadshot.ai.core.workflow.CreatorYouTubePublishRequest
import com.deadshot.ai.core.workflow.CreatorYouTubePublishGate
import com.deadshot.ai.core.workflow.sha256
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

class CreatorMediaEngineTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private fun project(title: String = "Frame test"): CreatorTimelineProject =
        CreatorTimelineProject(
            id = "media-test-project",
            title = title,
            canvas = CreatorTimelineCanvas(1920, 1080, 30, 1, 8, 8, 8, 8),
            durationFrames = 90,
            primaryNarratorId = "channel-primary",
            narrationBeats = listOf(
                CreatorNarrationBeat("beat-1", 0, 90, listOf("claim-1"))
            ),
            assets = listOf(
                CreatorTimelineAsset("asset-1", "a".repeat(64), "owner-created:asset-1")
            ),
            clips = listOf(
                CreatorTimelineClip(
                    id = "graphic",
                    track = CreatorTimelineTrack.GRAPHICS,
                    startFrame = 0,
                    durationFrames = 90,
                    beatIds = listOf("beat-1"),
                    claimIds = listOf("claim-1"),
                    visualTreatment = CreatorVisualTreatment.ANIMATED_GRAPHIC,
                    motionDescription = "A data ring grows into view.",
                    headlineText = "THE SCIENCE",
                    supportingText = "A concise visual explanation."
                ),
                CreatorTimelineClip(
                    id = "voice",
                    track = CreatorTimelineTrack.NARRATION,
                    startFrame = 0,
                    durationFrames = 90,
                    beatIds = listOf("beat-1"),
                    voiceProfileId = "channel-primary",
                    narrationRole = CreatorNarrationRole.PRIMARY
                )
            )
        )

    @Test
    fun timelineCodecRoundTripsEveryCurrentClipField() {
        val original = project()
        val decoded = CreatorTimelineProjectCodec.decode(CreatorTimelineProjectCodec.encode(original))
        assertEquals(original, decoded)
    }

    @Test
    fun timelineCodecRejectsUnknownSchemaAndEnumValues() {
        val json = CreatorTimelineProjectCodec.encode(project())
        try {
            CreatorTimelineProjectCodec.decode(json.replace("\"schema_version\":1", "\"schema_version\":99"))
            fail("Unknown schema version should be rejected.")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        try {
            CreatorTimelineProjectCodec.decode(json.replace("\"GRAPHICS\"", "\"UNKNOWN_TRACK\""))
            fail("Unknown enum value should be rejected.")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun encryptedTimelineStoreSavesLoadsAndRestoresVersions() {
        val store = CreatorTimelineProjectStore(temporary.root, TestProtector())
        val first = project("First version")
        val second = first.copy(title = "Second version")
        store.save(first)
        assertEquals(first, store.load(first.id))
        store.save(second)

        val versions = store.listVersions(first.id)
        assertEquals(1, versions.size)
        assertEquals(second, store.load(first.id))
        assertTrue(store.restoreVersion(first.id, versions.single()))
        assertEquals(first, store.load(first.id))
    }

    @Test
    fun corruptEncryptedTimelineIsPreservedWhenSaveFails() {
        val store = CreatorTimelineProjectStore(temporary.root, TestProtector())
        val first = project()
        store.save(first)
        val current = File(File(File(temporary.root, "creator-timelines"), first.id), "current.dscp")
        val corrupt = byteArrayOf(1, 2, 3, 4, 5)
        current.writeBytes(corrupt)

        try {
            store.save(first.copy(title = "Must not overwrite corrupt project"))
            fail("Save must fail closed when the previous timeline cannot be decrypted.")
        } catch (_: Exception) {
            assertTrue(current.readBytes().contentEquals(corrupt))
        }
    }

    @Test
    fun mixerResamplesMonoToStereoWithoutLoadingWholeTrack() {
        val source = File(temporary.root, "narration.wav")
        writePcm16Wav(source, sampleRate = 8_000, channels = 1, samples = ShortArray(80) { 8_000 })
        val output = File(temporary.root, "mixed.wav")
        val result = CreatorPcmAudioMixer().mixToWav(
            tracks = listOf(CreatorAudioMixTrack(source, CreatorAudioRole.NARRATION)),
            destination = output,
            outputSampleRate = 48_000,
            outputChannels = 2
        )

        val format = CreatorPcmWavReader.inspect(output)
        assertEquals(48_000, format.sampleRate)
        assertEquals(2, format.channels)
        assertEquals(480L, result.frameCount)
        assertEquals(10L, result.durationMillis)
        assertEquals(480L * 2L * 2L, format.dataBytes)
    }

    @Test
    fun pcmMixerCancellationDoesNotCommitPartialWavOrLeaveTemporaryFiles() {
        val source = File(temporary.root, "mixer-cancel-source.wav")
        writePcm16Wav(source, 8_000, 1, ShortArray(12_000) { 3_000 })
        val output = File(temporary.root, "mixer-cancelled.wav")
        var checks = 0

        try {
            CreatorPcmAudioMixer().mixToWav(
                tracks = listOf(CreatorAudioMixTrack(source, CreatorAudioRole.NARRATION)),
                destination = output,
                outputSampleRate = 8_000,
                outputChannels = 2,
                checkActive = {
                    checks += 1
                    if (checks == 2) throw java.util.concurrent.CancellationException("cancel PCM mix")
                }
            )
            fail("PCM mixing must stop when the job is cancelled.")
        } catch (_: java.util.concurrent.CancellationException) {
            // expected
        }

        assertFalse("A cancelled mix must not publish a partial WAV.", output.exists())
        assertTrue("The mixer must check cancellation between bounded chunks.", checks >= 2)
        assertTrue(
            "Temporary PCM output must be removed after cancellation.",
            temporary.root.listFiles().orEmpty().none { it.name.endsWith(".part") }
        )
    }

    @Test
    fun peakMasterNormalizesQuietPcmWithoutChangingDurationOrFormat() {
        val source = File(temporary.root, "quiet.wav")
        writePcm16Wav(source, 8_000, 1, ShortArray(8_000) { 4_000 })
        val output = File(temporary.root, "mastered.wav")
        val result = com.deadshot.ai.core.media.CreatorPcmPeakMaster().normalizeToWav(
            source = source, destination = output, targetPeakDbfs = -6.0f
        )
        val format = CreatorPcmWavReader.inspect(output)
        val samples = readPcm16(output, 1)
        assertEquals(8_000L, result.sampleFrames)
        assertEquals(8_000L, format.frameCount)
        assertEquals(8_000, format.sampleRate)
        assertEquals(1, format.channels)
        assertTrue("Quiet input should be raised toward the target peak.", samples[100] in 15_900..16_800)
        assertTrue(result.peakAfter <= 0.51f)
        assertTrue(result.appliedGain > 1f)
    }
    @Test
    fun peakMasterCancellationDoesNotCommitPartialWav() {
        val source = File(temporary.root, "master-source.wav")
        writePcm16Wav(source, 8_000, 1, ShortArray(40_000) { 2_000 })
        val output = File(temporary.root, "cancelled-master.wav")
        var checks = 0
        try {
            com.deadshot.ai.core.media.CreatorPcmPeakMaster().normalizeToWav(
                source = source, destination = output,
                checkActive = { checks += 1; if (checks == 3) throw java.util.concurrent.CancellationException("cancel master") }
            )
            fail("Peak mastering must stop when cancelled.")
        } catch (_: java.util.concurrent.CancellationException) {
            // expected
        }
        assertFalse(output.exists())
        assertTrue(checks >= 3)
        assertTrue(temporary.root.listFiles().orEmpty().none { it.name.endsWith(".part") })
    }

    @Test
    fun peakMasterLeavesDigitalSilenceSilent() {
        val source = File(temporary.root, "silence.wav")
        writePcm16Wav(source, 8_000, 1, ShortArray(800))
        val output = File(temporary.root, "silence-mastered.wav")
        val result = com.deadshot.ai.core.media.CreatorPcmPeakMaster().normalizeToWav(source, output)
        assertEquals(0f, result.peakBefore)
        assertEquals(0f, result.peakAfter)
        assertEquals(1f, result.appliedGain)
        assertTrue(readPcm16(output, 1).all { it.toInt() == 0 })
    }
    @Test
    fun pcmAnalyzerReportsPeakRmsClippingAndSilenceFrames() {
        val source = File(temporary.root, "analysis.wav")
        writePcm16Wav(source, 8_000, 2, shortArrayOf(
            0, 0, 16_384, -16_384, Short.MAX_VALUE, Short.MIN_VALUE, 0, 0
        ))
        val report = com.deadshot.ai.core.media.CreatorPcmAudioAnalyzer().analyze(source)
        assertEquals(8_000, report.sampleRate)
        assertEquals(2, report.channels)
        assertEquals(4L, report.frameCount)
        assertEquals(2L, report.clippedSampleCount)
        assertEquals(2L, report.silentFrameCount)
        assertTrue(report.samplePeak >= 0.999f)
        assertTrue(report.rms > 0f)
    }

    @Test
    fun trustedAssetLibraryImportsHashesAndResolvesPrivateCopy() {
        val source = File(temporary.root, "source.png")
        source.writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6))
        val library = com.deadshot.ai.core.media.CreatorTrustedAssetLibrary(File(temporary.root, "private-assets"))
        val record = library.importAsset(source, "scene-001", "owner-import:camera-roll")
        assertEquals("image/png", record.mimeType)
        assertEquals(6L, record.byteCount)
        assertTrue(library.resolve("scene-001").isFile)
        assertEquals(record.sha256, library.record("scene-001").sha256)
        assertEquals(com.deadshot.ai.core.media.CreatorAssetRights.UNREVIEWED, library.record("scene-001").rights)
        assertEquals("scene-001", library.listRecords().single().id)
    }

    @Test
    fun trustedAssetLibraryRejectsTamperedAssetAndUnprovenRightsClearance() {
        val source = File(temporary.root, "source.mp4")
        source.writeBytes(byteArrayOf(9, 8, 7, 6))
        val library = com.deadshot.ai.core.media.CreatorTrustedAssetLibrary(File(temporary.root, "private-assets"))
        try {
            library.importAsset(source, "scene-002", "owner-import:video", com.deadshot.ai.core.media.CreatorAssetRights.CLEARED_FOR_COMMERCIAL_USE)
            fail("Commercial clearance without license evidence must be rejected.")
        } catch (_: IllegalArgumentException) { }
        library.importAsset(source, "scene-002", "owner-import:video")
        library.setRights("scene-002", com.deadshot.ai.core.media.CreatorAssetRights.CLEARED_FOR_COMMERCIAL_USE, "License receipt #123")
        assertEquals(com.deadshot.ai.core.media.CreatorAssetRights.CLEARED_FOR_COMMERCIAL_USE, library.record("scene-002").rights)
        assertTrue("Explicitly cleared and intact assets should enter the trusted set.", "scene-002" in library.commerciallyClearedAssetIds())
        library.resolve("scene-002").writeBytes(byteArrayOf(1, 1, 1, 1))
        assertFalse("Tampered assets must be removed from the trusted set.", "scene-002" in library.commerciallyClearedAssetIds())
        try {
            library.resolve("scene-002")
            fail("Modified asset must fail checksum verification.")
        } catch (_: IllegalArgumentException) { }
    }

    @Test
    fun researchLedgerRequiresReviewerBeforeClaimEntersTrustedTimelineContext() {
        val root = File(temporary.root, "project-evidence")
        val ledger = com.deadshot.ai.core.media.CreatorResearchEvidenceLedger(root)
        val assets = com.deadshot.ai.core.media.CreatorTrustedAssetLibrary(File(temporary.root, "assets"))
        ledger.savePending("claim-venus-01", "Venus has a dense CO2 atmosphere.", "NASA Venus overview", "https://science.nasa.gov/venus/", "Venus has an extremely dense atmosphere composed mostly of carbon dioxide.")
        assertFalse("Pending claims must not be trusted.", "claim-venus-01" in ledger.timelineTrustContext(assets).verifiedClaimIds)
        ledger.review("claim-venus-01", com.deadshot.ai.core.media.CreatorClaimReviewStatus.VERIFIED, "owner-review", 1_800_000_000_000L)
        assertTrue("Explicitly reviewed claims with evidence should enter the trust context.", "claim-venus-01" in ledger.timelineTrustContext(assets).verifiedClaimIds)
        assertEquals("owner-review", ledger.load("claim-venus-01").reviewedBy)
        assertEquals(1, ledger.listRecords().size)
        assertEquals("claim-venus-01", ledger.listRecords().single().claimId)
    }

    @Test
    fun deliveryPackagerWritesOnlyRequestedFinalArtifacts() {
        fun file(name: String): File = File(temporary.root, name).apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val documentary = file("documentary.mp4")
        val shorts = listOf(file("short1.mp4"), file("short2.mp4"), file("short3.mp4"))
        val videos = listOf(documentary) + shorts
        val qaReceipts = videos.map { video ->
            val hash = java.security.MessageDigest.getInstance("SHA-256").digest(video.readBytes()).joinToString("") { "%02x".format(it) }
            com.deadshot.ai.core.media.CreatorIndependentMediaQaReceipt(video, hash, true, listOf("test"), emptyList())
        }
        val request = com.deadshot.ai.core.media.CreatorDeliveryPackageRequest(
            finalDocumentary = documentary,
            shorts = shorts,
            metadataText = "MAIN DOCUMENTARY\nTitle: Venus\nDescription: ...\nHashtags: ...\nSHORT 1\nSHORT 2\nSHORT 3\nREFERENCES\nNASA",
            thumbnailOptions = listOf(file("thumb1.png"), file("thumb2.png"), file("thumb3.png")),
            videoQaReceipts = qaReceipts
        )
        val output = File(temporary.root, "delivery.zip")
        val receipt = com.deadshot.ai.core.media.CreatorDeliveryPackager().packageFinal(request, output)
        assertTrue(output.isFile)
        assertEquals(8, receipt.entryNames.size)
        java.util.zip.ZipFile(output).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toSet()
            assertEquals(8, names.size)
            assertTrue("documentary/final-documentary.mp4" in names)
            assertTrue("shorts/short-3.mp4" in names)
            assertTrue("metadata-and-references.txt" in names)
            assertTrue("thumbnails/thumbnail-3.png" in names)
            assertFalse(names.any { it.contains("project") || it.endsWith(".part") })
        }
        assertEquals(output.length(), receipt.byteCount)
        assertEquals(64, receipt.sha256.length)
    }

    @Test
    fun independentMediaQaReopensMp4AndChecksActualTrackMetadata() {
        val file = File(temporary.root, "qa-final.mp4").apply { writeBytes(ByteArray(2_048) { it.toByte() }) }
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        val export = com.deadshot.ai.core.media.CreatorMp4ExportResult(
            file = file, sizeBytes = file.length(), sha256 = digest, width = 1920, height = 1080,
            frameRate = 30, durationMillis = 3_000, videoCodec = "video/avc", audioCodec = "audio/mp4a-latm",
            videoEncoder = "test", audioEncoder = "test", audioSampleRate = 48_000, audioChannels = 2,
            audioPeakDbfs = -1.0f, audioRmsDbfs = -18.0f, audioClippedSamples = 0L, audioSilentFrames = 0L
        )
        val probe = com.deadshot.ai.core.media.CreatorVideoMediaProbe {
            com.deadshot.ai.core.media.CreatorVideoFacts(1920, 1080, 3_000, "video/avc", "audio/mp4a-latm", 48_000, 2, 30)
        }
        val trust = com.deadshot.ai.core.media.CreatorTimelineTrustContext(verifiedClaimIds = setOf("claim-1"))
        val report = com.deadshot.ai.core.media.CreatorIndependentMediaQa(probe).inspect(project(), trust, export)
        assertTrue(report.passed)
        assertTrue(report.issues.isEmpty())
        assertTrue(report.checks.any { it.contains("independently confirmed") })
    }

    @Test
    fun mixerCancellationStopsBetweenChunksAndDoesNotCommitPartialOutput() {
        val source = File(temporary.root, "long-narration.wav")
        writePcm16Wav(source, 8_000, 1, ShortArray(12_000) { 6_000 })
        val output = File(temporary.root, "cancelled-mix.wav")
        var checks = 0

        try {
            CreatorPcmAudioMixer().mixToWav(
                tracks = listOf(CreatorAudioMixTrack(source, CreatorAudioRole.NARRATION)),
                destination = output,
                outputSampleRate = 8_000,
                outputChannels = 1,
                checkActive = {
                    checks += 1
                    if (checks == 2) throw java.util.concurrent.CancellationException("Test cancellation")
                }
            )
            fail("Mixer must stop when its caller is cancelled.")
        } catch (_: java.util.concurrent.CancellationException) {
            // expected
        }

        assertFalse("Cancelled mix must not replace/create the destination.", output.exists())
        assertTrue("Cancellation must be checked at least once per chunk.", checks >= 2)
        assertTrue(
            "Temporary partial WAV files must be cleaned up.",
            temporary.root.listFiles().orEmpty().none { it.name.endsWith(".part") }
        )
    }

    @Test
    fun musicIsDuckedOnlyWhileNarrationIsActive() {
        val narration = File(temporary.root, "narration.wav")
        val music = File(temporary.root, "music.wav")
        writePcm16Wav(narration, 8_000, 1, ShortArray(40) { 16_000 })
        writePcm16Wav(music, 8_000, 1, ShortArray(80) { 16_000 })
        val output = File(temporary.root, "ducked.wav")

        CreatorPcmAudioMixer().mixToWav(
            tracks = listOf(
                CreatorAudioMixTrack(narration, CreatorAudioRole.NARRATION),
                CreatorAudioMixTrack(music, CreatorAudioRole.MUSIC)
            ),
            destination = output,
            outputSampleRate = 8_000,
            outputChannels = 1
        )

        val samples = readPcm16(output, 2)
        val whileNarrating = samples[10].toInt()
        val afterNarration = samples[60].toInt()
        assertTrue("Music must be ducked under narration: $whileNarrating", whileNarrating in 17_000..21_000)
        assertTrue("Music should return to normal level after narration: $afterNarration", afterNarration in 15_000..17_000)
    }

    @Test
    fun mixerCombinesMusicAmbienceAndSoundEffectsWithNarration() {
        val narration = File(temporary.root, "layer-narration.wav")
        val music = File(temporary.root, "layer-music.wav")
        val ambience = File(temporary.root, "layer-ambience.wav")
        val soundEffect = File(temporary.root, "layer-sfx.wav")
        writePcm16Wav(narration, 8_000, 1, ShortArray(400) { 2_000 })
        writePcm16Wav(music, 8_000, 1, ShortArray(800) { 5_000 })
        writePcm16Wav(ambience, 8_000, 1, ShortArray(80) { 4_000 })
        writePcm16Wav(soundEffect, 8_000, 1, ShortArray(40) { 6_000 })
        val output = File(temporary.root, "layered-soundtrack.wav")

        CreatorPcmAudioMixer().mixToWav(
            tracks = listOf(
                CreatorAudioMixTrack(narration, CreatorAudioRole.NARRATION),
                CreatorAudioMixTrack(
                    file = music,
                    role = CreatorAudioRole.MUSIC,
                    gain = 1f,
                    fadeInFrames = 100
                ),
                CreatorAudioMixTrack(
                    file = ambience,
                    role = CreatorAudioRole.AMBIENCE,
                    startFrame = 250,
                    gain = 0.5f
                ),
                CreatorAudioMixTrack(
                    file = soundEffect,
                    role = CreatorAudioRole.SOUND_EFFECT,
                    startFrame = 600,
                    gain = 0.5f,
                    fadeOutFrames = 20
                )
            ),
            destination = output,
            outputSampleRate = 8_000,
            outputChannels = 1
        )

        CreatorPcmWavReader(output).use { mixed ->
            assertEquals(800L, mixed.format.frameCount)
            val underNarration = (mixed.sampleAt(250, 0) * 32767f).toInt()
            val afterNarration = (mixed.sampleAt(450, 0) * 32767f).toInt()
            val soundEffectStart = (mixed.sampleAt(620, 0) * 32767f).toInt()
            val soundEffectFade = (mixed.sampleAt(630, 0) * 32767f).toInt()
            assertTrue("Music must be ducked while narration is active and ambience remains audible: $underNarration",
                underNarration in 5_200..5_600)
            assertTrue("Music must return to full gain after narration: $afterNarration",
                afterNarration in 4_800..5_200)
            assertTrue("Offset SFX must mix at its timeline position: $soundEffectStart",
                soundEffectStart in 7_700..8_300)
            assertTrue("SFX fade-out must reduce its level: $soundEffectFade",
                soundEffectFade in 6_200..6_800)
        }
    }

    @Test
    fun mixerAppliesFadeInAndHonoursTimelineOffset() {
        val source = File(temporary.root, "narration.wav")
        writePcm16Wav(source, 8_000, 1, ShortArray(80) { 12_000 })
        val output = File(temporary.root, "fade.wav")
        CreatorPcmAudioMixer().mixToWav(
            listOf(CreatorAudioMixTrack(
                file = source,
                role = CreatorAudioRole.NARRATION,
                startFrame = 10,
                fadeInFrames = 10
            )),
            output,
            outputSampleRate = 8_000,
            outputChannels = 1
        )
        val samples = readPcm16(output, 1)
        assertEquals(90, samples.size)
        assertEquals(0, samples[0].toInt())
        assertEquals(0, samples[10].toInt())
        assertTrue(samples[15] > 5_000)
        assertTrue(samples[20] > 11_000)
    }

    @Test
    fun wavReaderRejectsNonPcmInput() {
        val invalid = File(temporary.root, "empty.wav")
        invalid.writeBytes(ByteArray(44))
        try {
            CreatorPcmWavReader(invalid).close()
            fail("Invalid WAV must be rejected.")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun yuv420ConverterProducesExpectedPlaneSizesAndGrayLevels() {
        val pixels = intArrayOf(
            0xff000000.toInt(), 0xff000000.toInt(),
            0xffffffff.toInt(), 0xffffffff.toInt()
        )
        val planar = CreatorYuv420Converter.convert(
            pixels, 2, 2, CreatorYuv420Converter.FORMAT_PLANAR
        )
        assertEquals(6, planar.size)
        assertEquals(16, planar[0].toInt() and 0xff)
        assertEquals(16, planar[1].toInt() and 0xff)
        assertEquals(235, planar[2].toInt() and 0xff)
        assertEquals(235, planar[3].toInt() and 0xff)
        assertTrue(abs((planar[4].toInt() and 0xff) - 128) <= 1)
        assertTrue(abs((planar[5].toInt() and 0xff) - 128) <= 1)
    }

    @Test
    fun yuv420ConverterRejectsOddDimensionsAndShortInput() {
        try {
            CreatorYuv420Converter.convert(intArrayOf(0), 1, 1, CreatorYuv420Converter.FORMAT_PLANAR)
            fail("Odd YUV420 dimensions must be rejected.")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        try {
            CreatorYuv420Converter.convert(intArrayOf(0), 2, 2, CreatorYuv420Converter.FORMAT_PLANAR)
            fail("Short pixel arrays must be rejected.")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    private class TestProtector : CreatorProjectDataProtector {
        override fun encrypt(plaintext: ByteArray): ByteArray = plaintext.map { (it.toInt() xor 0x5a).toByte() }.toByteArray()
        override fun decrypt(ciphertext: ByteArray): ByteArray = encrypt(ciphertext)
    }

    private fun writePcm16Wav(file: File, sampleRate: Int, channels: Int, samples: ShortArray) {
        val dataBytes = samples.size * 2
        val blockAlign = channels * 2
        val header = ByteArray(44)
        fun ascii(offset: Int, value: String) {
            value.toByteArray(Charsets.US_ASCII).copyInto(header, offset)
        }
        fun u16(offset: Int, value: Int) {
            header[offset] = value.toByte()
            header[offset + 1] = (value shr 8).toByte()
        }
        fun u32(offset: Int, value: Int) {
            for (i in 0..3) header[offset + i] = (value shr (8 * i)).toByte()
        }
        ascii(0, "RIFF")
        u32(4, 36 + dataBytes)
        ascii(8, "WAVE")
        ascii(12, "fmt ")
        u32(16, 16)
        u16(20, 1)
        u16(22, channels)
        u32(24, sampleRate)
        u32(28, sampleRate * blockAlign)
        u16(32, blockAlign)
        u16(34, 16)
        ascii(36, "data")
        u32(40, dataBytes)
        FileOutputStream(file).use { output ->
            output.write(header)
            samples.forEach { value ->
                output.write(value.toInt() and 0xff)
                output.write((value.toInt() shr 8) and 0xff)
            }
        }
    }

    private fun readPcm16(file: File, channels: Int): ShortArray =
        RandomAccessFile(file, "r").use { input ->
            input.seek(40)
            val bytes = ByteArray(4)
            input.readFully(bytes)
            val dataLength = (bytes[0].toLong() and 0xff) or
                ((bytes[1].toLong() and 0xff) shl 8) or
                ((bytes[2].toLong() and 0xff) shl 16) or
                ((bytes[3].toLong() and 0xff) shl 24)
            val sampleCount = (dataLength / 2L).toInt()
            input.seek(44)
            ShortArray(sampleCount).also { result ->
                for (index in result.indices) {
                    val low = input.read()
                    val high = input.read()
                    result[index] = ((high shl 8) or low).toShort()
                }
            }
        }
    @Test
    fun narrationManifestLoadsOnlyHashVerifiedOfflineChunks() {
        val projectsRoot = File(temporary.root, "creator-projects")
        val runDirectory = File(projectsRoot, "narration-test/generated/narration/run-1")
        assertTrue(runDirectory.mkdirs())
        val wave = File(runDirectory, "narration-001.wav")
        writePcm16Wav(wave, 8_000, 1, ShortArray(80) { 1_000 })
        val digest = sha256ForTest(wave)
        val manifest = JSONObject()
            .put("schema_version", 2)
            .put("status", "generated")
            .put("project_id", "narration-test")
            .put("channel_id", "the_cosmic_lens")
            .put("narrator_profile_id", "the_cosmic_lens_primary_narrator_v1")
            .put("voice_lock_policy", "persist exact offline voice and engine per channel; block silent substitution")
            .put("language_tag", "en-US")
            .put("voice_name", "Offline test voice")
            .put("network_required", false)
            .put("files", JSONArray().put(
                JSONObject()
                    .put("index", 1)
                    .put("path", wave.name)
                    .put("characters", 80)
                    .put("size_bytes", wave.length())
                    .put("sha256", digest)
            ))
        File(runDirectory, "narration-manifest.json").writeText(manifest.toString(), Charsets.UTF_8)

        val loaded = CreatorNarrationManifestLoader.loadLatest(projectsRoot, "narration-test")

        assertNotNull(loaded)
        assertEquals("Offline test voice", loaded!!.voiceName)
        assertEquals("the_cosmic_lens", loaded.channelId)
        assertEquals("the_cosmic_lens_primary_narrator_v1", loaded.narratorProfileId)
        assertEquals(1, loaded.chunks.size)
        assertEquals(0L, loaded.chunks.single().startFrame)
        assertEquals(480L, loaded.totalOutputFrames)
    }

    @Test
    fun narrationManifestRejectsModifiedChunk() {
        val projectsRoot = File(temporary.root, "creator-projects")
        val runDirectory = File(projectsRoot, "narration-test/generated/narration/run-1")
        assertTrue(runDirectory.mkdirs())
        val wave = File(runDirectory, "narration-001.wav")
        writePcm16Wav(wave, 8_000, 1, ShortArray(80) { 1_000 })
        val digest = sha256ForTest(wave)
        val manifest = JSONObject()
            .put("schema_version", 1)
            .put("status", "generated")
            .put("project_id", "narration-test")
            .put("language_tag", "en-US")
            .put("voice_name", "Offline test voice")
            .put("network_required", false)
            .put("files", JSONArray().put(
                JSONObject()
                    .put("index", 1)
                    .put("path", wave.name)
                    .put("characters", 80)
                    .put("size_bytes", wave.length())
                    .put("sha256", digest)
            ))
        File(runDirectory, "narration-manifest.json").writeText(manifest.toString(), Charsets.UTF_8)
        wave.appendBytes(byteArrayOf(1, 2, 3))

        assertEquals(null, CreatorNarrationManifestLoader.loadLatest(projectsRoot, "narration-test"))
    }

    @Test
    fun previewApprovalIsEncryptedAndBoundToThePreviewFileHash() {
        val privateProjects = File(temporary.root, "creator-projects")
        val projectId = "approval-test"
        val store = CreatorPreviewApprovalStore(privateProjects, TestProtector())
        val preview = File(privateProjects, "preview-approvals/$projectId/previews/proxy.mp4")
        assertTrue(preview.parentFile!!.mkdirs())
        preview.writeBytes(ByteArray(2_048) { (it % 251).toByte() })
        val approval = CreatorPreviewApproval(
            projectId = projectId,
            timelineSha256 = "a".repeat(64),
            previewFile = preview,
            previewSha256 = sha256ForTest(preview),
            ownerConfirmed = true,
            approvedAtEpochMs = System.currentTimeMillis()
        )

        store.save(approval)
        val loaded = store.load(projectId)

        assertNotNull(loaded)
        assertEquals(approval.previewSha256, loaded!!.previewSha256)
        assertTrue(loaded.ownerConfirmed)
        preview.appendBytes(byteArrayOf(9))
        try {
            store.load(projectId)
            fail("A changed preview must invalidate its approval receipt.")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun youtubePublishRequiresApprovalBoundToExactVideoMetadataAndVisibility() {
        val metadata = CreatorYouTubeMetadata(
            title = "Venus: Earth's Evil Twin",
            description = "A science documentary with verified references.",
            hashtags = listOf("#Venus", "#SpaceScience"),
            tags = listOf("Venus", "planet documentary"),
            chapters = listOf(CreatorYouTubeChapter(0, "The mystery"), CreatorYouTubeChapter(45, "A hostile world")),
            keyPoints = listOf("Venus has an extreme greenhouse atmosphere."),
            categoryId = "27",
            language = "en",
            madeForKids = false,
            thumbnailPath = null
        )
        val approval = CreatorYouTubePublishApproval(
            videoSha256 = "a".repeat(64),
            metadataSha256 = metadata.sha256(),
            visibility = CreatorYouTubeVisibility.PRIVATE,
            approvedAtEpochMillis = System.currentTimeMillis(),
            ownerConfirmed = true
        )
        val request = CreatorYouTubePublishRequest(
            videoPath = "/private/final.mp4",
            videoSha256 = "a".repeat(64),
            metadata = metadata,
            metadataSha256 = metadata.sha256(),
            visibility = CreatorYouTubeVisibility.PRIVATE,
            approval = approval
        )
        assertTrue(CreatorYouTubePublishGate.validate(request).isEmpty())
        val changedMetadata = request.copy(metadataSha256 = "c".repeat(64))
        assertTrue(CreatorYouTubePublishGate.validate(changedMetadata).any { it.contains("approval") })
        val changedVisibility = request.copy(visibility = CreatorYouTubeVisibility.PUBLIC)
        assertTrue(CreatorYouTubePublishGate.validate(changedVisibility).any { it.contains("approval") })
    }

    @Test
    fun youtubeMetadataRejectsInvalidTitleAndNonChronologicalChapters() {
        val metadata = CreatorYouTubeMetadata(
            title = "x".repeat(101),
            description = "Description",
            hashtags = listOf("#valid"),
            tags = emptyList(),
            chapters = listOf(CreatorYouTubeChapter(60, "Later"), CreatorYouTubeChapter(30, "Earlier")),
            keyPoints = emptyList(),
            categoryId = "27",
            language = "en",
            madeForKids = false,
            thumbnailPath = null
        )
        val errors = metadata.validate()
        assertTrue(errors.any { it.contains("100 characters") })
        assertTrue(errors.any { it.contains("chronological") })
    }

    private fun sha256ForTest(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            .joinToString("") { "%02x".format(it) }


}
