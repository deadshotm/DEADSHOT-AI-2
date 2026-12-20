package com.deadshot.ai.core.providers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalModelMemoryBudgetTest {
    private val mib = 1024L * 1024L

    @Test
    fun qwen1251MiBModelFitsThe1700MiBAvailableRamExample() {
        val modelBytes = 1_251L * mib
        val required = LocalModelMemoryBudget.requiredRamBytes(modelBytes)
        assertEquals(modelBytes + modelBytes / 16L + 256L * mib, required)
        assertTrue(1_700L * mib >= required)
    }

    @Test
    fun minimumFloorProtectsSmallerModels() {
        assertEquals(1_400L * mib, LocalModelMemoryBudget.requiredRamBytes(900L * mib))
    }

    @Test
    fun optionalVisionUsesOnlyIncrementalBudgetAfterTextModelIsLoaded() {
        val textOnly = LocalModelMemoryBudget.requiredRamBytes(1_251L * mib)
        val additionalVision = LocalModelMemoryBudget.requiredAdditionalVisionRamBytes(360L * mib)
        assertTrue(textOnly > additionalVision)
        assertTrue(additionalVision > 640L * mib)
        assertTrue(additionalVision < 1_000L * mib)
    }
}
