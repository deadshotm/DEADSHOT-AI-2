package com.deadshot.ai.core.workflow

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Google Identity OAuth session. Access tokens remain in memory; no refresh token or client secret is stored on-device. */
class GoogleYouTubeOAuthSession(context: Context) : CreatorYouTubeOAuthSession {
    private val appContext = context.applicationContext
    private val consentPreferences = appContext.getSharedPreferences("deadshot_youtube_oauth_consent", Context.MODE_PRIVATE)
    @Volatile private var token: String? = null
    @Volatile private var connected: Boolean = false
    @Volatile private var scopes: Set<String> = emptySet()
    @Volatile private var tokenExpiresAtMillis: Long = 0L

    val connectedState = androidx.compose.runtime.mutableStateOf(false)
    val statusState = androidx.compose.runtime.mutableStateOf("NOT CONNECTED")

    init {
        // Persist consent scope names only (never access/refresh tokens). This lets a
        // WorkManager process re-request a short-lived token silently after process death.
        scopes = consentPreferences.getStringSet(PREF_GRANTED_SCOPES, emptySet()).orEmpty().toSet()
        connected = scopes.contains(SCOPE_YOUTUBE_READ)
        connectedState.value = connected
        statusState.value = if (connected) "CONSENT REMEMBERED · TOKEN WILL BE REFRESHED WHEN NEEDED" else "NOT CONNECTED"
    }

    fun beginAuthorization(activity: Activity, launcher: ActivityResultLauncher<IntentSenderRequest>) {
        statusState.value = "REQUESTING GOOGLE PERMISSION"
        Identity.getAuthorizationClient(activity).authorize(buildRequest())
            .addOnSuccessListener { result ->
                if (result.hasResolution()) {
                    val pending = result.pendingIntent
                    if (pending == null) {
                        statusState.value = "AUTHORIZATION NEEDS USER ACTION"
                    } else {
                        runCatching {
                            launcher.launch(IntentSenderRequest.Builder(pending.intentSender).build())
                        }.onFailure { statusState.value = "AUTHORIZATION COULD NOT OPEN: ${it.message}" }
                    }
                } else {
                    accept(result.accessToken, result.grantedScopes)
                }
            }
            .addOnFailureListener { error ->
                statusState.value = "GOOGLE AUTHORIZATION FAILED: ${error.message ?: "Unknown error"}"
                connectedState.value = false
            }
    }

    fun completeAuthorization(activity: Activity, data: Intent?): Boolean {
        if (data == null) {
            statusState.value = "GOOGLE AUTHORIZATION CANCELLED"
            connectedState.value = false
            connected = false
            return false
        }
        return runCatching {
            val result = Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data)
            check(!result.hasResolution()) { "Google authorization did not complete." }
            accept(result.accessToken, result.grantedScopes)
            connectedState.value
        }.getOrElse { error ->
            token = null
            scopes = emptySet()
            tokenExpiresAtMillis = 0L
            connectedState.value = false
            connected = false
            statusState.value = "GOOGLE AUTHORIZATION FAILED: ${error.message ?: "Unknown error"}"
            false
        }
    }

    fun disconnectLocalSession() {
        token = null
        scopes = emptySet()
        tokenExpiresAtMillis = 0L
        connectedState.value = false
        connected = false
        consentPreferences.edit().remove(PREF_GRANTED_SCOPES).apply()
        statusState.value = "NOT CONNECTED"
    }

    override suspend fun accessToken(): String? = withContext(Dispatchers.IO) {
        val current = token
        if (!current.isNullOrBlank() && System.currentTimeMillis() < tokenExpiresAtMillis) {
            return@withContext current
        }
        check(scopes.isNotEmpty()) { "Connect your Google/YouTube account in DEADSHOT Security settings first." }
        val result = Tasks.await(Identity.getAuthorizationClient(appContext).authorize(buildRequest()))
        check(!result.hasResolution()) {
            "Google needs renewed consent. Open DEADSHOT Security and reconnect YouTube."
        }
        accept(result.accessToken, result.grantedScopes)
        token?.takeIf(String::isNotBlank)
    }

    override suspend fun grantedScopes(): Set<String> = scopes
    override suspend fun isConnected(): Boolean = scopes.contains(SCOPE_YOUTUBE_READ) && connected

    private fun accept(accessToken: String?, grantedScopes: List<String>?) {
        val granted = grantedScopes.orEmpty().toSet()
        consentPreferences.edit().putStringSet(PREF_GRANTED_SCOPES, granted.toSet()).apply()
        val received = accessToken?.takeIf(String::isNotBlank)
        if (received == null || SCOPE_YOUTUBE_READ !in granted) {
            token = null
            scopes = granted
            tokenExpiresAtMillis = 0L
            connectedState.value = false
            connected = false
            statusState.value = "CONNECTED PERMISSIONS INCOMPLETE — GRANT YOUTUBE READ ACCESS"
            return
        }
        token = received
        scopes = granted
        // Google access tokens are short-lived; reacquire through authorize() before expiry.
        tokenExpiresAtMillis = System.currentTimeMillis() + TOKEN_LIFETIME_MILLIS
        connectedState.value = true
        connected = true
        statusState.value = "CONNECTED · ${granted.size} PERMISSIONS GRANTED"
    }

    private fun buildRequest() = AuthorizationRequest.builder()
        .setRequestedScopes(REQUESTED_SCOPES)
        .build()

    private companion object {
        const val SCOPE_YOUTUBE_READ = "https://www.googleapis.com/auth/youtube.readonly"
        const val TOKEN_LIFETIME_MILLIS = 55L * 60L * 1000L
        const val PREF_GRANTED_SCOPES = "granted_scope_names"
        val REQUESTED_SCOPES = listOf(
            Scope(SCOPE_YOUTUBE_READ),
            Scope("https://www.googleapis.com/auth/youtube.upload"),
            Scope("https://www.googleapis.com/auth/youtube"),
            Scope("https://www.googleapis.com/auth/yt-analytics.readonly")
        )
    }
}
