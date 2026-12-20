package com.deadshot.ai.core.audio

import android.content.Context

/** Explicit, persisted owner preference. Environmental monitoring is disabled by default. */
object AudioMonitoringPreferences {
    private const val PREFS = "deadshot_audio_preferences"
    private const val KEY_ENVIRONMENT_MONITORING = "environment_monitoring_enabled"

    fun isEnvironmentMonitoringEnabled(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENVIRONMENT_MONITORING, false)

    fun setEnvironmentMonitoringEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENVIRONMENT_MONITORING, enabled)
            .apply()
    }
}
