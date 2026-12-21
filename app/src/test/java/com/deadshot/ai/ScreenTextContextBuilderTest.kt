package com.deadshot.ai

import com.deadshot.ai.core.device.ScreenTextContextBuilder
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenTextContextBuilderTest {
    @Test
    fun mergesAccessibilityAndOcrAndRemovesDuplicateLines() {
        val result = ScreenTextContextBuilder.build(
            accessibilityText = "Home\nSettings\nBattery",
            ocrText = "Home\nSettings\nWi-Fi"
        )
        assertTrue(result.contains("ACCESSIBILITY TREE"))
        assertTrue(result.contains("ON-DEVICE OCR"))
        assertTrue(result.contains("Wi-Fi"))
        assertEqualsOne("Home", result)
    }

    @Test
    fun redactsPasswordAndFollowingValueLines() {
        val result = ScreenTextContextBuilder.build(
            accessibilityText = "Email\nPassword\nsecret123\nContinue",
            ocrText = null
        )
        assertFalse(result.contains("secret123"))
        assertTrue(result.contains("[Sensitive field hidden]"))
        assertTrue(result.contains("Continue"))
    }

    private fun assertEqualsOne(value: String, actual: String) {
        assertTrue(actual.split(value).size - 1 == 1)
    }
}
