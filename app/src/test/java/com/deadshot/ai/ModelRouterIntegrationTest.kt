package com.deadshot.ai

import com.deadshot.ai.core.brain.DeadshotBrain
import com.deadshot.ai.core.brain.DataSensitivity
import com.deadshot.ai.core.brain.ModelProvider
import com.deadshot.ai.core.brain.ModelRequest
import com.deadshot.ai.core.brain.ModelResponse
import com.deadshot.ai.core.brain.ModelRouteResult
import com.deadshot.ai.core.brain.ModelRouter
import com.deadshot.ai.core.audio.requireVoiceMasterBrainReady
import com.deadshot.ai.core.audio.AudioIntelligenceSessionFactory
import com.deadshot.ai.core.audio.validateAudioCaptureStart
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import java.io.Closeable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.runBlocking

class ModelRouterIntegrationTest {

    @Test
    fun providerCanBeConnectedAndDisconnectedAtRuntime() {
        val router = ModelRouter()
        val request = ModelRequest("Explain an ordinary public topic", DataSensitivity.PUBLIC)

        assertTrue(router.route(request) is ModelRouteResult.Unavailable)

        val provider = StubProvider("test-online", supportsPersonalData = false)
        router.replaceProviders(listOf(provider))

        val connected = router.route(request)
        assertTrue(connected is ModelRouteResult.Available)
        assertEquals(provider.id, (connected as ModelRouteResult.Available).provider.id)

        router.replaceProviders(emptyList())
        assertTrue(router.route(request) is ModelRouteResult.Unavailable)
    }

    @Test
    fun confidentialDataNeverRoutesToAnyProvider() {
        val router = ModelRouter(listOf(StubProvider("test", supportsPersonalData = true)))

        val result = router.route(
            ModelRequest("confidential content", DataSensitivity.CONFIDENTIAL)
        )

        assertTrue(result is ModelRouteResult.Unavailable)
    }

    @Test
    fun personalDataRequiresExplicitProviderCapability() {
        val router = ModelRouter(listOf(StubProvider("public-only", supportsPersonalData = false)))

        val result = router.route(
            ModelRequest("personal content", DataSensitivity.PERSONAL)
        )

        assertTrue(result is ModelRouteResult.Unavailable)
        assertFalse(router.configuredProviderIds().isEmpty())
    }

    @Test
    fun confidentialRequestsSelectOnlyReadyLocalProvider() {
        val cloud = StubProvider("cloud", supportsPersonalData = true)
        val local = StubProvider("local", supportsPersonalData = true, isLocal = true)
        val router = ModelRouter(listOf(cloud, local))

        val route = router.route(
            ModelRequest("private information", DataSensitivity.CONFIDENTIAL)
        )

        assertTrue(route is ModelRouteResult.Available)
        assertEquals("local", (route as ModelRouteResult.Available).provider.id)
    }

    @Test
    fun unreadyLocalProviderIsNotSelected() {
        val local = StubProvider("local", supportsPersonalData = true, isLocal = true, isReady = false)
        val cloud = StubProvider("cloud", supportsPersonalData = false)
        val router = ModelRouter(listOf(local, cloud))

        val route = router.route(
            ModelRequest("a public fact", DataSensitivity.PUBLIC)
        )

        assertTrue(route is ModelRouteResult.Available)
        assertEquals("cloud", (route as ModelRouteResult.Available).provider.id)
    }

