package com.deadshot.ai

import android.os.Bundle
import android.content.Intent
import android.provider.Settings
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.*
import com.deadshot.ai.core.device.DeviceProfileReader
import com.deadshot.ai.core.device.DeadshotAccessibilityService
import com.deadshot.ai.core.brain.DataSensitivity
import com.deadshot.ai.core.brain.ModelRequest
import com.deadshot.ai.core.workflow.TopicIdea
import com.deadshot.ai.core.workflow.TopicIdeaParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val Obsidian = Color(0xFF07090D)
private val Panel = Color(0xFF11151D)
private val PanelRaised = Color(0xFF171C26)
private val Crimson = Color(0xFF347CFF)
private val Silver = Color(0xFFE1E5EC)
private val Muted = Color(0xFF929CAB)
private val Line = Color(0xFF292F3A)

private val COSMIC_LENS_CHANNEL_MEMORY = """
    The Cosmic Lens is an educational science documentary channel for global English-speaking general viewers and students.
    Content pillars: space, astronomy, planetary science, Earth science, physics, scientific history and evidence-led mysteries.
    Default language: English (en-US). Tone: balanced, curious, cinematic, authoritative but accessible, with a strong question-led hook and clear narrative payoff.
    Visual identity: hybrid cinematic visuals, meaningful scene-specific motion, diagrams and animations, advanced kinetic typography; every meaningful narration unit must map to a relevant visual; never use a static-image slideshow.
    Video cap: 2560x1440 (2K QHD), never 4K. Originality, source transparency, factual accuracy and monetization-safe educational presentation are mandatory; never invent trends, citations or metrics and never copy competitor designs.
    Fixed narrator character: The Cosmic Lens Narrator. Use one consistent primary voice identity across all chapters and projects, with warm, calm, confident, articulate, intelligent documentary delivery and measured pacing. A second voice is rare and allowed only for a justified expert quote, dialogue or dramatic contrast.
""".trimIndent()

class MainActivity : ComponentActivity() {
    private lateinit var runtime: DeadshotRuntime
    private lateinit var youtubeAuthorizationLauncher: ActivityResultLauncher<IntentSenderRequest>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        youtubeAuthorizationLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            runtime.youtubeOAuthSession.completeAuthorization(this, result.data)
        }
        window.statusBarColor = android.graphics.Color.rgb(7, 9, 13)
        window.navigationBarColor = android.graphics.Color.rgb(7, 9, 13)
        runtime = DeadshotRuntime(applicationContext)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Crimson,
                    onPrimary = Color.White,
                    secondary = Silver,
                    onSecondary = Obsidian,
                    tertiary = Crimson,
                    background = Obsidian,
                    onBackground = Silver,
                    surface = Panel,
                    onSurface = Silver,
                    surfaceVariant = PanelRaised,
                    onSurfaceVariant = Muted,
                    outline = Line,
                    error = Color(0xFFFF667A)
                )
            ) {
                DeadshotApp(runtime) {
                    runtime.youtubeOAuthSession.beginAuthorization(this@MainActivity, youtubeAuthorizationLauncher)
                }
            }
        }
    }
}

/**
 * Minimal owner-facing shell. Specialist skills, agents and tool routing stay
 * inside the backend Master Brain; they are deliberately not app destinations.
 */
