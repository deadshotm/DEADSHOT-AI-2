package com.deadshot.ai

import android.content.Context
import com.deadshot.ai.core.brain.DeadshotBrain
import com.deadshot.ai.core.brain.KnowledgeAugmentingProvider
import com.deadshot.ai.core.brain.ModelProvider
import com.deadshot.ai.core.brain.ModelRequest
import com.deadshot.ai.core.brain.DataSensitivity
import com.deadshot.ai.core.brain.ProviderMode
import com.deadshot.ai.core.brain.TaskOrchestrator
import com.deadshot.ai.core.brain.EncryptedTaskExecutionJournal
import com.deadshot.ai.core.models.BundledModelAssets
import com.deadshot.ai.core.audio.BundledTtsAssets
import com.deadshot.ai.core.audio.AndroidPlatformNarrationEngine
import com.deadshot.ai.core.audio.OfflineAsrRuntime
import com.deadshot.ai.core.audio.AudioModelPackInstaller
import com.deadshot.ai.core.audio.AudioIntelligenceServiceBridge
import com.deadshot.ai.core.audio.DeadshotAudioSessionFactory
import com.deadshot.ai.core.brain.ModelRouter
import com.deadshot.ai.core.knowledge.LocalKnowledgeContextProvider
import com.deadshot.ai.core.providers.GeminiConfigurationStore
import com.deadshot.ai.core.providers.GeminiInteractionsProvider
import com.deadshot.ai.core.providers.LocalLlamaProvider
import com.deadshot.ai.core.providers.LocalLlamaRuntime
import com.deadshot.ai.core.skills.SkillRegistry
import com.deadshot.ai.core.skills.LocalKnowledgeLookupSkill
import com.deadshot.ai.core.skills.ProfessionalSkillCatalog
import com.deadshot.ai.core.skills.SkillReadiness
import com.deadshot.ai.core.skills.ProfessionalSkillRegistrar
import com.deadshot.ai.core.skills.OpenScholarlyResearchSkill
import com.deadshot.ai.core.skills.CreatorVoiceoverSkill
import com.deadshot.ai.core.skills.CreatorTimelineMaterializerSkill
import com.deadshot.ai.core.skills.CreatorVideoEditorSkill
import com.deadshot.ai.core.skills.CreatorSoundDesignerSkill
import com.deadshot.ai.core.media.CreatorTimelineProjectStore
import com.deadshot.ai.core.media.CreatorPreviewArtifactStore
import com.deadshot.ai.core.workflow.AndroidKeystoreCreatorProjectDataProtector
import com.deadshot.ai.core.workflow.GoogleYouTubeOAuthSession
import com.deadshot.ai.core.workflow.CreatorYouTubeApiClient
import com.deadshot.ai.core.workflow.CreatorYouTubeChannelManager
import com.deadshot.ai.core.workflow.CreatorYouTubePublishJobStore
import com.deadshot.ai.core.workflow.CreatorYouTubeResumableUploadEngine
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import com.deadshot.ai.core.research.OpenScholarlyResearchRepository
import com.deadshot.ai.core.research.CreatorLiveIntelligenceRepository

/** Wires the local text Master Brain, local memory/knowledge, optional Gemini Cloud and shared audio intelligence. */
class DeadshotRuntime(context: Context) {
    val configuration = GeminiConfigurationStore(context.applicationContext)
    val liveIntelligence = CreatorLiveIntelligenceRepository()
    val youtubeOAuthSession = GoogleYouTubeOAuthSession(context.applicationContext)
    val youtubePublishJobStore = CreatorYouTubePublishJobStore(
        File(context.filesDir, "creator-projects"),
        AndroidKeystoreCreatorProjectDataProtector()
    )
    val youtubeApiClient = CreatorYouTubeApiClient(
        session = youtubeOAuthSession,
        publishJobs = youtubePublishJobStore
    )
    val youtubeChannelManager: CreatorYouTubeChannelManager = youtubeApiClient
    /** Same chunked coordinator is used by channel-manager uploads and exposed to Creator tools. */
    val youtubeResumableUploadEngine = youtubeApiClient.resumableUploadEngine
    val localKnowledge = LocalKnowledgeContextProvider(context.applicationContext)
    val modelAssets = BundledModelAssets(context.applicationContext)
    val ttsAssets = BundledTtsAssets(context.applicationContext)
    val offlineAsr = OfflineAsrRuntime(context.applicationContext)
    val audioModelInstaller = AudioModelPackInstaller(context.applicationContext)

