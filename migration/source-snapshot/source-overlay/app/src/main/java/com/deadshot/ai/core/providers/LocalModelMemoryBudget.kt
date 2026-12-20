package com.deadshot.ai.core.providers

/**
 * Shared mobile RAM estimate for the mmap-backed, CPU-only Qwen text profile.
 * GGUF file length is not resident RAM. mmap allows model pages to remain
 * file-backed/reclaimable; add a small working-set allowance and reserve 256 MiB
 * for context, native runtime and OS headroom. Native allocation remains the
 * final authority, so this estimate cannot guarantee every Android firmware.
 */
internal object LocalModelMemoryBudget {
    private const val MIB = 1024L * 1024L
    private const val MINIMUM_AVAILABLE_RAM_BYTES = 1_400L * MIB
    private const val RUNTIME_HEADROOM_BYTES = 256L * MIB
    private const val VISION_RUNTIME_HEADROOM_BYTES = 384L * MIB
    private const val MINIMUM_ADDITIONAL_VISION_RAM_BYTES = 640L * MIB
    private const val WEIGHT_WORKING_SET_DIVISOR = 16L

    fun requiredRamBytes(modelBytes: Long): Long {
        require(modelBytes > 0L) { "Model file size must be positive." }
        val workingSetOverhead = modelBytes / WEIGHT_WORKING_SET_DIVISOR
        return maxOf(
            MINIMUM_AVAILABLE_RAM_BYTES,
            Math.addExact(Math.addExact(modelBytes, workingSetOverhead), RUNTIME_HEADROOM_BYTES)
        )
    }

    /** Extra RAM needed after the text model is already resident/memory-mapped. */
    fun requiredAdditionalVisionRamBytes(projectorBytes: Long): Long {
        require(projectorBytes > 0L) { "Vision projector size must be positive." }
        val workingSetOverhead = projectorBytes / WEIGHT_WORKING_SET_DIVISOR
        return maxOf(
            MINIMUM_ADDITIONAL_VISION_RAM_BYTES,
            Math.addExact(Math.addExact(projectorBytes, workingSetOverhead), VISION_RUNTIME_HEADROOM_BYTES)
        )
    }
}
