package com.deadshot.ai

import com.deadshot.ai.core.media.CreatorTimelineDataVisualDraftParser
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class CreatorTimelineDataVisualDraftParserTest {
    @Test
    fun parsesChartRowsWithoutChangingSourceValues() {
        val actual = CreatorTimelineDataVisualDraftParser.parseChartRows(
            "Surface,735.0\nCloud layer,390.5\nUpper,1.25"
        )
        assertEquals(3, actual.size)
        assertEquals("Surface", actual[0].label)
        assertEquals(735.0, actual[0].value, 0.0)
        assertEquals(390.5, actual[1].value, 0.0)
    }

    @Test
    fun parsesDecimalDegreeCoordinateRows() {
        val actual = CreatorTimelineDataVisualDraftParser.parseMapRows(
            "Entry,12.1,45.2\nPeak,14.3,46.8"
        )
        assertEquals(2, actual.size)
        assertEquals(12.1, actual[0].latitude, 0.0)
        assertEquals(46.8, actual[1].longitude, 0.0)
    }

    @Test
    fun rejectsDuplicateLabelsMalformedRowsAndNonFiniteValues() {
        expectInvalid { CreatorTimelineDataVisualDraftParser.parseChartRows("A,1\nA,2") }
        expectInvalid { CreatorTimelineDataVisualDraftParser.parseChartRows("A,NaN\nB,2") }
        expectInvalid { CreatorTimelineDataVisualDraftParser.parseChartRows("only-one-column") }
    }

    @Test
    fun rejectsOutOfRangeAndDuplicateMapCoordinates() {
        expectInvalid { CreatorTimelineDataVisualDraftParser.parseMapRows("A,91,10\nB,10,20") }
        expectInvalid { CreatorTimelineDataVisualDraftParser.parseMapRows("A,10,20\nA,11,21") }
    }

    private fun expectInvalid(block: () -> Unit) {
        try {
            block()
            fail("Invalid source data should be rejected.")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}