@Composable
private fun DeadshotApp(runtime: DeadshotRuntime, onConnectYoutube: () -> Unit) {
    // App-root scope survives bottom-navigation destination changes.
    val workflowScope = rememberCoroutineScope()
    val nav = rememberNavController()
    var studioPrompt by remember { mutableStateOf<String?>(null) }
    var selectedConversationId by remember { mutableStateOf<String?>(null) }
    var requestVoiceOnChat by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val voicePreferences = remember(context) {
        context.getSharedPreferences("deadshot_voice_preferences", android.content.Context.MODE_PRIVATE)
    }
    var showWakeConsent by remember {
        mutableStateOf(!voicePreferences.getBoolean("wake_consent_prompted", false))
    }
    val wakePermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        voicePreferences.edit()
            .putBoolean("wake_consent_prompted", true)
            .putBoolean("always_ready_voice_enabled", granted)
            .apply()
        if (granted && runtime.localModel.isQwen35Loaded &&
            !com.deadshot.ai.core.audio.AudioCaptureController.isActive
        ) {
            runCatching { com.deadshot.ai.core.audio.AudioCaptureController.start(context) }
                .onFailure {
                    com.deadshot.ai.core.audio.AudioUiStateStore.error(
                        "Always-Ready voice could not start: " +
                            (it.message ?: "Android rejected the microphone service.")
                    )
                }
        }
        showWakeConsent = false
    }

    // The release APK already contains the pinned offline model bundle. Prepare
    // it automatically in the background; never ask the owner to download/load
    // the Master Brain manually. A failure remains visible through runtime state.
    LaunchedEffect(runtime) {
        // Master Brain bootstrap is independent of optional microphone consent:
        // a dismissed or unanswered wake-word prompt must never block offline chat.
        try {
            runtime.prepareOfflineMasterBrain()
            // The microphone may start only after Qwen has loaded and only when
            // the owner explicitly enabled Always-Ready and Android permission exists.
            if (voicePreferences.getBoolean("always_ready_voice_enabled", false) &&
                context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED &&
                !com.deadshot.ai.core.audio.AudioCaptureController.isActive
            ) {
                runCatching { com.deadshot.ai.core.audio.AudioCaptureController.start(context) }
                    .onFailure {
                        com.deadshot.ai.core.audio.AudioUiStateStore.error(
                            "Always-Ready voice could not start: " +
                                (it.message ?: "Android rejected the microphone service.")
                        )
                    }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Runtime records the exact blocked reason for the Home readiness UI.
        }
    }
    if (showWakeConsent) {
        AlertDialog(
            onDismissRequest = {
                voicePreferences.edit().putBoolean("wake_consent_prompted", true).apply()
                showWakeConsent = false
            },
            title = { Text("Enable Always-Ready Wake Word?") },
            text = {
                Text(
                    "DEADSHOT can keep one Android microphone foreground service active and listen locally for the English wake phrase “Deadshot”. Raw audio is not uploaded or saved. Android will show an ongoing microphone notification, and you can stop listening at any time."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) {
                        voicePreferences.edit()
                            .putBoolean("wake_consent_prompted", true)
                            .putBoolean("always_ready_voice_enabled", true)
                            .apply()
                        // Never start microphone inference before Qwen has loaded.
                        if (runtime.localModel.isQwen35Loaded &&
                            !com.deadshot.ai.core.audio.AudioCaptureController.isActive
                        ) {
                            runCatching { com.deadshot.ai.core.audio.AudioCaptureController.start(context) }
                                .onFailure {
                                    com.deadshot.ai.core.audio.AudioUiStateStore.error(
                                        "Always-Ready voice could not start: " +
                                            (it.message ?: "Android rejected the microphone service.")
                                    )
                                }
                        }
                        showWakeConsent = false
                    } else {
                        wakePermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                    }
                }) { Text("ENABLE") }
            },
            dismissButton = {
                TextButton(onClick = {
                    voicePreferences.edit()
                        .putBoolean("wake_consent_prompted", true)
                        .putBoolean("always_ready_voice_enabled", false)
                        .apply()
                    showWakeConsent = false
                }) { Text("NOT NOW") }
            }
        )
    }
    val navItems = listOf(
        Triple("Home", "home", "⌂"),
        Triple("History", "history", "▤"),
        Triple("Studio", "studio", "✦"),
        Triple("Security", "security", "◇"),
        Triple("Analytics", "analytics", "▥"),
        Triple("Intel", "intel", "◈")
    )
    val currentRoute = nav.currentBackStackEntryAsState().value?.destination?.route ?: "home"
    val selectedRoute = when (currentRoute) {
        "ai-provider", "offline-model" -> "security"
        "chat" -> "home"
        else -> currentRoute
    }

    Scaffold(
        containerColor = Obsidian,
        bottomBar = {
            Row(
                Modifier.fillMaxWidth()
                    .background(Color(0xFF020817))
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = 7.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                navItems.forEach { (label, route, glyph) ->
                    val selected = selectedRoute == route
                    Surface(
                        onClick = {
                            nav.navigate(route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        modifier = Modifier.weight(1f).height(61.dp),
                        color = if (selected) Color(0xFF071E43) else Color(0xFF050C1A),
                        contentColor = if (selected) Color(0xFF55DFFF) else Color(0xFFCBD7EB),
                        shape = RoundedCornerShape(13.dp),
                        border = androidx.compose.foundation.BorderStroke(
                            if (selected) 1.5.dp else 0.8.dp,
                            if (selected) Color(0xFF28D7FF) else Color(0xFF233B61)
                        ),
                        shadowElevation = if (selected) 9.dp else 0.dp
                    ) {
                        Column(
                            Modifier.fillMaxSize().padding(vertical = 5.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(glyph, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Text(label, fontSize = 9.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                        }
                    }
                }
            }
        }
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = "home",
            modifier = Modifier.padding(padding)
        ) {
            composable("home") {
                DeadshotHomeScreen(
                    runtime = runtime,
                    onTalk = { selectedConversationId = java.util.UUID.randomUUID().toString(); requestVoiceOnChat = true; nav.navigate("chat") },
                    onSettings = { nav.navigate("security") },
                    onProviderSettings = { nav.navigate("ai-provider") },
                    onModelSettings = { nav.navigate("offline-model") }
                )
            }
            composable("chat") {
                AssistantChatScreen(
                    brain = runtime.brain,
                    onSetup = { nav.navigate("security") },
                    initialPrompt = studioPrompt,
                    workflowScope = workflowScope,
                    onInitialPromptConsumed = { studioPrompt = null },
                    autoStartVoice = requestVoiceOnChat,
                    onAutoStartVoiceConsumed = { requestVoiceOnChat = false },
                    initialConversationId = selectedConversationId
                )
            }
            composable("history") {
                ConversationHistoryScreen(
                    onResumeProject = { projectId ->
                        studioPrompt = "RESUME SAVED CREATOR WORKFLOW $projectId"
                        selectedConversationId = java.util.UUID.randomUUID().toString()
                        nav.navigate("chat") { launchSingleTop = true }
                    },
                    onPreviewProject = { projectId ->
                        nav.navigate("creator-preview/$projectId")
                    },
                    onOpenConversation = { conversationId ->
                        selectedConversationId = conversationId
                        nav.navigate("chat") { launchSingleTop = true }
                    },
                    onNewChat = {
                        selectedConversationId = java.util.UUID.randomUUID().toString()
                        requestVoiceOnChat = false
                        nav.navigate("chat") { launchSingleTop = true }
                    }
                )
            }
            composable("research-evidence") {
                CreatorResearchEvidenceScreen(onBack = { nav.popBackStack() })
            }
            composable("analytics") {
                CreatorYouTubeAnalyticsScreen(runtime = runtime, onBack = { nav.popBackStack() })
            }
            composable("intel") {
                CreatorContentIntelligenceScreen(runtime = runtime, onBack = { nav.popBackStack() })
            }
            composable("creator-preview/{projectId}") { entry ->
                val projectId = entry.arguments?.getString("projectId").orEmpty()
                CreatorTimelinePreviewScreen(
                    projectId = projectId,
                    onBack = { nav.popBackStack() }
                )
            }
            composable("studio") {
                CreatorStudioScreen(
                    brain = runtime.brain,
                    onOpenEvidenceReview = { nav.navigate("research-evidence") }
                ) { format, topic, channelId, channelName, channelProfile ->
                    studioPrompt = buildString {
                        appendLine("START AUTONOMOUS CONTENT WORKFLOW — DEADSHOT CREATOR STUDIO")
                        appendLine("Content format: $format")
                        appendLine("Owner-selected topic: $topic")
                        appendLine("Channel ID: $channelId")
                        appendLine("Channel name: $channelName")
                        appendLine("Channel profile memory: ${channelProfile.replace(Regex("\\s+"), " ").trim()}")
                        appendLine("Narrator profile ID: ${channelId}_primary_narrator_v1")
                        appendLine("Narrator identity policy: lock the first successful offline voice for this channel and reuse it for all chapters and future projects. Never silently substitute another voice.")
                        appendLine("The owner has already selected the topic. Do not ask for routine creative approvals or pause between production stages.")
                        appendLine("Act as the Master Brain. Select the necessary backend specialist skills yourself, create a dependency-ordered workflow plan, and run each available registered engine in sequence.")
                        appendLine("Use the selected channel profile memory as persistent channel context for every agent. Never mix memories from other channels.")
                        appendLine("Narration: use one consistent primary narrator for the entire documentary. A second voice is rare and allowed only for a clearly justified expert quote, dialogue or dramatic contrast—not one voice per chapter.")
                        appendLine("Visual standard: every meaningful narration unit must map to a relevant visual. Use purposeful cinematic motion, diagrams, scene transitions and advanced kinetic typography. Never substitute a static-image slideshow with voice-over for a documentary.")
                        appendLine("Video standard: maximum 2560x1440 (2K QHD); do not generate 4K. Create a proxy preview and run internal visual, narration-sync, audio and continuity checks before the final render. Do not pause for routine creative approval.")
                        appendLine("Sources: verify material factual claims with real, traceable sources when the research connector is available. Show concise source credits in the opening/end disclaimer as appropriate. Never invent citations, licences, competitor metrics or source checks.")
                        appendLine("Final delivery ZIP must contain only: (1) final long-form documentary video, (2) exactly three Shorts videos, (3) one well-formatted TXT with title, description, hashtags and references for the long video and each Short, and (4) three or five advanced thumbnail options. Do not include temporary renders, project files, caches or unrelated extras.")
                        appendLine("Research titles, descriptions and hashtags for both the long video and each Short using the available research/metadata engines. Provide three or five distinct thumbnail options, not copied competitor designs.")
                        appendLine("Automatically research, verify, script, storyboard, plan motion graphics, direct narration, design sound, edit, render, quality-check, and prepare delivery assets when the corresponding real engines are available.")
                        appendLine("Do not ask the owner to approve ordinary local creative steps. Do not publish, upload, send messages, spend money, delete data or change accounts without explicit owner approval.")
                        appendLine("Never claim an engine, research source, render, audio track or file exists unless it actually executed and produced verifiable output. If an engine is unavailable, mark that workflow step BLOCKED and continue only with independent safe steps; clearly report what is missing.")
                        appendLine("Return a machine-readable workflow plan using the DEADSHOT_WORKFLOW_PLAN protocol when this task requires multiple steps. The app will validate every skill and execute only registered adapters.")
                        appendLine("No extra user interruption is allowed after topic selection unless a true blocker requires owner input.")
                    }
                    selectedConversationId = java.util.UUID.randomUUID().toString()
                    nav.navigate("chat") { launchSingleTop = true }
                }
            }
            composable("security") {
                SecurityScreen(
                    runtime = runtime,
                    onProviderSettings = { nav.navigate("ai-provider") },
                    onOfflineSettings = { nav.navigate("offline-model") },
                    onConnectYoutube = onConnectYoutube
                )
            }
            composable("ai-provider") {
                AiSetupScreen(runtime) { nav.popBackStack() }
            }
            composable("offline-model") {
                LocalModelSettingsScreen { nav.popBackStack() }
            }
        }
    }
}

@Composable
private fun CreatorStudioScreen(
    brain: com.deadshot.ai.core.brain.DeadshotBrain,
    onOpenEvidenceReview: () -> Unit,
    onStartProject: (String, String, String, String, String) -> Unit
) {
    val context = LocalContext.current
    val studioPreferences = remember(context) {
        context.getSharedPreferences("deadshot_creator_studio_profiles", android.content.Context.MODE_PRIVATE)
    }
    var selectedChannelId by remember(studioPreferences) {
        mutableStateOf(studioPreferences.getString("selected_channel_id", "the_cosmic_lens") ?: "the_cosmic_lens")
    }
    var personalChannelName by remember(studioPreferences) {
        mutableStateOf(studioPreferences.getString("personal_channel_name", "My Personal Channel") ?: "My Personal Channel")
    }
    var personalChannelProfile by remember(studioPreferences) {
        mutableStateOf(studioPreferences.getString("personal_channel_profile", "") ?: "")
    }
    var otherChannelName by remember(studioPreferences) {
        mutableStateOf(studioPreferences.getString("other_channel_name", "Other Channel") ?: "Other Channel")
    }
    var otherChannelProfile by remember(studioPreferences) {
        mutableStateOf(studioPreferences.getString("other_channel_profile", "") ?: "")
    }
    val selectedChannelName = when (selectedChannelId) {
        "the_cosmic_lens" -> "The Cosmic Lens"
        "personal_channel" -> personalChannelName.trim().ifBlank { "My Personal Channel" }
        else -> otherChannelName.trim().ifBlank { "Other Channel" }
    }
    val selectedChannelProfile = when (selectedChannelId) {
        "the_cosmic_lens" -> COSMIC_LENS_CHANNEL_MEMORY
        "personal_channel" -> buildString {
            append("Channel: $selectedChannelName. ")
            append(personalChannelProfile.trim().ifBlank {
                "The owner has not supplied a niche, target audience, language or style yet. Do not invent these details; follow the owner-selected topic and use clear, accurate storytelling."
            })
        }
        else -> buildString {
            append("Channel: $selectedChannelName. ")
            append(otherChannelProfile.trim().ifBlank {
                "The owner has not supplied a niche, target audience, language or style yet. Do not invent these details; follow the owner-selected topic and use clear, accurate storytelling."
            })
        }
    }.replace(Regex("\\s+"), " ").take(1_500)
    var ideaBrief by remember { mutableStateOf("") }
    var topic by remember { mutableStateOf("") }
    var format by remember { mutableStateOf("YouTube Documentary") }
    var topicIdeas by remember { mutableStateOf<List<TopicIdea>>(emptyList()) }
    var ideaMessage by remember { mutableStateOf("") }
    var loadingIdeas by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val formats = listOf("YouTube Documentary", "YouTube Shorts", "Research & Script")

    Column(
        Modifier.fillMaxSize()
            .background(Obsidian)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
            DeadshotOrb(compact = true)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("CREATOR STUDIO", color = Silver, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.5.sp)
                Text("Motion Studio · preview-first · 2K export ceiling", color = Muted, fontSize = 10.sp)
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF241B10)),
            shape = RoundedCornerShape(16.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFB77B35))
        ) {
            Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("MOTION STUDIO · INTEGRATED / DEVICE QA PENDING", color = Color(0xFF76D6FF), fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                Text(
                    "The local engine can build editable timelines, render procedural motion graphics, import hash-checked still/video assets with owner-recorded licence status, create a proxy MP4 preview and export an approval-gated H.264/AAC MP4. Structured chart/map rendering and sustained 2K testing on this phone are still pending.",
                    color = Silver, fontSize = 10.sp, lineHeight = 15.sp
                )
                Text("A real output is reported only after the media probe verifies the rendered file.", color = Muted, fontSize = 9.sp)
                OutlinedButton(
                    onClick = onOpenEvidenceReview,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) { Text("OPEN RESEARCH EVIDENCE REVIEW") }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = PanelRaised),
            shape = RoundedCornerShape(22.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Line)
        ) {
            Column(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("0 · CHOOSE YOUR CHANNEL", color = Color(0xFFFF8192), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.7.sp)
                Text("Which channel is this project for?", color = Silver, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                listOf(
                    "the_cosmic_lens" to "THE COSMIC LENS",
                    "personal_channel" to "MY PERSONAL CHANNEL",
                    "other_channel" to "ANOTHER CHANNEL"
                ).forEach { option ->
                    val selected = selectedChannelId == option.first
                    OutlinedButton(
                        onClick = {
                            selectedChannelId = option.first
                            studioPreferences.edit().putString("selected_channel_id", option.first).apply()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = if (selected) Color(0xFFFF8999) else Silver
                        ),
                        border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) Crimson else Line)
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(option.second, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            if (selected) Text("ACTIVE", color = Color(0xFFFF8999), fontSize = 8.sp)
                        }
                    }
                }
                when (selectedChannelId) {
                    "the_cosmic_lens" -> {
                        Text(
                            "THE COSMIC LENS MEMORY IS ACTIVE. Its audience, English science-documentary positioning, cinematic visual rules and fixed narrator identity will be injected into topic research and every workflow agent.",
                            color = Muted, fontSize = 10.sp, lineHeight = 15.sp
                        )
                        Text("Narrator character: THE COSMIC LENS NARRATOR · one voice identity across chapters and projects.", color = Color(0xFF83D8FF), fontSize = 10.sp)
                    }
                    "personal_channel" -> {
                        OutlinedTextField(
                            value = personalChannelName,
                            onValueChange = {
                                personalChannelName = it.take(90)
                                studioPreferences.edit().putString("personal_channel_name", personalChannelName).apply()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Your channel name") },
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = personalChannelProfile,
                            onValueChange = {
                                personalChannelProfile = it.take(1_500)
                                studioPreferences.edit().putString("personal_channel_profile", personalChannelProfile).apply()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Channel memory: niche, audience, language, style") },
                            placeholder = { Text("Describe your channel so DEADSHOT can remember its identity…") },
                            minLines = 3,
                            maxLines = 5
                        )
                    }
                    else -> {
                        OutlinedTextField(
                            value = otherChannelName,
                            onValueChange = {
                                otherChannelName = it.take(90)
                                studioPreferences.edit().putString("other_channel_name", otherChannelName).apply()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Other channel name") },
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = otherChannelProfile,
                            onValueChange = {
                                otherChannelProfile = it.take(1_500)
                                studioPreferences.edit().putString("other_channel_profile", otherChannelProfile).apply()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Channel memory: niche, audience, language, style") },
                            placeholder = { Text("Describe the channel identity and target audience…") },
                            minLines = 3,
                            maxLines = 5
                        )
                    }
                }
                Text(
                    "The selected profile is saved on this phone and passed to the Master Brain for this channel's project only.",
                    color = Muted, fontSize = 9.sp, lineHeight = 13.sp
                )
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = PanelRaised),
            shape = RoundedCornerShape(22.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Line)
        ) {
            Column(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("1 · DISCOVER TOPICS", color = Color(0xFFFF8192), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.7.sp)
                Text("What should DEADSHOT explore?", color = Silver, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = ideaBrief,
                    onValueChange = { ideaBrief = it.take(500) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Interest, niche or audience") },
                    placeholder = { Text("e.g. Space mysteries for general viewers") },
                    minLines = 2,
                    maxLines = 3
                )
                Button(
                    onClick = {
                        val brief = ideaBrief.trim()
                        loadingIdeas = true
                        ideaMessage = "Generating topic ideas…"
                        topicIdeas = emptyList()
                        scope.launch {
                            try {
                                val request = ModelRequest(
                                    prompt = """
                                        You are the topic ideation specialist for the selected channel: $selectedChannelName.
                                        AUTHORITATIVE CHANNEL MEMORY: $selectedChannelProfile
                                        Propose exactly five distinct, compelling long-form YouTube documentary topic ideas suitable for this channel, based on this interest: $brief
                                        Prioritise scientific curiosity, a clear central question, strong visual storytelling potential and truthful audience hooks.
                                        Do not claim a topic is trending, competitor-validated, or freshly researched. This is ideation only; live source and competitor verification happens in a later research workflow if that engine is available.
                                        Return only valid JSON with this exact schema:
                                        {"topics":[{"title":"...","hook":"...","angle":"..."}]}
                                        Each title must be concise, original and in English. Each hook must be one sentence. Each angle must explain the distinctive documentary approach in one sentence. No markdown or extra fields.
                                    """.trimIndent(),
                                    sensitivity = DataSensitivity.PUBLIC
                                )
                                val response = brain.generate(request).getOrThrow()
                                topicIdeas = TopicIdeaParser.parse(response.text)
                                ideaMessage = if (topicIdeas.isEmpty()) "No valid topic ideas were returned. Try a more specific subject."
                                    else "Choose one topic. Live trend and source verification is a later workflow step."
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                ideaMessage = "Topic discovery failed: ${error.message ?: "AI model unavailable"}"
                            } finally {
                                loadingIdeas = false
                            }
                        }
                    },
                    enabled = !loadingIdeas && ideaBrief.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Crimson, contentColor = Color.White)
                ) {
                    Text(if (loadingIdeas) "GENERATING TOPICS…" else "GENERATE TOPIC IDEAS")
                }
                if (ideaMessage.isNotBlank()) {
                    Text(ideaMessage, color = Muted, fontSize = 9.sp, lineHeight = 14.sp)
                }
                topicIdeas.forEachIndexed { index, idea ->
                    OutlinedButton(
                        onClick = { topic = idea.title },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (topic == idea.title) Crimson else Line
                        ),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = if (topic == idea.title) Color(0xFFFF8999) else Silver
                        )
                    ) {
                        Column(
                            Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("${index + 1}. ${idea.title}", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Text(idea.hook, color = Muted, fontSize = 9.sp, lineHeight = 13.sp)
                            Text(idea.angle, color = Muted, fontSize = 9.sp, lineHeight = 13.sp)
                            if (topic == idea.title) {
                                Text("SELECTED", color = Color(0xFFFF8999), fontSize = 8.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = PanelRaised),
            shape = RoundedCornerShape(22.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Line)
        ) {
            Column(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("2 · CONFIRM YOUR TOPIC", color = Color(0xFFFF8192), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.7.sp)
                OutlinedTextField(
                    value = topic,
                    onValueChange = { topic = it.take(300) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Selected topic") },
                    placeholder = { Text("Choose an idea above or enter your own topic") },
                    minLines = 2,
                    maxLines = 3
                )
                Text("PROJECT TYPE", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    formats.forEach { option ->
                        val selected = format == option
                        OutlinedButton(
                            onClick = { format = option },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = if (selected) Color(0xFFFF8999) else Silver
                            ),
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                if (selected) Crimson else Line
                            )
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(option, fontSize = 12.sp)
                                if (selected) Text("SELECTED", color = Color(0xFFFF8999), fontSize = 8.sp, letterSpacing = 0.7.sp)
                            }
                        }
                    }
                }
                Text(
                    "After you start, DEADSHOT should run the available production stages automatically. It will not interrupt for routine creative approvals. Only sensitive external actions require your approval.",
                    color = Muted, fontSize = 10.sp, lineHeight = 15.sp
                )
                Button(
                    onClick = {
                        onStartProject(
                            format,
                            topic.trim(),
                            selectedChannelId,
                            selectedChannelName,
                            selectedChannelProfile
                        )
                    },
                    enabled = topic.isNotBlank() && !loadingIdeas,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Crimson, contentColor = Color.White)
                ) {
                    Text("START PLANNING WORKFLOW · RENDER BLOCKED", fontWeight = FontWeight.Bold, letterSpacing = 0.3.sp)
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("ONE STUDIO · BACKEND SPECIALISTS", color = Silver, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
            Text(
                "The Master Brain selects and sequences research, writing, visuals, voice, sound, editing, quality checks and delivery skills automatically. No separate skill menus or manual skill tests.",
                color = Muted,
                fontSize = 11.sp,
                lineHeight = 16.sp
            )
            Text(
                "A workflow step is reported as blocked when its real engine is not integrated; DEADSHOT will never pretend a missing engine has completed work.",
                color = Muted,
                fontSize = 10.sp,
                lineHeight = 15.sp
            )
        }
    }
}

@Composable
private fun SecurityScreen(
    runtime: DeadshotRuntime,
    onProviderSettings: () -> Unit,
    onOfflineSettings: () -> Unit,
    onConnectYoutube: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var accessibilityInstalled by remember { mutableStateOf(DeadshotAccessibilityService.isInstalled(context)) }
    var accessibilityEnabled by remember { mutableStateOf(DeadshotAccessibilityService.isEnabled(context)) }
    var accessibilityConnected by remember { mutableStateOf(DeadshotAccessibilityService.isConnected(context)) }
    var accessibilityActionStatus by remember { mutableStateOf("") }
    DisposableEffect(context) {
        val owner = context as? LifecycleOwner
        val refresh = {
            accessibilityInstalled = DeadshotAccessibilityService.isInstalled(context)
            accessibilityEnabled = DeadshotAccessibilityService.isEnabled(context)
            accessibilityConnected = DeadshotAccessibilityService.isConnected(context)
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh()
        }
        owner?.lifecycle?.addObserver(observer)
        refresh()
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }
    val profile = remember { DeviceProfileReader.read(context) }
    val bootstrapStatus by runtime.offlineBootstrapStatus.collectAsState()
    val health = runtime.brain.health()
    val providerStatus = when {
        health.localModelReady && health.optionalOnlineModelReady -> "QWEN LOCAL READY · GEMINI KEY SAVED"
        health.optionalOnlineModelReady -> "GEMINI KEY SAVED · LIVE TEST REQUIRED"
        health.localModelReady -> "QWEN LOCAL READY · GEMINI NOT CONFIGURED"
        else -> "NO AI PROVIDER READY · CONFIGURE GEMINI OR LOAD QWEN"
    }
    val localModel = runtime.localModel
    val localEngineState by localModel.state.collectAsState()
    val localEngineError = (localEngineState as? com.arm.aichat.InferenceEngine.State.Error)
        ?.exception?.message
    val gb = 1024.0 * 1024.0 * 1024.0
    val modelStatus = when {
        localModel.isQwen35Loaded -> "QWEN 3.5 MASTER BRAIN READY · OFFLINE"
        localEngineState is com.arm.aichat.InferenceEngine.State.Error -> "NATIVE ENGINE ERROR · OPEN DIAGNOSTICS"
        localModel.isQwen35Installed -> "QWEN MODEL FILE VERIFIED · NOT LOADED"
        bootstrapStatus.startsWith("BLOCKED") -> "BUNDLED QWEN SETUP BLOCKED · SEE HOME STATUS"
        bootstrapStatus == "CANCELLED" -> "BUNDLED QWEN SETUP PAUSED"
        bootstrapStatus != "READY" -> "VERIFYING / INSTALLING BUNDLED QWEN"
        else -> "BUNDLED QWEN NOT INSTALLED · OFFLINE RETRY AVAILABLE"
    }

    Column(
        Modifier.fillMaxSize().background(Obsidian).verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
            DeadshotOrb(compact = true)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("SECURITY", color = Silver, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.5.sp)
                Text("Privacy, permissions and device controls", color = Muted, fontSize = 10.sp)
            }
        }

        SecurityStatusCard(
            "GEMINI CLOUD PROVIDER",
            providerStatus,
            "Manage Gemini API credentials and data-routing preferences. A saved key is not reported as live until the connection test succeeds.",
            onProviderSettings
        )
        Card(
            colors = CardDefaults.cardColors(containerColor = Panel),
            shape = RoundedCornerShape(16.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, if (runtime.youtubeOAuthSession.connectedState.value) Color(0xFF397B59) else Line)
        ) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("YOUTUBE CHANNEL AUTHORIZATION", color = Silver, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text(runtime.youtubeOAuthSession.statusState.value, color = if (runtime.youtubeOAuthSession.connectedState.value) Color(0xFF75D49B) else Color(0xFFFF8999), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                Text("Connect the Google account that owns The Cosmic Lens. DEADSHOT requests YouTube read, upload, account management and Analytics permissions. Uploads, metadata edits, comment replies and moderation still require fresh owner approval for the exact action.", color = Muted, fontSize = 10.sp, lineHeight = 15.sp)
                Button(onClick = onConnectYoutube, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Crimson, contentColor = Color.White)) {
                    Text(if (runtime.youtubeOAuthSession.connectedState.value) "REAUTHORIZE / REFRESH YOUTUBE ACCESS" else "CONNECT GOOGLE / YOUTUBE")
                }
                if (runtime.youtubeOAuthSession.connectedState.value) {
                    OutlinedButton(onClick = { runtime.youtubeOAuthSession.disconnectLocalSession() }, modifier = Modifier.fillMaxWidth()) {
                        Text("CLEAR LOCAL SESSION")
                    }
                }
            }
        }

        SecurityStatusCard(
            "QWEN 3.5-2B MASTER BRAIN",
            modelStatus,
            when {
                localEngineError != null -> "Native engine diagnostic: ${localEngineError.take(240)}. Open Local Model Core for the full error and retry guidance."
                localModel.selectedModel != null -> localModel.selectedModelDisplayName + ". The GGUF file can be verified even while the native engine has an error."
                else -> "The Full Offline APK includes Qwen3.5-2B. First-run setup installs and loads it without a network download; open here to retry if blocked."
            },
            onOfflineSettings
        )

        OneShotScreenVisionCard(runtime = runtime, onProviderSettings = onProviderSettings)

        Card(
            colors = CardDefaults.cardColors(containerColor = Panel),
            shape = RoundedCornerShape(16.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, if (accessibilityEnabled && accessibilityConnected) Color(0xFF397B59) else Line)
        ) {
            Column(
                Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("DEADSHOT PHONE CONTROL · ACCESSIBILITY", color = Silver, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text(
                    when {
                        !accessibilityInstalled -> "NOT DISCOVERED BY ANDROID"
                        accessibilityEnabled && accessibilityConnected -> "INSTALLED · ENABLED · CONNECTED"
                        accessibilityEnabled -> "INSTALLED · ENABLED · NOT CONNECTED"
                        else -> "INSTALLED · NOT ENABLED"
                    },
                    color = if (accessibilityInstalled && accessibilityEnabled && accessibilityConnected) Color(0xFF75D49B) else Color(0xFFFF8999),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    when {
                        !accessibilityInstalled -> "Android is not reporting DEADSHOT AI Phone Control in its installed accessibility-service list. Confirm this updated app is installed, then reopen this page."
                        accessibilityEnabled && !accessibilityConnected -> "Android shows the service enabled, but it has not connected to the app process. Reopen Accessibility Settings and toggle DEADSHOT off, then on."
                        !accessibilityEnabled -> "Android has discovered the service. Open Accessibility Settings, find DEADSHOT AI Phone Control under installed or downloaded services, and enable it."
                        else -> "Android has discovered and enabled the service, and the service connection is active."
                    },
                    color = Muted, fontSize = 10.sp, lineHeight = 15.sp
                )
                Button(
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Crimson, contentColor = Color.White)
                ) {
                    Text(if (accessibilityInstalled && accessibilityEnabled) "OPEN ACCESSIBILITY SETTINGS" else "ENABLE PHONE CONTROL")
                }
                Text(
                    "SERVICE LINK CHECK: connection alone does not mean the full phone-control engine is ready. Test the two owner-triggered navigation actions below.",
                    color = Muted, fontSize = 9.sp, lineHeight = 13.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val ok = DeadshotAccessibilityService.performDiagnosticAction(
                                context, com.deadshot.ai.core.device.AccessibilityDiagnosticAction.BACK
                            )
                            accessibilityActionStatus = if (ok) "Android accepted BACK action." else "BACK action failed: service is not connected or Android rejected it."
                        },
                        enabled = accessibilityConnected,
                        modifier = Modifier.weight(1f)
                    ) { Text("TEST BACK", fontSize = 9.sp) }
                    OutlinedButton(
                        onClick = {
                            val ok = DeadshotAccessibilityService.performDiagnosticAction(
                                context, com.deadshot.ai.core.device.AccessibilityDiagnosticAction.RECENTS
                            )
                            accessibilityActionStatus = if (ok) "Android accepted RECENTS action." else "RECENTS action failed: service is not connected or Android rejected it."
                        },
                        enabled = accessibilityConnected,
                        modifier = Modifier.weight(1f)
                    ) { Text("TEST RECENTS", fontSize = 9.sp) }
                }
                if (accessibilityActionStatus.isNotBlank()) {
                    Text(accessibilityActionStatus, color = Muted, fontSize = 9.sp)
                }
            }
        }

        val audioInstallScope = rememberCoroutineScope()
        var wakeWordModelInstalled by remember { mutableStateOf(false) }
        var wakeWordModelPackInstalled by remember { mutableStateOf(false) }
        var whisperAsrInstalled by remember { mutableStateOf(false) }
        var environmentalSoundModelInstalled by remember { mutableStateOf(false) }
        var sileroVadModelInstalled by remember { mutableStateOf(false) }
        var audioInstallBusy by remember { mutableStateOf(false) }
        var environmentMonitoringEnabled by remember { mutableStateOf(com.deadshot.ai.core.audio.AudioMonitoringPreferences.isEnvironmentMonitoringEnabled(context)) }
        var audioInstallStatus by remember { mutableStateOf("Wake Word, Whisper Tiny and Silero VAD are bundled in the APK; first activation installs and verifies them locally.") }
        LaunchedEffect(runtime.audioModelInstaller) {
            wakeWordModelPackInstalled = runCatching {
                runtime.audioModelInstaller.isWakeWordModelPackInstalled()
            }.getOrDefault(false)
            whisperAsrInstalled = runtime.offlineAsr.verifyInstalled()
            wakeWordModelInstalled = runCatching {
                runtime.audioModelInstaller.isWakeWordInstalled()
            }.getOrDefault(false)
            environmentalSoundModelInstalled = runCatching {
                runtime.audioModelInstaller.installedEnvironmentalSoundModelOrNull() != null
            }.getOrDefault(false)
            sileroVadModelInstalled = runCatching {
                runtime.audioModelInstaller.installedSileroVadModelOrNull() != null
            }.getOrDefault(false)
            audioInstallStatus = when {
                wakeWordModelInstalled && whisperAsrInstalled && sileroVadModelInstalled ->
                    "Wake Word, Whisper Tiny and Silero VAD are installed and hash-verified. Enable Always-Ready Audio to arm the local listener."
                else ->
                    "Core Wake Word, Whisper Tiny and Silero VAD weights are bundled in the APK. They are copied to private storage and hash-verified automatically when Always-Ready Audio starts; no extra voice-model download is required."
            }
        }
        Card(
            colors = CardDefaults.cardColors(containerColor = Panel),
            shape = RoundedCornerShape(16.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, if (wakeWordModelInstalled && whisperAsrInstalled) Color(0xFF397B59) else Line)
        ) {
            Column(
                Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("BUNDLED LOCAL VOICE ENGINE", color = Silver, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (wakeWordModelInstalled && whisperAsrInstalled) "WAKE WORD + OFFLINE ASR VERIFIED"
                    else "MODEL ASSETS INCLUDED · FIRST ACTIVATION INSTALLS THEM",
                    color = if (wakeWordModelInstalled && whisperAsrInstalled) Color(0xFF75D49B) else Muted,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(audioInstallStatus, color = Muted, fontSize = 9.sp, lineHeight = 14.sp)
                Text(
                    "English “Deadshot” wake phrase · multilingual Whisper Tiny transcription · Silero speech segmentation. These run locally on the phone. Large Qwen Master Brain weights are the only separately downloaded brain model.",
                    color = Muted, fontSize = 9.sp, lineHeight = 14.sp
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("ENVIRONMENTAL SOUND MONITORING", color = Silver, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        Text(
                            if (environmentMonitoringEnabled) "Owner opt-in saved · optional AudioSet model"
                            else "Off by default · no environmental sound analysis",
                            color = Muted, fontSize = 8.sp, lineHeight = 12.sp
                        )
                    }
                    Switch(
                        checked = environmentMonitoringEnabled,
                        onCheckedChange = { enabled ->
                            environmentMonitoringEnabled = enabled
                            com.deadshot.ai.core.audio.AudioMonitoringPreferences.setEnvironmentMonitoringEnabled(context, enabled)
                            audioInstallStatus = if (enabled) {
                                "Environmental monitoring preference saved. Install the optional AudioSet model to activate it."
                            } else {
                                "Environmental monitoring disabled."
                            }
                        }
                    )
                }
                OutlinedButton(
                    onClick = {
                        audioInstallBusy = true
                        audioInstallStatus = "Downloading optional AudioSet environmental sound model…"
                        audioInstallScope.launch {
                            try {
                                runtime.audioModelInstaller.installEnvironmentalSoundPack()
                                environmentalSoundModelInstalled =
                                    runtime.audioModelInstaller.installedEnvironmentalSoundModelOrNull() != null
                                audioInstallStatus = if (environmentalSoundModelInstalled) {
                                    "Optional Environmental Sound model installed and verified. Enable monitoring to activate it."
                                } else {
                                    "Environmental model installation did not produce a valid verification marker."
                                }
                            } catch (error: Throwable) {
                                audioInstallStatus = "Environmental Sound installation failed: " + (error.message ?: "unknown error")
                            } finally {
                                audioInstallBusy = false
                            }
                        }
                    },
                    enabled = !audioInstallBusy && !environmentalSoundModelInstalled,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (environmentalSoundModelInstalled) "ENVIRONMENT SOUND MODEL INSTALLED" else "INSTALL OPTIONAL ENVIRONMENT SOUND MODEL", fontSize = 9.sp)
                }
            }
        }

        val bundledTtsModels = remember(runtime.ttsAssets) { runtime.ttsAssets.models() }
        val tinySwaraInfo = bundledTtsModels.firstOrNull { it.id == "tiny-swara" }
        val mithiTinyInfo = bundledTtsModels.firstOrNull { it.id == "mithi-tiny" }
        val tinySwaraRuntimeLabel = if (tinySwaraInfo?.runtimeStatus?.startsWith("ASSETS_BUNDLED") == true) {
            "ASSET MANIFEST PRESENT · NATIVE ADAPTER NOT ACTIVE"
        } else "ASSET MANIFEST NOT AVAILABLE"
        val mithiTinyRuntimeLabel = if (mithiTinyInfo?.runtimeStatus?.startsWith("ASSETS_BUNDLED") == true) {
            "ASSET MANIFEST PRESENT · ANDROID ADAPTER NOT ACTIVE"
        } else "ASSET MANIFEST NOT AVAILABLE"
        Card(
            colors = CardDefaults.cardColors(containerColor = Panel),
            shape = RoundedCornerShape(16.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Line)
        ) {
            Column(
                Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Text("BUNDLED NARRATION MODELS · RUNTIME STATUS", color = Silver, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text(
                    "TINY-SWARA · Bengali BF/BM · $tinySwaraRuntimeLabel",
                    color = Muted, fontSize = 9.sp, lineHeight = 14.sp
                )
                Text(
                    "MITHI TINY · 11 languages · $mithiTinyRuntimeLabel",
                    color = Muted, fontSize = 9.sp, lineHeight = 14.sp
                )
                Text(
                    "These model files are packaged for a future native runtime, not yet usable as selectable voices. Current narration uses an installed Android offline TTS voice; Bengali/English availability depends on voices installed on this phone.",
                    color = Muted, fontSize = 9.sp, lineHeight = 14.sp
                )
            }
        }

        val audioCaptureEnabled by com.deadshot.ai.core.audio.AudioCaptureController.activeState.collectAsState()
        var audioCaptureStatus by remember { mutableStateOf("Microphone is off. No audio is being captured.") }
        val audioPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
            contract = androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) {
                context.getSharedPreferences("deadshot_voice_preferences", android.content.Context.MODE_PRIVATE)
                    .edit().putBoolean("wake_consent_prompted", true).putBoolean("always_ready_voice_enabled", true).apply()
                runCatching {
                    com.deadshot.ai.core.audio.AudioCaptureController.start(context)
                    audioCaptureStatus = "Always-Ready microphone service requested. Bundled Wake Word and Whisper models install and verify automatically on first activation."
                }.onFailure {
                    audioCaptureStatus = "Could not start microphone service: ${it.message ?: "Android rejected the request"}"
                }
            } else {
                context.getSharedPreferences("deadshot_voice_preferences", android.content.Context.MODE_PRIVATE)
                    .edit().putBoolean("always_ready_voice_enabled", false).apply()
                audioCaptureStatus = "Microphone permission was not granted."
            }
        }
        Card(
            colors = CardDefaults.cardColors(containerColor = Panel),
            shape = RoundedCornerShape(16.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, if (audioCaptureEnabled) Color(0xFF397B59) else Line)
        ) {
            Column(
                Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("DEADSHOT AUDIO INTELLIGENCE", color = Silver, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (audioCaptureEnabled) "MICROPHONE ACTIVE · SHARED STREAM RUNNING" else "MICROPHONE OFF",
                    color = if (audioCaptureEnabled) Color(0xFF75D49B) else Muted,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "This enables the single shared local microphone stream. Bundled DEADSHOT Wake Word, Whisper Tiny ASR and Silero VAD models install and verify on first activation. Environmental tagging remains separately opt-in.",
                    color = Muted, fontSize = 10.sp, lineHeight = 15.sp
                )
                Text(audioCaptureStatus, color = Muted, fontSize = 9.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
                                android.content.pm.PackageManager.PERMISSION_GRANTED
                            ) {
                                context.getSharedPreferences("deadshot_voice_preferences", android.content.Context.MODE_PRIVATE)
                                    .edit().putBoolean("wake_consent_prompted", true).putBoolean("always_ready_voice_enabled", true).apply()
                                com.deadshot.ai.core.audio.AudioCaptureController.start(context)
                            } else {
                                audioPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        enabled = !audioCaptureEnabled,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Crimson, contentColor = Color.White)
                    ) { Text("ENABLE ALWAYS-READY", fontSize = 9.sp) }
                    OutlinedButton(
                        onClick = {
                            com.deadshot.ai.core.audio.AudioCaptureController.stop(context)
                            context.getSharedPreferences("deadshot_voice_preferences", android.content.Context.MODE_PRIVATE)
                                .edit().putBoolean("always_ready_voice_enabled", false).apply()
                            audioCaptureStatus = "Always-Ready voice disabled by owner."
                        },
                        enabled = audioCaptureEnabled,
                        modifier = Modifier.weight(1f)
                    ) { Text("STOP AUDIO", fontSize = 9.sp) }
                }
            }
        }

        SecurityNote(
            "OWNER-TRIGGERED PHONE COMMANDS",
            "In Chat, use exact commands: “Deadshot go back”, “Deadshot go home”, “Deadshot open recent apps”, “Deadshot open notifications”, “Deadshot open quick settings”, or “Deadshot inspect screen”. Bangla equivalents are supported. Screen inspection reads accessible foreground text only—not a screenshot or OCR—skips password fields and does not collect in the background or upload screen text."
        )
        SecurityNote(
            "OWNER APPROVAL",
            "Sensitive actions such as publishing, sending messages, payments, account changes and deleting data must ask for approval before execution."
        )
        SecurityNote(
            "ANDROID PERMISSIONS",
            "Microphone, Accessibility and screen capture are requested only when the related feature is enabled. Android permission dialogs cannot be bypassed."
        )
        SecurityNote(
            "BACKEND SKILLS",
            "All 15 specialist roles stay behind the Master Brain. Research can fetch public scholarly metadata from Crossref and Europe PMC; the remaining production roles still need their real media, analytics and account engines."
        )
        SecurityNote(
            "OFFLINE BANGLA & MULTILINGUAL TTS ASSETS",
            if (runtime.ttsAssets.isBundled) {
                val models = runtime.ttsAssets.models().joinToString(" + ") { it.name }
                val sizeMb = runtime.ttsAssets.bundledSizeBytes() / (1024L * 1024L)
                "$models · about $sizeMb MB bundled in this APK. These are model assets only; the native eSpeak/ONNX and Mithi Android inference adapters must pass validation before they are shown as active offline voices."
            } else {
                "tiny-swara and Mithi Tiny assets are not present in this APK build."
            }
        )
        SecurityNote(
            "BUNDLED OFFLINE MASTER BRAIN",
            "The Full Offline APK includes the pinned Qwen3.5-2B GGUF weights. On first launch DEADSHOT copies the bundled model into app-private storage, verifies the GGUF header and pinned SHA-256, checks available RAM, then loads the local text engine. This setup does not require mobile data or a separate model download. Keep at least 1 GiB free."
        )
        SecurityNote(
            "CREATOR PROJECT PRIVACY",
            "Creator scripts, project metadata and version snapshots are encrypted at rest using an Android Keystore AES-GCM key. The raw encryption key is not stored in project files."
        )
        SecurityNote(
            "NO ROOT",
            "DEADSHOT uses supported Android APIs and does not attempt to bypass the device's security boundaries."
        )

        Text("DEVICE STATUS", color = Silver, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
        DeviceInfoRow("Device", "${profile.manufacturer} ${profile.model}")
        DeviceInfoRow("Android", "${profile.androidRelease} · API ${profile.apiLevel}")
        DeviceInfoRow("Total RAM", "%.2f GB".format(profile.totalRamBytes / gb))
        DeviceInfoRow("Available RAM", "%.2f GB".format(profile.availableRamBytes / gb))
        DeviceInfoRow("Free app storage", "%.2f GB".format(profile.availableDataBytes / gb))
        Text("Device and storage values are read from Android when this page opens. They can change while the app is running.", color = Muted, fontSize = 9.sp, lineHeight = 14.sp)
    }
}

