package com.deadshot.ai

import android.content.Context
import android.media.MediaPlayer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.deadshot.ai.core.media.CreatorAudioMixTrack
import com.deadshot.ai.core.media.CreatorPcmWavReader
import com.deadshot.ai.core.media.CreatorSoundtrackAssignment
import com.deadshot.ai.core.media.CreatorSoundtrackRole
import com.deadshot.ai.core.media.CreatorSoundtrackTrackStore
import com.deadshot.ai.core.media.CreatorAndroidAssetFrameProvider
import com.deadshot.ai.core.media.CreatorResearchEvidenceLedger
import com.deadshot.ai.core.media.CreatorResearchEvidence
import com.deadshot.ai.core.media.CreatorClaimReviewStatus
import com.deadshot.ai.core.media.CreatorTrustedAssetLibrary
import com.deadshot.ai.core.media.CreatorTrustedAssetRecord
import com.deadshot.ai.core.media.CreatorAssetRights
import com.deadshot.ai.core.media.CreatorVerifiedExportCoordinator
import com.deadshot.ai.core.media.CreatorIndependentMediaQa
import com.deadshot.ai.core.media.CreatorMp4PreviewPipeline
import com.deadshot.ai.core.media.CreatorNarrationManifestLoader
import com.deadshot.ai.core.media.CreatorPreviewApproval
import com.deadshot.ai.core.media.CreatorPreviewApprovalStore
import com.deadshot.ai.core.media.CreatorPreviewArtifactStore
import com.deadshot.ai.core.media.CreatorPreviewArtifact
import com.deadshot.ai.core.media.CreatorFinalExportArtifact
import com.deadshot.ai.core.media.CreatorTimelineProject
import com.deadshot.ai.core.media.CreatorTimelineClaimMapper
import com.deadshot.ai.core.media.CreatorTimelineProjectStore
import com.deadshot.ai.core.media.CreatorTimelineTrustContext
import com.deadshot.ai.core.media.CreatorTimelineValidator
import com.deadshot.ai.core.workflow.AndroidKeystoreCreatorProjectDataProtector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private val PreviewBackground = Color(0xFF07090D)
private val PreviewPanel = Color(0xFF141A24)
private val PreviewText = Color(0xFFE8EDF5)
private val PreviewMuted = Color(0xFF98A5B7)
private val PreviewAccent = Color(0xFF438EFF)
private val PreviewWarning = Color(0xFFFFC66D)

private data class LoadedCreatorPreviewState(
    val project: CreatorTimelineProject?,
    val narration: com.deadshot.ai.core.media.CreatorNarrationManifest?,
    val artifact: CreatorPreviewArtifact?,
    val finalExport: CreatorFinalExportArtifact?,
    val approval: CreatorPreviewApproval?,
    val trust: CreatorTimelineTrustContext,
    val evidence: List<CreatorResearchEvidence>
)

