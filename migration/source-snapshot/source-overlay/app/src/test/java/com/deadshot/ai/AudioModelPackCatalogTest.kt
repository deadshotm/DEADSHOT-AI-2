package com.deadshot.ai

import com.deadshot.ai.core.audio.AudioModelPackCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioModelPackCatalogTest {
    @Test
    fun wakeWordPackIsPinnedAndEnglishOnly() {
        val pack = AudioModelPackCatalog.find(AudioModelPackCatalog.WAKE_WORD_ID)
        assertNotNull(pack)
        assertEquals("en", pack?.language)
        assertTrue(pack?.requiresArchiveExtraction == true)
        assertEquals(1, pack?.assets?.size)
        assertEquals(64, pack?.assets?.firstOrNull()?.sha256?.length)
    }

    @Test
    fun soundTaggingModelIsPinnedAndLabelsAreNotMisrepresentedAsVerified() {
        val pack = AudioModelPackCatalog.find(AudioModelPackCatalog.SOUND_TAGGING_ID)
        assertNotNull(pack)
        val model = pack?.assets?.firstOrNull { it.fileName == "model.int8.onnx" }
        val labels = pack?.assets?.firstOrNull { it.fileName == "class_labels_indices.csv" }
        assertEquals(27_038_066L, model?.sizeBytes)
        assertEquals(64, model?.sha256?.length)
        // The label digest has not been pinned yet; installer must keep this pack unverified.
        assertEquals(null, labels?.sha256)
        assertEquals(40, labels?.gitBlobSha1?.length)
        assertTrue(AudioModelPackCatalog.monitoredSoundLabels.contains("Knock"))
        assertTrue(AudioModelPackCatalog.monitoredSoundLabels.contains("Vehicle horn, car horn, honking"))
    }

    @Test
    fun sileroVadPackUsesPinnedSherpaReleaseSizeAndSha256() {
        val pack = AudioModelPackCatalog.find(AudioModelPackCatalog.SILERO_VAD_ID)
        assertNotNull(pack)
        val asset = pack?.assets?.single()
        assertEquals("silero_vad.onnx", asset?.fileName)
        assertEquals(643_854L, asset?.sizeBytes)
        assertEquals(
            "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6",
            asset?.sha256,
        )
        assertTrue(asset?.url?.endsWith("/silero_vad.onnx") == true)
    }

    @Test
    fun unknownModelPackIsRejected() {
        assertEquals(null, AudioModelPackCatalog.find("unknown"))
    }
}
