package com.deadshot.ai

import com.deadshot.ai.core.audio.ContentRangeParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineAsrRuntimeSafetyTest {
    @Test
    fun parsesValidResumeRange() {
        assertEquals(
            com.deadshot.ai.core.audio.HttpContentRange(1_024L, 9_999L, 12_000L),
            ContentRangeParser.parse("bytes 1024-9999/12000")
        )
    }

    @Test
    fun rejectsUnknownOrMalformedResumeRange() {
        assertNull(ContentRangeParser.parse(""))
        assertNull(ContentRangeParser.parse("bytes */12000"))
        assertNull(ContentRangeParser.parse("items 1024-9999/12000"))
        assertNull(ContentRangeParser.parse("bytes 1024-9999/*"))
    }

    @Test
    fun rejectsRangesOutsideTheDeclaredResource() {
        assertNull(ContentRangeParser.parse("bytes 100-99/12000"))
        assertNull(ContentRangeParser.parse("bytes 100-12000/12000"))
        assertNull(ContentRangeParser.parse("bytes 0-10/0"))
    }

    @Test
    fun validModelResumeMustCoverTheRemainingTailOfThePinnedFile() {
        val parsed = requireNotNull(ContentRangeParser.parse("bytes 1024-11999/12000")) {
            "The valid Content-Range header must parse."
        }
        assertEquals(1_024L, parsed.start)
        assertEquals(11_999L, parsed.end)
        assertEquals(12_000L, parsed.total)
        assertTrue(parsed.end == parsed.total - 1L)
    }

    @Test
    fun parserAcceptsCaseInsensitiveUnitAndSurroundingWhitespace() {
        assertEquals(
            com.deadshot.ai.core.audio.HttpContentRange(0L, 9L, 10L),
            ContentRangeParser.parse("  BYTES 0-9/10  ")
        )
    }
}