    @Test
    fun alwaysReadyVoiceRequiresOwnerConsentPermissionAndLoadedLocalBrain() {
        val cloudOnlyBrain = DeadshotBrain(
            modelRouter = ModelRouter(listOf(StubProvider("cloud", supportsPersonalData = true)))
        )
        fun factoryFor(brain: DeadshotBrain) = object : AudioIntelligenceSessionFactory {
            override fun validateBeforeCapture() = requireVoiceMasterBrainReady(brain)
            override suspend fun create(context: Context, scope: CoroutineScope): Closeable? = null
        }
        val cloudFactory = factoryFor(cloudOnlyBrain)

        assertTrue(runCatching {
            validateAudioCaptureStart(false, true, cloudFactory)
        }.exceptionOrNull()?.message?.contains("disabled by the owner") == true)
        assertTrue(runCatching {
            validateAudioCaptureStart(true, false, cloudFactory)
        }.exceptionOrNull()?.message?.contains("Microphone permission") == true)
        assertTrue(runCatching {
            validateAudioCaptureStart(true, true, null)
        }.exceptionOrNull()?.message?.contains("not initialized") == true)
        assertTrue(runCatching {
            validateAudioCaptureStart(true, true, cloudFactory)
        }.exceptionOrNull() is IllegalStateException)

        val localBrain = DeadshotBrain(
            modelRouter = ModelRouter(listOf(
                StubProvider("local", supportsPersonalData = true, isLocal = true)
            ))
        )
        validateAudioCaptureStart(true, true, factoryFor(localBrain))
    }

    @Test
    fun brainPrefersLocalProviderWhenBothAreReady() = runBlocking {
        val local = StubProvider("local", supportsPersonalData = true, isLocal = true)
        val cloud = StubProvider("cloud", supportsPersonalData = false)
        val brain = DeadshotBrain(modelRouter = ModelRouter(listOf(local, cloud)))

        val response = brain.generate(ModelRequest("public request", DataSensitivity.PUBLIC)).getOrThrow()

        assertEquals("local", response.providerId)
    }

    @Test
    fun brainFallsBackToOnlineProviderOnlyAfterLocalFailureForPublicData() = runBlocking {
        val local = StubProvider(
            "local", supportsPersonalData = true, isLocal = true, failureMessage = "local inference failed"
        )
        val cloud = StubProvider("cloud", supportsPersonalData = false)
        val brain = DeadshotBrain(modelRouter = ModelRouter(listOf(local, cloud)))

        val response = brain.generate(ModelRequest("public request", DataSensitivity.PUBLIC)).getOrThrow()

        assertEquals("cloud", response.providerId)
    }

    @Test
    fun brainDoesNotWidenPersonalDataPermissionDuringFallback() = runBlocking {
        val local = StubProvider(
            "local", supportsPersonalData = true, isLocal = true, isReady = false
        )
        val cloud = StubProvider("cloud", supportsPersonalData = false)
        val brain = DeadshotBrain(modelRouter = ModelRouter(listOf(local, cloud)))

        val result = brain.generate(ModelRequest("personal request", DataSensitivity.PERSONAL))

        assertTrue(result.isFailure)
    }

    @Test
    fun failedLocalConfidentialRequestNeverFallsBackToCloud() = runBlocking {
        val local = StubProvider(
            "local", supportsPersonalData = true, isLocal = true, failureMessage = "local inference failed"
        )
        val cloud = StubProvider("cloud", supportsPersonalData = true)
        val brain = DeadshotBrain(modelRouter = ModelRouter(listOf(local, cloud)))

        val result = brain.generate(ModelRequest("confidential request", DataSensitivity.CONFIDENTIAL))

        assertTrue(result.isFailure)
        assertEquals(0, cloud.generateCalls)
    }

    @Test
    fun duplicateProviderIdsAreRejected() {
        val router = ModelRouter()
        val first = StubProvider("duplicate", supportsPersonalData = false)
        val second = StubProvider("duplicate", supportsPersonalData = true)

        try {
            router.replaceProviders(listOf(first, second))
            throw AssertionError("Duplicate provider IDs should be rejected.")
        } catch (_: IllegalArgumentException) {
            // Expected fail-closed behavior.
        }
    }

    private class StubProvider(
        override val id: String,
        override val supportsPersonalData: Boolean,
        override val isLocal: Boolean = false,
        override val isReady: Boolean = true,
        private val failureMessage: String? = null
    ) : ModelProvider {
        var generateCalls: Int = 0
            private set

        override suspend fun generate(request: ModelRequest): Result<ModelResponse> {
            generateCalls += 1
            return failureMessage?.let { Result.failure(IllegalStateException(it)) }
                ?: Result.success(ModelResponse("stub response", id))
        }
    }
}