@Composable
private fun SecurityStatusCard(title: String, status: String, description: String, onClick: () -> Unit) {
    val statusColor = when {
        status.contains("ERROR", true) || status.contains("BLOCKED", true) || status.contains("NO AI PROVIDER", true) ->
            Color(0xFFFF8999)
        status.contains("READY", true) -> Color(0xFF75D49B)
        else -> Color(0xFFFFC66D)
    }
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(16.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Line)
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = Silver, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp)
                Text(status, color = statusColor, fontSize = 8.sp, fontWeight = FontWeight.Bold)
            }
            Text(description, color = Muted, fontSize = 10.sp, lineHeight = 15.sp)
            Text("OPEN SETTINGS  →", color = Color(0xFF64CBEF), fontSize = 9.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun SecurityNote(title: String, description: String) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Line)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(13.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box(Modifier.padding(top = 4.dp).size(6.dp).background(Crimson, CircleShape))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = Silver, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text(description, color = Muted, fontSize = 10.sp, lineHeight = 15.sp)
            }
        }
    }
}

@Composable
private fun DeviceInfoRow(label: String, value: String) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(12.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Line)
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = Muted, fontSize = 10.sp)
            Text(value, color = Silver, fontSize = 10.sp, fontWeight = FontWeight.Medium)
        }
    }
}
