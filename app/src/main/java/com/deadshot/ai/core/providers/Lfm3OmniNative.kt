package com.deadshot.ai.core.providers

/**
 * Thin JNI surface for libmtmd in the app's pinned llama.cpp build.
 * The library is loaded by the existing Arm AIChat inference engine before
 * these methods are called.
 */
class Lfm3OmniNative private constructor() {
    external fun initializeMmproj(mmprojPath: String): Int

    external fun processMediaPrompt(
        mediaPath: String,
        prompt: String,
        maxTokens: Int
    ): String

    companion object {
        val instance: Lfm3OmniNative by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
            Lfm3OmniNative()
        }
    }
}
