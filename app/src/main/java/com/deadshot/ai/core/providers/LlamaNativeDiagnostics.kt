package com.deadshot.ai.core.providers

/**
 * Reads the bounded warning/error log captured by DEADSHOT's own llama.cpp JNI
 * bridge. The native library is loaded by AiChat before this is called.
 */
internal class LlamaNativeDiagnostics {
    external fun getLastNativeLog(): String
}