    // Specialist roles use bounded text/planning adapters unless a real media/research adapter is registered below.
    // Real external engines remain separately gated and are never implied by this registration.
    /**
     * All specialist roles are always available to the Master Brain as backend
     * text/planning adapters. A text adapter is not a substitute for its named
     * production engine: live research, media rendering, licence verification,
     * analytics, persistent project operations and device control remain blocked
     * until their real integrations are installed and independently validated. The sound designer currently produces a verified narration-only PCM master; full licensed music/ambience/SFX sourcing and mastering remain in progress.
     */
    val professionalSkillProfiles = ProfessionalSkillCatalog.runtimeProfiles()
    private val modelAssistedTextSkillIds = professionalSkillProfiles
        .filter { it.readiness == SkillReadiness.MODEL_ASSISTED_TEXT_ONLY }
        .map { it.id }
        .toSet()
    val skillRegistry = SkillRegistry().apply {
        register(LocalKnowledgeLookupSkill(localKnowledge))
    }
    val taskJournal = EncryptedTaskExecutionJournal(context.applicationContext)
    val taskOrchestrator = TaskOrchestrator(skillRegistry, taskJournal)
    /** One selected local GGUF text model is used as the on-device Master Brain. */
    val localModel = LocalLlamaRuntime.getInstance(context.applicationContext)

    private val _offlineBootstrapStatus = MutableStateFlow("PREPARING")
    val offlineBootstrapStatus: StateFlow<String> = _offlineBootstrapStatus

    /**
     * Automatically verifies, installs and loads the single bundled offline
     * Master Brain. No owner download/import step is part of the release path.
     */
    suspend fun prepareOfflineMasterBrain() {
        _offlineBootstrapStatus.value = "VERIFYING_BUNDLED_ASSETS"
        try {
            localModel.prepareBundledMasterBrain()
            _offlineBootstrapStatus.value = "READY"
        } catch (cancelled: CancellationException) {
            _offlineBootstrapStatus.value = "CANCELLED"
            throw cancelled
        } catch (error: Exception) {
            _offlineBootstrapStatus.value =
                "BLOCKED: " + (error.message ?: "Offline Master Brain setup failed.")
            throw error
        }
    }

    private val localModelProvider = KnowledgeAugmentingProvider(
        LocalLlamaProvider(localModel), localKnowledge
    )
    /** Direct API adapter is retained so Security can run a real, non-sensitive connection test. */
    private val geminiApiProvider = GeminiInteractionsProvider(
        apiKey = configuration::readApiKey,
        allowPersonalData = configuration::allowPersonalData,
        modelId = configuration::modelId
    )
    private val geminiProvider = KnowledgeAugmentingProvider(
        geminiApiProvider,
        localKnowledge
    )

    val brain = DeadshotBrain(
        skillRegistry = skillRegistry,
        modelRouter = ModelRouter(initialProviders()),
        professionalSkillProfiles = professionalSkillProfiles,
        taskJournal = taskJournal
    )

