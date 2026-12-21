package com.deadshot.ai

import com.deadshot.ai.core.media.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class CreatorTimelineAudioTrackResolverTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun resolvesLicensedMusicWithCorrectOffsetGainAndFades() {
        val f = fixture(CreatorAssetRights.CLEARED_FOR_COMMERCIAL_USE)
        val stem = CreatorTimelineAudioTrackResolver.resolve(f.project, f.library).single()
        assertEquals("music-bed", stem.clipId)
        assertEquals(CreatorAudioRole.MUSIC, stem.role)
        assertEquals(48_000L, stem.track.startFrame)
        assertEquals(4_800L, stem.track.fadeInFrames)
        assertEquals(9_600L, stem.track.fadeOutFrames)
        assertEquals(240_000L, stem.track.maxDurationFrames)
        assertEquals(0.33f, stem.track.gain, 0.0001f)
        assertTrue(stem.track.file.isFile)
    }

    @Test fun refusesAudioWithoutCommercialRightsEvidence() {
        val f = fixture(CreatorAssetRights.UNREVIEWED)
        val error = assertThrows(IllegalArgumentException::class.java) {
            CreatorTimelineAudioTrackResolver.resolve(f.project, f.library)
        }
        assertTrue(error.message.orEmpty().contains("not cleared for commercial use"))
    }

    @Test fun refusesTimelineAssetWithDifferentProvenance() {
        val f = fixture(CreatorAssetRights.CLEARED_FOR_COMMERCIAL_USE)
        val project = f.project.copy(assets = listOf(f.project.assets.single().copy(sourceReference = "different-source")))
        val error = assertThrows(IllegalArgumentException::class.java) {
            CreatorTimelineAudioTrackResolver.resolve(project, f.library)
        }
        assertTrue(error.message.orEmpty().contains("provenance/hash"))
    }

    private data class Fixture(val library: CreatorTrustedAssetLibrary, val project: CreatorTimelineProject)
    private fun fixture(rights: CreatorAssetRights): Fixture {
        val library = CreatorTrustedAssetLibrary(temporary.newFolder("audio-assets"))
        val source = File(temporary.root, "music.wav")
        writeWave(source, ShortArray(8_000) { 700 })
        val record = library.importAsset(source, "music-asset", "test-fixture:licensed-source", rights,
            if (rights == CreatorAssetRights.CLEARED_FOR_COMMERCIAL_USE) "Test licence evidence" else null)
        return Fixture(library, CreatorTimelineProject(
            id = "audio-project", title = "Audio resolver test",
            canvas = CreatorTimelineCanvas(1920, 1080, 30, 1), durationFrames = 300,
            primaryNarratorId = "primary-voice", narrationBeats = emptyList(),
            assets = listOf(CreatorTimelineAsset(record.id, record.sha256, record.sourceReference)),
            clips = listOf(CreatorTimelineClip(
                id = "music-bed", track = CreatorTimelineTrack.MUSIC, startFrame = 30,
                durationFrames = 150, assetIds = listOf(record.id), audioGain = 1.5f,
                audioFadeInFrames = 3, audioFadeOutFrames = 6
            ))
        ))
    }

    private fun writeWave(file: File, samples: ShortArray) {
        RandomAccessFile(file, "rw").use { out ->
            out.writeBytes("RIFF"); out.writeIntLE(36 + samples.size * 2); out.writeBytes("WAVEfmt ")
            out.writeIntLE(16); out.writeShortLE(1); out.writeShortLE(1); out.writeIntLE(8_000)
            out.writeIntLE(16_000); out.writeShortLE(2); out.writeShortLE(16)
            out.writeBytes("data"); out.writeIntLE(samples.size * 2); samples.forEach { out.writeShortLE(it.toInt()) }
        }
    }
    private fun RandomAccessFile.writeIntLE(v: Int) {
        write(v and 255); write((v ushr 8) and 255); write((v ushr 16) and 255); write((v ushr 24) and 255)
    }
    private fun RandomAccessFile.writeShortLE(v: Int) { write(v and 255); write((v ushr 8) and 255) }
}
