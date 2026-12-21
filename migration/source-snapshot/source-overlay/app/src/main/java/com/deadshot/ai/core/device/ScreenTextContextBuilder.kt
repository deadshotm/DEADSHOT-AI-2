package com.deadshot.ai.core.device

/**
 * Bounded, deterministic text preparation for the Android Native Screen Reader.
 * No image pixels or raw screenshots are passed into the Master Brain.
 */
object ScreenTextContextBuilder {
    private const val MAX_OUTPUT_CHARS = 4_500
    private val sensitiveLabel = Regex(
        "(?i)(password|passcode|one[- ]?time|otp|verification code|security code|cvv|card number|পাসওয়ার্ড|পাসওয়ার্ড|ওটিপি|পিন|ভেরিফিকেশন কোড)"
    )

    fun build(accessibilityText: String?, ocrText: String?): String {
        val accessibility = redactSensitiveLines(accessibilityText.orEmpty())
        val ocr = redactSensitiveLines(ocrText.orEmpty())
        val seen = LinkedHashSet<String>()
        val sections = buildList {
            if (accessibility.isNotBlank()) {
                val unique = uniqueLines(accessibility, seen)
                if (unique.isNotBlank()) add("ACCESSIBILITY TREE (foreground window):\n$unique")
            }
            if (ocr.isNotBlank()) {
                val unique = uniqueLines(ocr, seen)
                if (unique.isNotBlank()) add("ON-DEVICE OCR (single approved frame):\n$unique")
            }
        }
        return sections.joinToString("\n\n").take(MAX_OUTPUT_CHARS)
    }

    private fun uniqueLines(source: String, seen: MutableSet<String>): String =
        source.lineSequence()
            .map(String::trim)
            .filter(String::isNotEmpty)
            .filter { seen.add(it.lowercase()) }
            .joinToString("\n")

    private fun redactSensitiveLines(source: String): String {
        val result = ArrayList<String>()
        var redactFollowingValue = false
        for (line in source.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            if (sensitiveLabel.containsMatchIn(trimmed)) {
                result += "[Sensitive field hidden]"
                redactFollowingValue = true
            } else if (redactFollowingValue) {
                result += "[Possible secret value hidden]"
                redactFollowingValue = false
            } else {
                result += trimmed
            }
        }
        return result.joinToString("\n")
    }
}