    init {
        AudioIntelligenceServiceBridge.factory = DeadshotAudioSessionFactory(
            installer = audioModelInstaller,
            asr = offlineAsr,
            brain = brain,
        )
        ProfessionalSkillRegistrar.registerModelAssistedTextAdapters(
            registry = skillRegistry,
            profiles = professionalSkillProfiles,
            generate = { request -> brain.generate(request) },
            excludedSkillIds = setOf("research_verification", "professional_video_editor")
        )
        val voiceProfile = professionalSkillProfiles.first { it.id == "voice_director" }
        skillRegistry.register(
            CreatorVoiceoverSkill(
                profile = voiceProfile,
                engine = AndroidPlatformNarrationEngine(context.applicationContext)
            )
        )
        val timelineStore = CreatorTimelineProjectStore(
            File(context.filesDir, "creator-media"),
            AndroidKeystoreCreatorProjectDataProtector()
        )
        val soundProfile = professionalSkillProfiles.first { it.id == "sound_designer" }
        skillRegistry.register(
            CreatorSoundDesignerSkill(
                profile = soundProfile,
                projectsRootDirectory = File(context.filesDir, "creator-projects"),
                timelineStore = timelineStore
            )
        )
        val timelineProfile = professionalSkillProfiles.first { it.id == "creator_timeline_materializer" }
        skillRegistry.register(
            CreatorTimelineMaterializerSkill(
                profile = timelineProfile,
                projectsRootDirectory = File(context.filesDir, "creator-projects"),
                projectStore = timelineStore,
                generate = { request -> brain.generate(request) }
            )
        )
        val editorProfile = professionalSkillProfiles.first { it.id == "professional_video_editor" }
        val previewArtifactStore = CreatorPreviewArtifactStore(
            File(context.filesDir, "creator-projects"),
            AndroidKeystoreCreatorProjectDataProtector()
        )
        skillRegistry.register(
            CreatorVideoEditorSkill(
                profile = editorProfile,
                projectsRootDirectory = File(context.filesDir, "creator-projects"),
                timelineStore = timelineStore,
                previewArtifactStore = previewArtifactStore
            )
        )
        val researchProfile = professionalSkillProfiles.first { it.id == "research_verification" }
        skillRegistry.register(
            OpenScholarlyResearchSkill(
                profile = researchProfile,
                repository = OpenScholarlyResearchRepository(),
                projectsRootDirectory = File(context.filesDir, "creator-projects"),
                generate = { request -> brain.generate(request) }
            )
        )
    }

    /**
     * Sends a short public-only request directly to Gemini. A saved API key is
     * not treated as a live connection until this request succeeds.
     */
    suspend fun testGeminiConnection(): Result<String> {
        val request = ModelRequest(
            prompt = "Reply with exactly: DEADSHOT GEMINI CONNECTION OK.",
            sensitivity = DataSensitivity.PUBLIC,
            providerMode = ProviderMode.CLOUD_ONLY
        )
        return geminiApiProvider.generate(request).map { it.text }
    }

    /** Runs a real, bounded prompt through the local-only Qwen provider after load. */
    suspend fun testLocalMasterBrain(): Result<String> {
        val request = ModelRequest(
            prompt = "Reply with exactly: DEADSHOT QWEN LOCAL INFERENCE OK.",
            sensitivity = DataSensitivity.PUBLIC,
            providerMode = ProviderMode.LOCAL_ONLY
        )
        return localModelProvider.generate(request).map { it.text }
    }

    fun configure(apiKeyInput: String, modelId: String, allowPersonalData: Boolean) {
        if (apiKeyInput.isNotBlank()) configuration.saveApiKey(apiKeyInput)
        check(configuration.hasApiKey()) { "Enter a Gemini API key before connecting the optional cloud provider." }
        configuration.setModelId(modelId)
        configuration.setAllowPersonalData(allowPersonalData)
        refreshProviders()
    }

    fun clearProvider() {
        configuration.clearApiKey()
        configuration.setAllowPersonalData(false)
        refreshProviders()
    }

    fun refreshProviders() {
        brain.modelRouter.replaceProviders(initialProviders())
    }

    private fun initialProviders(): List<ModelProvider> = buildList {
        // The selected local GGUF text model via the app's pinned llama.cpp build is the primary local provider.
        add(localModelProvider)
        if (configuration.hasApiKey()) add(geminiProvider)
    }
}