private fun creatorTimelineSha256(project: CreatorTimelineProject): String =
    java.security.MessageDigest.getInstance("SHA-256")
        .digest(com.deadshot.ai.core.media.CreatorTimelineProjectCodec.encode(project).toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

/**
 * Project-bound Creator preview and final-export surface.
 *
 * This screen loads only previously persisted structured timeline data. It will not translate
 * storyboard prose into clips or invent trusted evidence, licensed assets, decoded footage or audio.
 */
@Composable
fun CreatorTimelinePreviewScreen(
    projectId: String,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val protector = remember(context) { AndroidKeystoreCreatorProjectDataProtector() }
    val timelineStore = remember(context) {
        CreatorTimelineProjectStore(File(context.filesDir, "creator-media"), protector)
    }
    val approvalStore = remember(context) {
        CreatorPreviewApprovalStore(File(context.filesDir, "creator-projects"), protector)
    }
    val previewArtifactStore = remember(context) {
        CreatorPreviewArtifactStore(File(context.filesDir, "creator-projects"), protector)
    }
    val soundtrackStore = remember(context) {
        CreatorSoundtrackTrackStore(File(context.filesDir, "creator-projects"), protector)
    }
    val previewPipeline = remember { CreatorMp4PreviewPipeline() }
    val assetLibrary = remember(projectId) { CreatorTrustedAssetLibrary(File(context.filesDir, "creator-projects/$projectId/assets")) }
    val evidenceLedger = remember(projectId) { CreatorResearchEvidenceLedger(File(context.filesDir, "creator-projects/$projectId")) }
    val verifiedExportCoordinator = remember { CreatorVerifiedExportCoordinator() }
    val scope = rememberCoroutineScope()
    val videoView = remember(context) { VideoView(context) }

    var project by remember(projectId) { mutableStateOf<CreatorTimelineProject?>(null) }
    var narrationTracks by remember(projectId) { mutableStateOf<List<CreatorAudioMixTrack>>(emptyList()) }
    var narrationVoice by remember(projectId) { mutableStateOf("") }
    var artifact by remember(projectId) { mutableStateOf<CreatorPreviewArtifact?>(null) }
    var approval by remember(projectId) { mutableStateOf<CreatorPreviewApproval?>(null) }
    var trust by remember(projectId) { mutableStateOf(CreatorTimelineTrustContext()) }
    var evidenceRecords by remember(projectId) { mutableStateOf<List<CreatorResearchEvidence>>(emptyList()) }
    var claimMappingDrafts by remember(projectId) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var assetRecords by remember(projectId) { mutableStateOf<List<CreatorTrustedAssetRecord>>(emptyList()) }
    var soundtrackAssignments by remember(projectId) { mutableStateOf<List<CreatorSoundtrackAssignment>>(emptyList()) }
    var soundtrackStoreReady by remember(projectId) { mutableStateOf(false) }
    var soundtrackRole by remember(projectId) { mutableStateOf(CreatorSoundtrackRole.MUSIC) }
    var soundtrackGainText by remember(projectId) { mutableStateOf("0.8") }
    var soundtrackStartSecondsText by remember(projectId) { mutableStateOf("0") }
    var soundtrackFadeInSecondsText by remember(projectId) { mutableStateOf("2") }
    var soundtrackFadeOutSecondsText by remember(projectId) { mutableStateOf("2") }
    var soundtrackDescriptionText by remember(projectId) { mutableStateOf("") }
    var licenseEvidenceText by remember(projectId) { mutableStateOf("") }
    var assetDescriptionText by remember(projectId) { mutableStateOf("") }
    var finalFile by remember(projectId) { mutableStateOf<File?>(null) }
    var busy by remember(projectId) { mutableStateOf(false) }
    var reviewed by remember(projectId) { mutableStateOf(false) }
    var stage by remember(projectId) { mutableStateOf("Loading saved timeline…") }
    var progress by remember(projectId) { mutableStateOf(0f) }
    var errorMessage by remember(projectId) { mutableStateOf("") }
    var renderJob by remember(projectId) { mutableStateOf<Job?>(null) }


    LaunchedEffect(projectId) {
        val loaded = withContext(Dispatchers.IO) {
            val saved = timelineStore.load(projectId)
            val narration = CreatorNarrationManifestLoader.loadLatest(File(context.filesDir, "creator-projects"), projectId)
            val savedArtifact = saved?.let {
                runCatching { previewArtifactStore.load(projectId, creatorTimelineSha256(it)) }.getOrNull()
            }
            val storedApproval = runCatching { approvalStore.load(projectId) }.getOrNull()
            val savedApproval = storedApproval?.takeIf {
                savedArtifact != null &&
                    it.previewSha256.equals(savedArtifact.sha256, ignoreCase = true) &&
                    it.timelineSha256.equals(savedArtifact.timelineSha256, ignoreCase = true)
            }
            val trustSnapshot = evidenceLedger.timelineTrustContext(assetLibrary)
            val savedFinal = savedArtifact?.let {
                if (saved != null && CreatorTimelineValidator.validate(saved, trustSnapshot).mayRenderFinal) {
                    runCatching { previewArtifactStore.loadFinal(projectId, it.timelineSha256, it.sha256) }.getOrNull()
                } else null
            }
            val evidence = evidenceLedger.listRecords()
            assetRecords = assetLibrary.listRecords()
            LoadedCreatorPreviewState(saved, narration, savedArtifact, savedFinal, savedApproval, trustSnapshot, evidence)
        }
        val narrationManifest = loaded.narration
        project = loaded.project
        narrationTracks = narrationManifest?.chunks.orEmpty()
        narrationVoice = narrationManifest?.voiceName.orEmpty()
        artifact = loaded.artifact
        finalFile = loaded.finalExport?.file
        approval = loaded.approval
        trust = loaded.trust
        evidenceRecords = loaded.evidence
        val loadedSoundtrack = withContext(Dispatchers.IO) {
            runCatching { soundtrackStore.load(projectId) }
        }
        if (loadedSoundtrack.isSuccess) {
            soundtrackAssignments = loadedSoundtrack.getOrNull().orEmpty()
            soundtrackStoreReady = true
        } else {
            soundtrackStoreReady = false
            // Never expose an older approved final as current when the audio mix cannot be authenticated.
            soundtrackAssignments = emptyList()
            approval = null
            artifact = null
            finalFile = null
            reviewed = false
            errorMessage = loadedSoundtrack.exceptionOrNull()?.message
                ?: "Could not load the saved soundtrack mix. Preview/export are locked until this data is reset."
        }
        stage = when {
            loaded.project == null -> "No structured timeline has been saved for this project."
            narrationManifest == null -> "Timeline loaded, but no verified offline narration WAV manifest exists yet."
            loaded.finalExport != null -> "A saved final MP4 with independent QA is available for this exact timeline and preview."
            loaded.artifact != null -> "A saved editor-generated review preview is ready. Watch it before approving."
            else -> "Timeline and offline narration loaded. Generate a review preview."
        }
        narrationManifest?.let { manifest ->
            val duration = manifest.totalOutputFrames * 1_000L / 48_000L
            stage += " Narration: ${manifest.chunks.size} WAV chunks · ${duration / 60_000L}m ${duration / 1_000L % 60L}s."
        }
    }

    val projectValue = project
    val validator = remember(projectValue) {
        projectValue?.let { com.deadshot.ai.core.media.CreatorTimelineValidator.validate(it, trust) }
    }
    val visualAssetRecords = assetRecords.filter { it.mimeType in setOf("image/jpeg", "image/png", "image/webp", "video/mp4", "video/webm") }
    val soundtrackRightsReady = soundtrackAssignments.all { assignment ->
        assetRecords.firstOrNull { it.id == assignment.assetId }?.let { asset ->
            asset.mimeType == "audio/wav" &&
                asset.rights == CreatorAssetRights.CLEARED_FOR_COMMERCIAL_USE &&
                !asset.licenseEvidence.isNullOrBlank()
        } == true
    }
    val canPreview = projectValue != null && narrationTracks.isNotEmpty() &&
        validator?.mayRenderPreview == true && soundtrackStoreReady && !busy
    val canFinalRender = projectValue != null && narrationTracks.isNotEmpty() &&
        approval?.ownerConfirmed == true && validator?.mayRenderFinal == true &&
        soundtrackRightsReady && soundtrackStoreReady && !busy

    fun resolveSoundtrackAudioTracks(requireCommercialClearance: Boolean): List<CreatorAudioMixTrack> =
        soundtrackAssignments.map { assignment ->
            val record = assetLibrary.record(assignment.assetId)
            require(record.mimeType == "audio/wav") {
                "Soundtrack asset ${assignment.assetId} is not a WAV file."
            }
            require(record.rights != CreatorAssetRights.REJECTED) {
                "Soundtrack asset ${assignment.assetId} was rejected during rights review."
            }
            if (requireCommercialClearance) {
                require(record.rights == CreatorAssetRights.CLEARED_FOR_COMMERCIAL_USE &&
                    !record.licenseEvidence.isNullOrBlank()) {
                    "Commercial-use license evidence is required for soundtrack asset ${assignment.assetId}."
                }
            }
            val file = assetLibrary.resolve(assignment.assetId)
            val wav = CreatorPcmWavReader.inspect(file)
            require(wav.frameCount > 0L) { "Soundtrack WAV ${assignment.assetId} contains no audio." }
            CreatorAudioMixTrack(
                file = file,
                role = assignment.role.toAudioRole(),
                startFrame = Math.multiplyExact(assignment.startMillis, 48L),
                gain = assignment.gain,
                fadeInFrames = Math.multiplyExact(assignment.fadeInMillis, 48L),
                fadeOutFrames = Math.multiplyExact(assignment.fadeOutMillis, 48L)
            )
        }

    fun saveSoundtrackAssignments(updated: List<CreatorSoundtrackAssignment>) {
        if (busy) return
        renderJob = scope.launch {
            busy = true
            errorMessage = ""
            try {
                withContext(Dispatchers.IO) {
                    // Revoke both the owner receipt and preview metadata before changing the mix.
                    // A previous preview/final export must never be mistaken for the new soundtrack.
                    approvalStore.revoke(projectId)
                    previewArtifactStore.invalidatePreview(projectId)
                    soundtrackStore.save(projectId, updated)
                }
                soundtrackAssignments = updated
                approval = null
                artifact = null
                finalFile = null
                reviewed = false
                stage = "Soundtrack mix updated. Render and review a fresh preview before final export."
            } catch (failure: Exception) {
                errorMessage = failure.message ?: "Could not save the soundtrack mix."
            } finally {
                busy = false
            }
        }
    }

    fun resetCorruptSoundtrackStore() {
        if (busy || soundtrackStoreReady) return
        renderJob = scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    approvalStore.revoke(projectId)
                    previewArtifactStore.invalidatePreview(projectId)
                    soundtrackStore.delete(projectId)
                }
                soundtrackAssignments = emptyList()
                soundtrackStoreReady = true
                approval = null
                artifact = null
                finalFile = null
                reviewed = false
                errorMessage = ""
                stage = "Corrupted soundtrack settings were reset. You can import and configure audio again."
            } catch (failure: Exception) {
                errorMessage = failure.message ?: "Could not reset the corrupt soundtrack settings."
            } finally {
                busy = false
            }
        }
    }

    fun addSoundtrackAsset(assetId: String) {
        try {
            require(soundtrackAssignments.none { it.assetId == assetId }) {
                "This audio asset is already assigned to the soundtrack."
            }
            fun secondsToMillis(raw: String, label: String): Long {
                val seconds = raw.trim().toDoubleOrNull()
                    ?: throw IllegalArgumentException("$label must be a number of seconds.")
                require(seconds.isFinite() && seconds >= 0.0 && seconds <= 86_400.0) {
                    "$label must be between 0 and 86,400 seconds."
                }
                return (seconds * 1_000.0).toLong()
            }
            val gain = soundtrackGainText.trim().toFloatOrNull()
                ?: throw IllegalArgumentException("Track gain must be a number between 0 and 4.")
            require(gain.isFinite() && gain in 0f..4f) { "Track gain must be between 0 and 4." }
            val assignment = CreatorSoundtrackAssignment(
                assetId = assetId,
                role = soundtrackRole,
                startMillis = secondsToMillis(soundtrackStartSecondsText, "Track start offset"),
                gain = gain,
                fadeInMillis = secondsToMillis(soundtrackFadeInSecondsText, "Fade-in"),
                fadeOutMillis = secondsToMillis(soundtrackFadeOutSecondsText, "Fade-out")
            )
            saveSoundtrackAssignments(soundtrackAssignments + assignment)
        } catch (failure: Exception) {
            errorMessage = failure.message ?: "Could not add the soundtrack asset."
        }
    }

    fun runPreview() {
        val selected = project ?: return
        errorMessage = ""
        busy = true
        reviewed = false
        approval = null
        finalFile = null
        stage = "Preparing proxy preview…"
        progress = 0f
        videoView.stopPlayback()
        renderJob?.cancel()
        renderJob = scope.launch {
            try {
                val previewDirectory = File(
                    context.filesDir,
                    "creator-projects/preview-approvals/$projectId/previews"
                )
                if (!previewDirectory.exists() && !previewDirectory.mkdirs()) {
                    throw IllegalStateException("Could not create the private preview directory.")
                }
                val destination = File(previewDirectory, "review-preview.mp4")
                val frameProvider = CreatorAndroidAssetFrameProvider(assetLibrary)
                val generated = try {
                    previewPipeline.renderPreview(
                        project = selected,
                        trust = trust,
                        audioTracks = narrationTracks + withContext(Dispatchers.IO) {
                            resolveSoundtrackAudioTracks(requireCommercialClearance = false)
                        },
                        destination = destination,
                        assetFrameProvider = frameProvider,
                        onProgress = { label, completed, total ->
                            scope.launch(Dispatchers.Main.immediate) {
                                stage = label
                                progress = if (total > 0L) (completed.toFloat() / total).coerceIn(0f, 1f) else 0f
                            }
                        }
                    )
                } finally {
                    frameProvider.close()
                }
                withContext(Dispatchers.IO) { previewArtifactStore.save(generated) }
                artifact = generated
                stage = "Preview ready. Watch it before approving."
                progress = 1f
            } catch (cancelled: CancellationException) {
                stage = "Preview generation cancelled."
                throw cancelled
            } catch (failure: Exception) {
                errorMessage = failure.message ?: "Preview generation failed."
                stage = "Preview blocked or failed."
            } finally {
                busy = false
            }
        }
    }

    val assetPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            renderJob = scope.launch {
                busy = true
                try {
                    val imported = withContext(Dispatchers.IO) {
                        val mime = context.contentResolver.getType(uri)?.lowercase(Locale.ROOT)
                        val extension = when (mime) {
                            "image/jpeg" -> "jpg"
                            "image/png" -> "png"
                            "image/webp" -> "webp"
                            "video/mp4" -> "mp4"
                            "video/webm" -> "webm"
                            else -> throw IllegalArgumentException("Unsupported media type: ${mime ?: "unknown"}")
                        }
                        val temporary = File.createTempFile("deadshot-import-", ".$extension", context.cacheDir)
                        try {
                            val input = context.contentResolver.openInputStream(uri)
                                ?: throw IllegalStateException("Selected media could not be opened.")
                            input.use { source -> FileOutputStream(temporary).use { target -> source.copyTo(target); target.fd.sync() } }
                            assetLibrary.importAsset(
                                source = temporary,
                                id = "asset-${System.currentTimeMillis()}",
                                sourceReference = "${assetDescriptionText.trim()} | selected source URI: $uri"
                            )
                        } finally { temporary.delete() }
                    }
                    assetRecords = withContext(Dispatchers.IO) { assetLibrary.listRecords() }
                    assetDescriptionText = ""
                    stage = "Imported ${imported.id}. AI matching uses your description; rights remain UNREVIEWED until you provide license evidence."
                } catch (failure: Exception) {
                    errorMessage = failure.message ?: "Asset import failed."
                } finally { busy = false }
            }
        }
    }

    val soundtrackAssetPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            renderJob = scope.launch {
                busy = true
                try {
                    val imported = withContext(Dispatchers.IO) {
                        val mime = context.contentResolver.getType(uri)?.lowercase(Locale.ROOT)
                        require(mime in setOf("audio/wav", "audio/x-wav", "audio/vnd.wave")) {
                            "Choose an uncompressed WAV soundtrack file. Found: ${mime ?: "unknown media type"}."
                        }
                        val temporary = File.createTempFile("deadshot-soundtrack-", ".wav", context.cacheDir)
                        try {
                            val input = context.contentResolver.openInputStream(uri)
                                ?: throw IllegalStateException("Selected soundtrack could not be opened.")
                            input.use { source ->
                                FileOutputStream(temporary).use { target ->
                                    source.copyTo(target)
                                    target.fd.sync()
                                }
                            }
                            assetLibrary.importAsset(
                                source = temporary,
                                id = "audio-${UUID.randomUUID().toString().replace("-", "")}",
                                sourceReference = "Soundtrack: ${soundtrackDescriptionText.trim()} | selected source URI: $uri"
                            )
                        } finally {
                            temporary.delete()
                        }
                    }
                    assetRecords = withContext(Dispatchers.IO) { assetLibrary.listRecords() }
                    soundtrackDescriptionText = ""
                    stage = "Imported ${imported.id}. Add it to Music, Ambience or Sound Effects, then record license evidence before final export."
                } catch (failure: Exception) {
                    errorMessage = failure.message ?: "Soundtrack import failed."
                } finally {
                    busy = false
                }
            }
        }
    }

    fun clearAssetRights(assetId: String) {
        val evidence = licenseEvidenceText.trim()
        if (evidence.isBlank() || busy) return
        renderJob = scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    assetLibrary.setRights(assetId, CreatorAssetRights.CLEARED_FOR_COMMERCIAL_USE, evidence)
                }
                assetRecords = withContext(Dispatchers.IO) { assetLibrary.listRecords() }
                trust = withContext(Dispatchers.IO) { evidenceLedger.timelineTrustContext(assetLibrary) }
                licenseEvidenceText = ""
                stage = "Commercial rights evidence saved for $assetId; timeline trust recalculated."
            } catch (failure: Exception) {
                errorMessage = failure.message ?: "Asset rights review failed."
            } finally { busy = false }
        }
    }

    fun reviewEvidence(claimId: String, status: CreatorClaimReviewStatus) {
        if (busy) return
        busy = true
        renderJob = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    evidenceLedger.review(claimId, status, "Project owner", System.currentTimeMillis())
                }
                evidenceRecords = withContext(Dispatchers.IO) { evidenceLedger.listRecords() }
                val updatedTrust = withContext(Dispatchers.IO) { evidenceLedger.timelineTrustContext(assetLibrary) }
                trust = updatedTrust
                if (project?.let { CreatorTimelineValidator.validate(it, updatedTrust).mayRenderFinal } != true) {
                    finalFile = null
                }
                stage = "Evidence review saved. Timeline trust has been recalculated."
            } catch (failure: Exception) {
                errorMessage = failure.message ?: "Evidence review failed."
            } finally {
                busy = false
            }
        }
    }

    fun saveBeatClaimMapping(beatId: String, rawIds: String) {
        val selected = project ?: return
        val verifiedIds = evidenceRecords
            .filter { it.status == CreatorClaimReviewStatus.VERIFIED }
            .map { it.claimId }
            .toSet()
        val requestedIds = rawIds.split(",").map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val unknown = requestedIds.filter { it !in verifiedIds }
        if (unknown.isNotEmpty()) {
            errorMessage = "Only owner-verified claim IDs can be linked: ${unknown.joinToString()}"
            return
        }
        val updated = try {
            CreatorTimelineClaimMapper.mapVerifiedClaims(
                project = selected,
                beatId = beatId,
                claimIds = requestedIds,
                verifiedClaimIds = verifiedIds
            )
        } catch (failure: IllegalArgumentException) {
            errorMessage = failure.message ?: "Research mapping is invalid."
            return
        }
        busy = true
        errorMessage = ""
        renderJob = scope.launch {
            try {
                withContext(Dispatchers.IO) { timelineStore.save(updated) }
                project = updated
                artifact = null
                approval = null
                finalFile = null
                reviewed = false
                stage = "Research mapping saved. The previous preview approval was invalidated; generate and review a new preview."
            } catch (failure: Exception) {
                errorMessage = failure.message ?: "Could not save research claim mapping."
            } finally {
                busy = false
            }
        }
    }

    fun approvePreview() {
        val generated = artifact ?: return
        if (!reviewed || busy) return
        busy = true
        errorMessage = ""
        renderJob = scope.launch {
            try {
                val receipt = generated.approveByOwner()
                withContext(Dispatchers.IO) { approvalStore.save(receipt) }
                approval = receipt
                stage = "Owner approval saved. Final 2K render is unlocked."
            } catch (failure: Exception) {
                errorMessage = failure.message ?: "Could not save preview approval."
            } finally {
                busy = false
            }
        }
    }

    fun renderFinal() {
        val selected = project ?: return
        val receipt = approval ?: return
        errorMessage = ""
        busy = true
        stage = "Preparing final documentary export…"
        progress = 0f
        renderJob?.cancel()
        renderJob = scope.launch {
            try {
                val outputDirectory = File(context.filesDir, "creator-projects/$projectId/render")
                if (!outputDirectory.exists() && !outputDirectory.mkdirs()) {
                    throw IllegalStateException("Could not create the final-render directory.")
                }
                val timelineHash = creatorTimelineSha256(selected)
                val destination = File(
                    outputDirectory,
                    "final-documentary-${timelineHash.take(12)}-${receipt.previewSha256.take(12)}.mp4"
                )
                val frameProvider = CreatorAndroidAssetFrameProvider(assetLibrary)
                val verified = try {
                    verifiedExportCoordinator.exportAndInspect(
                        project = selected,
                        trust = trust,
                        audioTracks = narrationTracks + withContext(Dispatchers.IO) {
                            resolveSoundtrackAudioTracks(requireCommercialClearance = true)
                        },
                        approval = receipt,
                        destination = destination,
                        assetFrameProvider = frameProvider,
                        onProgress = { label, completed, total ->
                            scope.launch(Dispatchers.Main.immediate) {
                                stage = label
                                progress = if (total > 0L) (completed.toFloat() / total).coerceIn(0f, 1f) else 0f
                            }
                        }
                    )
                } finally {
                    frameProvider.close()
                }
                val savedFinal = withContext(Dispatchers.IO) {
                    previewArtifactStore.saveFinal(
                        projectId = projectId,
                        timelineSha256 = timelineHash,
                        previewSha256 = receipt.previewSha256,
                        qa = verified.qa
                    )
                }
                finalFile = savedFinal.file
                stage = "Final MP4 passed independent media QA · ${savedFinal.qaChecks.size} checks · SHA-256 ${savedFinal.sha256.take(16)}…"
                progress = 1f
            } catch (cancelled: CancellationException) {
                stage = "Final render cancelled."
                throw cancelled
            } catch (failure: Exception) {
                errorMessage = failure.message ?: "Final MP4 export failed."
                stage = "Final export blocked or failed."
            } finally {
                busy = false
            }
        }
    }

    androidx.compose.runtime.DisposableEffect(videoView) {
        onDispose {
            renderJob?.cancel()
            videoView.stopPlayback()
        }
    }

    Column(
        Modifier.fillMaxSize()
            .background(PreviewBackground)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("MOTION STUDIO · PREVIEW", color = PreviewText, fontSize = 16.sp)
                Text("Project $projectId", color = PreviewMuted, fontSize = 10.sp)
            }
            TextButtonCompat(onClick = onBack, label = "BACK")
        }

        if (projectValue == null) {
            StatusPanel(
                title = "STRUCTURED TIMELINE NOT FOUND",
                body = "This project currently has workflow text/checkpoints only. Save an editable CreatorTimelineProject from the storyboard/scene-planning stage before video preview can run.",
                warning = true
            )
        } else {
            StatusPanel(
                title = projectValue.title,
                body = "${projectValue.canvas.width}×${projectValue.canvas.height} · ${projectValue.canvas.frameRateNumerator}/${projectValue.canvas.frameRateDenominator} fps · ${projectValue.durationFrames} frames",
                warning = false
            )
            StatusPanel(
                title = "TRUSTED VISUAL ASSETS · ${visualAssetRecords.size}",
                body = if (visualAssetRecords.isEmpty()) "No described footage or still-image assets have been imported into this project's private asset library." else visualAssetRecords.joinToString("\n") { "${it.id} · ${it.mimeType} · ${it.rights} · ${it.byteCount / 1024L} KB · ${it.sourceReference.take(100)}" },
                warning = visualAssetRecords.any { it.rights != CreatorAssetRights.CLEARED_FOR_COMMERCIAL_USE }
            )
            OutlinedTextField(
                value = assetDescriptionText,
                onValueChange = { assetDescriptionText = it },
                label = { Text("Describe this image or video and add source/provenance details") },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
                supportingText = { Text("This description helps the scene planner match the right footage. Do not enter passwords or private data.") }
            )
            OutlinedButton(
                onClick = { assetPicker.launch(arrayOf("image/jpeg", "image/png", "image/webp", "video/mp4", "video/webm")) },
                enabled = !busy && assetDescriptionText.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("IMPORT DESCRIBED VISUAL ASSET")
            }
            if (assetRecords.any { it.rights != CreatorAssetRights.CLEARED_FOR_COMMERCIAL_USE }) {
                OutlinedTextField(
                    value = licenseEvidenceText,
                    onValueChange = { licenseEvidenceText = it },
                    label = { Text("License / commercial-use evidence") },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy
                )
                assetRecords.filter { it.rights != CreatorAssetRights.CLEARED_FOR_COMMERCIAL_USE }.forEach { asset ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(asset.id, color = PreviewText, fontSize = 10.sp, modifier = Modifier.weight(1f))
                        OutlinedButton(onClick = { clearAssetRights(asset.id) }, enabled = !busy && licenseEvidenceText.isNotBlank()) { Text("CLEAR RIGHTS") }
                    }
                }
            }
            if (!soundtrackStoreReady) {
                StatusPanel(
                    title = "SOUNDTRACK DATA BLOCKED",
                    body = "Saved soundtrack settings could not be authenticated or parsed. Preview and final export are disabled to prevent an old approval from being reused with a different audio mix. Resetting removes only soundtrack assignments and revokes the previous preview approval.",
                    warning = true
                )
                OutlinedButton(
                    onClick = { resetCorruptSoundtrackStore() },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("RESET CORRUPTED SOUNDTRACK SETTINGS") }
            }
            StatusPanel(
                title = "SOUNDTRACK MIX · ${soundtrackAssignments.size} TRACKS",
                body = if (soundtrackAssignments.isEmpty()) {
                    "No music, ambience or sound effects assigned. Add licensed WAV files to create a layered documentary soundtrack."
                } else {
                    soundtrackAssignments.joinToString("\n") { item ->
                        val asset = assetRecords.firstOrNull { it.id == item.assetId }
                        "${item.role} · ${item.assetId} · gain ${item.gain} · ${item.startMillis} ms · ${asset?.rights ?: "ASSET MISSING"}"
                    }
                },
                warning = !soundtrackRightsReady
            )
            OutlinedTextField(
                value = soundtrackDescriptionText,
                onValueChange = { soundtrackDescriptionText = it },
                label = { Text("Describe this music / ambience / sound effect and its source") },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy
            )
            OutlinedButton(
                onClick = { soundtrackAssetPicker.launch(arrayOf("audio/wav", "audio/x-wav", "audio/vnd.wave")) },
                enabled = !busy && soundtrackDescriptionText.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) { Text("IMPORT WAV SOUNDTRACK ASSET") }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CreatorSoundtrackRole.values().forEach { role ->
                    OutlinedButton(
                        onClick = {
                            soundtrackRole = role
                            soundtrackGainText = when (role) {
                                CreatorSoundtrackRole.MUSIC -> "0.8"
                                CreatorSoundtrackRole.AMBIENCE -> "0.2"
                                CreatorSoundtrackRole.SOUND_EFFECT -> "0.7"
                            }
                        },
                        modifier = Modifier.weight(1f),
                        enabled = !busy
                    ) {
                        Text(if (soundtrackRole == role) "✓ ${role.name}" else role.name)
                    }
                }
            }
            OutlinedTextField(
                value = soundtrackGainText,
                onValueChange = { soundtrackGainText = it },
                label = { Text("Track gain (0–4; music is automatically ducked during narration)") },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = soundtrackStartSecondsText,
                    onValueChange = { soundtrackStartSecondsText = it },
                    label = { Text("Start (seconds)") },
                    modifier = Modifier.weight(1f),
                    enabled = !busy
                )
                OutlinedTextField(
                    value = soundtrackFadeInSecondsText,
                    onValueChange = { soundtrackFadeInSecondsText = it },
                    label = { Text("Fade in (seconds)") },
                    modifier = Modifier.weight(1f),
                    enabled = !busy
                )
                OutlinedTextField(
                    value = soundtrackFadeOutSecondsText,
                    onValueChange = { soundtrackFadeOutSecondsText = it },
                    label = { Text("Fade out (seconds)") },
                    modifier = Modifier.weight(1f),
                    enabled = !busy
                )
            }
            assetRecords.filter { it.mimeType == "audio/wav" }.forEach { audioAsset ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "${audioAsset.id} · ${audioAsset.rights}",
                        color = PreviewText,
                        fontSize = 9.sp,
                        modifier = Modifier.weight(1f)
                    )
                    val assigned = soundtrackAssignments.any { it.assetId == audioAsset.id }
                    if (assigned) {
                        OutlinedButton(
                            onClick = { saveSoundtrackAssignments(soundtrackAssignments.filterNot { it.assetId == audioAsset.id }) },
                            enabled = !busy
                        ) { Text("REMOVE") }
                    } else {
                        OutlinedButton(
                            onClick = { addSoundtrackAsset(audioAsset.id) },
                            enabled = !busy
                        ) { Text("ADD ${soundtrackRole.name}") }
                    }
                }
            }
            if (soundtrackAssignments.isNotEmpty() && !soundtrackRightsReady) {
                StatusPanel(
                    title = "FINAL EXPORT NEEDS SOUNDTRACK RIGHTS",
                    body = "Every assigned WAV track must have explicit commercial-use license evidence. The preview may include unreviewed audio for owner review, but final export remains locked.",
                    warning = true
                )
            }

            StatusPanel(
                title = "RESEARCH EVIDENCE REVIEW · ${evidenceRecords.size} CLAIMS",
                body = if (evidenceRecords.isEmpty()) "No source-backed claims have been saved to this project's evidence ledger yet." else evidenceRecords.joinToString("\n\n") { "${it.claimId} · ${it.status}\n${it.claimText}\nSource: ${it.sourceTitle} · ${it.sourceUrl}\nEvidence: ${it.supportingExcerpt}" },
                warning = evidenceRecords.any { it.status != CreatorClaimReviewStatus.VERIFIED }
            )
            evidenceRecords.filter { it.status == CreatorClaimReviewStatus.PENDING || it.status == CreatorClaimReviewStatus.NEEDS_MORE_SOURCES }.forEach { claim ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(onClick = { reviewEvidence(claim.claimId, CreatorClaimReviewStatus.VERIFIED) }, enabled = !busy) { Text("VERIFY") }
                    OutlinedButton(onClick = { reviewEvidence(claim.claimId, CreatorClaimReviewStatus.NEEDS_MORE_SOURCES) }, enabled = !busy) { Text("MORE SOURCES") }
                    OutlinedButton(onClick = { reviewEvidence(claim.claimId, CreatorClaimReviewStatus.REJECTED) }, enabled = !busy) { Text("REJECT") }
                }
            }
            val verifiedClaims = evidenceRecords.filter { it.status == CreatorClaimReviewStatus.VERIFIED }
            if (projectValue != null) {
                StatusPanel(
                    title = "MAP VERIFIED CLAIMS TO NARRATION BEATS",
                    body = if (verifiedClaims.isEmpty()) {
                        "No verified claims are available. Review source evidence first; unverified claims cannot be mapped."
                    } else {
                        "Enter one or more verified claim IDs, separated by commas, for each narration beat. Mapping changes invalidate the old preview and require a new review."
                    },
                    warning = verifiedClaims.isEmpty()
                )
                if (verifiedClaims.isNotEmpty()) {
                    Text(
                        "VERIFIED CLAIM IDS: ${verifiedClaims.joinToString { it.claimId }}",
                        color = PreviewMuted,
                        fontSize = 9.sp
                    )
                    projectValue.narrationBeats.forEach { beat ->
                        val draft = claimMappingDrafts[beat.id] ?: beat.claimIds.joinToString(", ")
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = PreviewPanel)
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(beat.id, color = PreviewText, fontSize = 10.sp)
                                OutlinedTextField(
                                    value = draft,
                                    onValueChange = { value ->
                                        claimMappingDrafts = claimMappingDrafts + (beat.id to value)
                                    },
                                    label = { Text("Verified claim IDs, comma separated") },
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = !busy
                                )
                                OutlinedButton(
                                    onClick = { saveBeatClaimMapping(beat.id, draft) },
                                    enabled = !busy
                                ) { Text("SAVE CLAIM MAPPING") }
                            }
                        }
                    }
                }
            }

            StatusPanel(
                title = "NARRATION INPUT",
                body = if (narrationTracks.isEmpty()) {
                    "No complete SHA-256 verified offline Android TTS WAV manifest was found for this project."
                } else {
                    "$narrationVoice · ${narrationTracks.size} verified WAV chunks · ${soundtrackAssignments.size} assigned music/ambience/SFX tracks."
                },
                warning = narrationTracks.isEmpty()
            )

            if (validator != null && validator.blockers.isNotEmpty()) {
                StatusPanel(
                    title = "PREVIEW BLOCKERS",
                    body = validator.blockers.take(8).joinToString("\n") { "${it.code}: ${it.message}" },
                    warning = true
                )
            }
            if (validator != null && validator.warnings.isNotEmpty()) {
                StatusPanel(
                    title = "FINAL EXPORT HOLD",
                    body = validator.warnings.take(8).joinToString("\n") { "${it.code}: ${it.message}" },
                    warning = true
                )
            }

            if (artifact != null) {
                StatusPanel(
                    title = "REVIEW PREVIEW · ${artifact!!.width}×${artifact!!.height}",
                    body = "${artifact!!.durationMillis / 1_000L}s · SHA-256 ${artifact!!.sha256.take(16)}…",
                    warning = false
                )
                AndroidView(
                    factory = { ctx ->
                        videoView.apply {
                            setBackgroundColor(android.graphics.Color.BLACK)
                            setMediaController(MediaController(ctx).also { it.setAnchorView(this) })
                        }
                    },
                    update = { view ->
                        val path = artifact!!.file.absolutePath
                        if (view.tag != path) {
                            view.tag = path
                            view.setVideoPath(path)
                            view.setOnPreparedListener { player: MediaPlayer -> player.isLooping = true }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(220.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { videoView.start() }, enabled = !busy) { Text("PLAY") }
                    OutlinedButton(onClick = { videoView.pause() }, enabled = !busy) { Text("PAUSE") }
                    OutlinedButton(onClick = { videoView.seekTo(0); videoView.start() }, enabled = !busy) { Text("REPLAY") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = reviewed, onCheckedChange = { reviewed = it }, enabled = !busy)
                    Text("I have watched and reviewed this preview.", color = PreviewText, fontSize = 11.sp)
                }
                Button(
                    onClick = ::approvePreview,
                    enabled = reviewed && !busy && approval == null,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = PreviewAccent)
                ) {
                    Text(if (approval?.ownerConfirmed == true) "PREVIEW APPROVED" else "APPROVE PREVIEW")
                }
            }

            Button(
                onClick = ::runPreview,
                enabled = canPreview,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = PreviewAccent)
            ) {
                Text(if (busy) "WORKING…" else "GENERATE 960P REVIEW PREVIEW")
            }
            Button(
                onClick = ::renderFinal,
                enabled = canFinalRender,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF286B52))
            ) {
                Text("RENDER FINAL ${projectValue.canvas.width}×${projectValue.canvas.height} MP4")
            }
        }

        if (busy) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        Text(stage, color = PreviewMuted, fontSize = 11.sp)
        if (errorMessage.isNotBlank()) {
            StatusPanel(title = "BLOCKER / ERROR", body = errorMessage, warning = true)
        }
        finalFile?.let { file ->
            StatusPanel(
                title = "FINAL DOCUMENTARY READY",
                body = "${file.name} · ${file.length() / (1024L * 1024L)} MiB · saved in app-private project storage.",
                warning = false
            )
        }
        StatusPanel(
            title = "YOUTUBE PUBLISHING · APPROVAL REQUIRED",
            body = if (finalFile?.isFile == true) {
                "Final documentary is ready locally and passed independent media QA. The delivery ZIP is still on hold until exactly three separately rendered Shorts, one metadata/references TXT and three or five thumbnail files are generated and validated. YouTube upload remains a separate owner-approved action."
            } else {
                "After final render and independent QA, the system must still generate and validate the three Shorts, metadata/references TXT and thumbnail options before the exact delivery ZIP can be built. Upload and publication must wait for your explicit approval."
            },
            warning = true
        )
        Text(
            "Preview/export currently use verified narration WAV only. Visual footage needs a trusted asset decoder and cleared source IDs; material claims need host-verified evidence. This screen never invents those inputs.",
            color = PreviewMuted,
            fontSize = 10.sp
        )
    }
}

@Composable
private fun StatusPanel(title: String, body: String, warning: Boolean) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = PreviewPanel)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, color = if (warning) PreviewWarning else PreviewAccent, fontSize = 10.sp)
            Text(body, color = PreviewText, fontSize = 11.sp, lineHeight = 16.sp)
        }
    }
}

@Composable
private fun TextButtonCompat(onClick: () -> Unit, label: String) {
    OutlinedButton(onClick = onClick) { Text(label) }
}
