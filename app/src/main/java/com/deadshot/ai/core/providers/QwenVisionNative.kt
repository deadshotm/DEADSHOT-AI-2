package com.deadshot.ai.core.providers

/**
 * JNI interface for the selected Qwen3.5-2B vision projector.
 * The model and Q8_0 mmproj are initialized together through llama.cpp/libmtmd.
 */
class QwenVisionNative private constructor() {
    external fun initializeProjector(projectorPath: String): Int
    external fun releaseProjector()

    external fun processImagePrompt(
        imagePath: String,
        prompt: String,
        maxTokens: Int
    ): String

    companion object {
        val instance: QwenVisionNative by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
            QwenVisionNative()
        }
    }
}
