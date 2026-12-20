package com.deadshot.ai.core.audio

import android.content.Context
import android.content.Intent
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Explicit owner-action entry points for the visible microphone foreground service. */
object AudioCaptureController {
    @Volatile
    var isActive: Boolean = false
        private set

    private val mutableActiveState = MutableStateFlow(false)
    /** Observable source of truth shared by Chat and Security screens. */
    val activeState: StateFlow<Boolean> = mutableActiveState.asStateFlow()

    internal fun markActive(active: Boolean) {
        isActive = active
        mutableActiveState.value = active
    }

    fun start(context: Context) {
        val intent = Intent(context, DeadshotAudioCaptureService::class.java)
            .setAction(DeadshotAudioCaptureService.ACTION_START)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
        else context.startService(intent)
    }

    fun stop(context: Context) {
        markActive(false)
        AudioUiStateStore.idle("Microphone listening stopped by owner.")
        context.stopService(Intent(context, DeadshotAudioCaptureService::class.java))
    }
}
