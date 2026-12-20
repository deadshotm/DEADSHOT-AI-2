package com.deadshot.ai

import android.media.MediaCodec
import android.media.MediaExtractor
import com.deadshot.ai.core.media.mapExtractorSampleFlagsToCodecBufferFlags
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidCreatorMp4MuxerFlagsTest {
    @Test
    fun clearSampleHasNoCodecFlags() {
        assertEquals(0, mapExtractorSampleFlagsToCodecBufferFlags(0))
    }

    @Test
    fun extractorSyncFlagMapsToCodecKeyFrameFlag() {
        assertEquals(
            MediaCodec.BUFFER_FLAG_KEY_FRAME,
            mapExtractorSampleFlagsToCodecBufferFlags(MediaExtractor.SAMPLE_FLAG_SYNC)
        )
    }

    @Test
    fun partialFrameFlagMapsToCodecPartialFrameFlag() {
        assertEquals(
            MediaCodec.BUFFER_FLAG_PARTIAL_FRAME,
            mapExtractorSampleFlagsToCodecBufferFlags(MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME)
        )
    }

    @Test
    fun syncAndPartialFlagsAreTranslatedIndependently() {
        val input = MediaExtractor.SAMPLE_FLAG_SYNC or MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME
        val expected = MediaCodec.BUFFER_FLAG_KEY_FRAME or MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
        assertEquals(expected, mapExtractorSampleFlagsToCodecBufferFlags(input))
    }

    @Test(expected = IOException::class)
    fun encryptedSamplesAreRejectedInsteadOfCopiedAsClearMp4() {
        mapExtractorSampleFlagsToCodecBufferFlags(MediaExtractor.SAMPLE_FLAG_ENCRYPTED)
    }

    @Test(expected = IOException::class)
    fun unknownExtractorFlagsAreRejected() {
        mapExtractorSampleFlagsToCodecBufferFlags(Int.MIN_VALUE)
    }
}
