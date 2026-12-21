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
import com.deadshot.ai.core.media.CreatorCompressedAudioDecoder
import com.deadshot.ai.core.media.CreatorShortsThumbnailAutomation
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
import com.deadshot.ai.core.media.CreatorTimelineAsset
import com.deadshot.ai.core.media.CreatorTimelineClip
import com.deadshot.ai.core.media.CreatorTimelineClaimMapper
import com.deadshot.ai.core.media.CreatorTimelineDataVisual
import com.deadshot.ai.core.media.CreatorChartType
import com.deadshot.ai.core.media.CreatorVisualTreatment
import com.deadshot.ai.core.media.CreatorTimelineDataVisualDraftParser
import com.deadshot.ai.core.media.CreatorTimelineProjectStore
import com.deadshot.ai.core.media.CreatorTimelineAudioTrackResolver
import com.deadshot.ai.core.media.CreatorTimelineTrustContext
import com.deadshot.ai.core.media.CreatorTimelineTrack
import com.deadshot.ai.core.media.CreatorTimelineValidator
import com.deadshot.ai.core.workflow.AndroidKeystoreCreatorProjectDataProtector
import com.deadshot.ai.core.workflow.CreatorYouTubePublishJobStore
import com.deadshot.ai.core.workflow.CreatorYouTubePublishJob
import com.deadshot.ai.core.workflow.CreatorYouTubePublishApproval
import com.deadshot.ai.core.workflow.CreatorYouTubeVisibility
import com.deadshot.ai.core.workflow.CreatorYouTubeMetadataDraftFactory
import com.deadshot.ai.core.workflow.sha256
import com.deadshot.ai.core.workflow.CreatorYouTubeUploadWorker
import com.deadshot.ai.core.workflow.CreatorDeliveryInput
import com.deadshot.ai.core.workflow.CreatorDeliveryPackager
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToLong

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
    var dataVisualClipId by remember(projectId) { mutableStateOf("") }
    var dataVisualTitle by remember(projectId) { mutableStateOf("") }
    var dataVisualSubtitle by remember(projectId) { mutableStateOf("") }
    var dataVisualClaimId by remember(projectId) { mutableStateOf("") }
    var dataVisualRows by remember(projectId) { mutableStateOf("") }
    var audioAssetId by remember(projectId) { mutableStateOf("") }
    var audioTrack by remember(projectId) { mutableStateOf(CreatorTimelineTrack.MUSIC) }
    var audioStartSeconds by remember(projectId) { mutableStateOf("0") }
    var audioGain by remember(projectId) { mutableStateOf("1") }
    var audioFadeInSeconds by remember(projectId) { mutableStateOf("0") }
    var audioFadeOutSeconds by remember(projectId) { mutableStateOf("0") }
    var assetRecords by remember(projectId) { mutableStateOf<List<CreatorTrustedAssetRecord>>(emptyList()) }
    var licenseEvidenceText by remember(projectId) { mutableStateOf("") }
    var assetDescriptionText by remember(projectId) { mutableStateOf("") }
    var finalFile by remember(projectId) { mutableStateOf<File?>(null) }
    var shortFiles by remember(projectId) { mutableStateOf<List<File>>(emptyList()) }
    var thumbnailFiles by remember(projectId) { mutableStateOf<List<File>>(emptyList()) }
    var metadataFile by remember(projectId) { mutableStateOf<File?>(null) }
    var deliveryZip by remember(projectId) { mutableStateOf<File?>(null) }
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
        dataVisualClipId = loaded.project?.clips
            ?.firstOrNull {
                it.visualTreatment == CreatorVisualTreatment.ANIMATED_CHART ||
                    it.visualTreatment == CreatorVisualTreatment.ANIMATED_MAP
            }?.id
            ?: loaded.project?.clips?.firstOrNull { it.track.isVisual }?.id.orEmpty()
        narrationTracks = narrationManifest?.chunks.orEmpty()
        narrationVoice = narrationManifest?.voiceName.orEmpty()
        artifact = loaded.artifact
        finalFile = loaded.finalExport?.file
        val deliveryDirectory = File(context.filesDir, "creator-projects/$projectId/generated/delivery")
        shortFiles = (1..3).map { File(deliveryDirectory, "short-${it.toString().padStart(2, '0')}.mp4") }.filter { it.isFile && it.length() > 0L }
        thumbnailFiles = deliveryDirectory.listFiles()?.filter {
            it.isFile && it.name.matches(Regex("thumbnail-[0-9]{2}\\.jpg")) && it.length() > 0L
        }?.sortedBy { it.name }.orEmpty()
        metadataFile = File(deliveryDirectory, "Creator-Metadata.txt").takeIf { it.isFile && it.length() > 0L }
        deliveryZip = File(deliveryDirectory, "final-delivery.zip").takeIf { it.isFile && it.length() > 0L }
        approval = loaded.approval
        trust = loaded.trust
        evidenceRecords = loaded.evidence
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
    val canPreview = projectValue != null && narrationTracks.isNotEmpty() &&
        validator?.mayRenderPreview == true && !busy
    val canFinalRender = projectValue != null && narrationTracks.isNotEmpty() &&
        approval?.ownerConfirmed == true && validator?.mayRenderFinal == true && !busy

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
                        audioTracks = withContext(Dispatchers.IO) { narrationTracks + CreatorTimelineAudioTrackResolver.resolve(selected, assetLibrary).map { it.track } },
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
                            "audio/wav", "audio/x-wav", "audio/wave" -> "wav"
                            "audio/mpeg", "audio/mp3" -> "mp3"
                            "audio/aac" -> "aac"
                            "audio/mp4", "audio/x-m4a" -> "m4a"
                            "audio/flac", "audio/x-flac" -> "flac"
                            else -> throw IllegalArgumentException("Unsupported media type: ${mime ?: "unknown"}")
                        }
                        val temporary = File.createTempFile("deadshot-import-", ".$extension", context.cacheDir)
                        try {
                            val input = context.contentResolver.openInputStream(uri)
                                ?: throw IllegalStateException("Selected media could not be opened.")
                            input.use { source -> FileOutputStream(temporary).use { target -> source.copyTo(target); target.fd.sync() } }
                            val activeContext = currentCoroutineContext()
                            val compressed = extension in setOf("mp3", "aac", "m4a", "flac")
                            val decodedWav = if (compressed) {
                                val decoded = File.createTempFile("deadshot-decoded-", ".wav", context.cacheDir).also { it.delete() }
                                try {
                                    CreatorCompressedAudioDecoder().decodeToWav(
                                        source = temporary,
                                        destination = decoded,
                                        declaredMime = mime ?: "application/octet-stream",
                                        checkActive = { activeContext.ensureActive() }
                                    )
                                } catch (failure: Exception) {
                                    decoded.delete()
                                    throw failure
                                }
                                decoded
                            } else null
                            try {
                                assetLibrary.importAsset(
                                    source = decodedWav ?: temporary,
                                    id = "asset-${System.currentTimeMillis()}",
                                    sourceReference = "${assetDescriptionText.trim()} | original MIME: ${mime ?: "unknown"} | selected source URI: $uri"
                                )
                            } finally {
                                decodedWav?.delete()
                            }
                        } finally { temporary.delete() }
                    }
                    assetRecords = withContext(Dispatchers.IO) { assetLibrary.listRecords() }
                    assetDescriptionText = ""
                    if (imported.mimeType == "audio/wav") audioAssetId = imported.id
                    stage = "Imported ${imported.id}. Rights remain UNREVIEWED until you provide license evidence."
                } catch (failure: Exception) {
                    errorMessage = failure.message ?: "Asset import failed."
                } finally { busy = false }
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

    fun addTimelineAudioClip() {
        val selected = project ?: return
        if (busy) return
        val selectedId = audioAssetId.trim()
        val startSeconds = audioStartSeconds.toDoubleOrNull()
        val gain = audioGain.toFloatOrNull()
        val fadeInSeconds = audioFadeInSeconds.toDoubleOrNull()
        val fadeOutSeconds = audioFadeOutSeconds.toDoubleOrNull()
        if (selectedId.isBlank() || startSeconds == null || gain == null || fadeInSeconds == null || fadeOutSeconds == null ||
            !startSeconds.isFinite() || startSeconds < 0.0 || !gain.isFinite() || gain !in 0f..4f ||
            !fadeInSeconds.isFinite() || fadeInSeconds < 0.0 || !fadeOutSeconds.isFinite() || fadeOutSeconds < 0.0
        ) {
            errorMessage = "Choose a WAV asset and enter valid non-negative times/fades and gain (0–4)."
            return
        }
        busy = true
        errorMessage = ""
        renderJob?.cancel()
        renderJob = scope.launch {
            try {
                val prepared = withContext(Dispatchers.IO) {
                    val record = assetLibrary.record(selectedId)
                    require(record.mimeType == "audio/wav") { "Choose an imported WAV audio asset." }
                    require(record.rights == CreatorAssetRights.CLEARED_FOR_COMMERCIAL_USE &&
                        !record.licenseEvidence.isNullOrBlank()) {
                        "Clear this WAV asset's commercial-use rights and record evidence before adding it to the timeline."
                    }
                    val format = CreatorPcmWavReader.inspect(assetLibrary.resolve(selectedId))
                    require(format.channels in 1..2 && format.bitsPerSample == 16) {
                        "Audio must be 16-bit mono/stereo PCM WAV."
                    }
                    require(selected.canvas.frameRateNumerator > 0 && selected.canvas.frameRateDenominator > 0) {
                        "Timeline frame rate is invalid."
                    }
                    val fps = selected.canvas.frameRateNumerator.toDouble() / selected.canvas.frameRateDenominator.toDouble()
                    require(fps.isFinite() && fps > 0.0 && fps <= 60.0) { "Timeline frame rate is invalid." }
                    val startFrame = (startSeconds * fps).roundToLong()
                    require(startFrame in 0 until selected.durationFrames) { "Audio start time must be inside the project duration." }
                    val sourceSeconds = format.frameCount.toDouble() / format.sampleRate.toDouble()
                    val durationFrames = minOf((sourceSeconds * fps).roundToLong(), selected.durationFrames - startFrame)
                    require(durationFrames > 0L) { "WAV contains no usable audio at this timeline position." }
                    val fadeInFrames = (fadeInSeconds * fps).roundToLong()
                    val fadeOutFrames = (fadeOutSeconds * fps).roundToLong()
                    require(Math.addExact(fadeInFrames, fadeOutFrames) <= durationFrames) {
                        "Fade-in and fade-out together cannot exceed the audio clip duration."
                    }
                    val existing = selected.assets.firstOrNull { it.id == record.id }
                    require(existing == null || (existing.sha256.equals(record.sha256, true) &&
                        existing.sourceReference == record.sourceReference)) {
                        "This WAV asset ID is already bound to different content/provenance in the timeline."
                    }
                    Triple(record, CreatorTimelineClip(
                        id = "audio-${System.currentTimeMillis()}",
                        track = audioTrack,
                        startFrame = startFrame,
                        durationFrames = durationFrames,
                        assetIds = listOf(record.id),
                        audioGain = gain,
                        audioFadeInFrames = fadeInFrames,
                        audioFadeOutFrames = fadeOutFrames
                    ), existing == null)
                }
                val record = prepared.first
                val clip = prepared.second
                val updated = selected.copy(
                    assets = if (prepared.third) selected.assets + CreatorTimelineAsset(record.id, record.sha256, record.sourceReference) else selected.assets,
                    clips = selected.clips + clip
                )
                withContext(Dispatchers.IO) {
                    CreatorTimelineAudioTrackResolver.resolve(updated, assetLibrary)
                    timelineStore.save(updated)
                }
                project = updated
                artifact = null
                approval = null
                finalFile = null
                reviewed = false
                stage = "Added ${clip.track} clip ${clip.id}. Previous preview approval was invalidated; generate and review a new preview."
            } catch (failure: Exception) {
                errorMessage = failure.message ?: "Could not add the licensed audio clip."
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

    /**
     * Owner-authored, source-linked chart/map data entry. Numeric values and coordinates
     * are never taken from free-form model output: the source claim must already be VERIFIED.
     */
    fun saveStructuredDataVisual(kind: String) {
        val selectedProject = project ?: return
        if (busy) return
        val clipId = dataVisualClipId.trim()
        val clip = selectedProject.clips.singleOrNull { it.id == clipId }
        if (clip == null || !clip.track.isVisual) {
            errorMessage = "Choose an existing visual clip ID from this saved timeline."
            return
        }
        if (clip.beatIds.size != 1) {
            errorMessage = "Choose a visual clip that represents exactly one narration beat so its source claim can be linked without ambiguity."
            return
        }
        val sourceClaimId = dataVisualClaimId.trim()
        if (sourceClaimId !in trust.verifiedClaimIds ||
            evidenceRecords.none { it.claimId == sourceClaimId && it.status == CreatorClaimReviewStatus.VERIFIED }
        ) {
            errorMessage = "The chart/map source claim must already be owner-verified in the research ledger."
            return
        }
        val title = dataVisualTitle.trim()
        val subtitle = dataVisualSubtitle.trim()
        if (title.isBlank() || title.length > 100 || subtitle.length > 200) {
            errorMessage = "Enter a title (1–100 characters) and optional subtitle (up to 200 characters)."
            return
        }

        val data = try {
            when (kind) {
                "LINE", "BAR" -> CreatorTimelineDataVisual(
                    clipId = clipId,
                    title = title,
                    subtitle = subtitle,
                    sourceClaimId = sourceClaimId,
                    chartType = if (kind == "LINE") CreatorChartType.LINE else CreatorChartType.BAR,
                    chartPoints = CreatorTimelineDataVisualDraftParser.parseChartRows(dataVisualRows)
                )
                "MAP" -> CreatorTimelineDataVisual(
                    clipId = clipId,
                    title = title,
                    subtitle = subtitle,
                    sourceClaimId = sourceClaimId,
                    mapPoints = CreatorTimelineDataVisualDraftParser.parseMapRows(dataVisualRows)
                )
                else -> throw IllegalArgumentException("Unknown data visual type.")
            }
        } catch (failure: IllegalArgumentException) {
            errorMessage = failure.message ?: "The chart/map rows are invalid."
            return
        }

        val treatment = if (kind == "MAP") {
            CreatorVisualTreatment.ANIMATED_MAP
        } else {
            CreatorVisualTreatment.ANIMATED_CHART
        }
        val motion = if (kind == "MAP") {
            "Progressively reveal the route between the supplied source-linked coordinates."
        } else {
            "Reveal the supplied source-linked chart values in sequence."
        }
        val updatedClip = clip.copy(
            claimIds = (clip.claimIds + sourceClaimId).distinct(),
            assetIds = emptyList(),
            visualTreatment = treatment,
            motionDescription = motion,
            headlineText = title,
            supportingText = subtitle.takeIf { it.isNotBlank() }
        )
        var updated = selectedProject.copy(
            clips = selectedProject.clips.map { if (it.id == clipId) updatedClip else it },
            dataVisuals = selectedProject.dataVisuals.filterNot { it.clipId == clipId } + data
        )
        // Keep the narration-beat evidence graph consistent with the source claim attached
        // to this visual. The mapper also synchronizes all visual clips representing each beat.
        clip.beatIds.forEach { beatId ->
            val beat = updated.narrationBeats.singleOrNull { it.id == beatId }
            if (beat == null) {
                errorMessage = "The selected visual refers to a missing narration beat."
                return
            }
            updated = CreatorTimelineClaimMapper.mapVerifiedClaims(
                project = updated,
                beatId = beatId,
                claimIds = (beat.claimIds.filter { it in trust.verifiedClaimIds } + sourceClaimId).distinct(),
                verifiedClaimIds = trust.verifiedClaimIds
            )
        }
        val report = CreatorTimelineValidator.validate(updated, trust)
        val visualBlockers = report.blockers.filter {
            it.subjectId == clipId && (
                it.code.startsWith("CHART_") ||
                    it.code.startsWith("MAP_") ||
                    it.code.startsWith("DATA_VISUAL")
                )
        }
        if (visualBlockers.isNotEmpty()) {
            errorMessage = visualBlockers.joinToString("\n") { "${it.code}: ${it.message}" }
            return
        }

        busy = true
        errorMessage = ""
        renderJob?.cancel()
        renderJob = scope.launch {
            try {
                withContext(Dispatchers.IO) { timelineStore.save(updated) }
                project = updated
                artifact = null
                approval = null
                finalFile = null
                reviewed = false
                stage = "Source-linked ${kind.lowercase()} visual saved. The old preview approval was invalidated; generate and review a fresh preview."
            } catch (failure: Exception) {
                errorMessage = failure.message ?: "Could not save the structured chart/map data."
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
                        audioTracks = withContext(Dispatchers.IO) { narrationTracks + CreatorTimelineAudioTrackResolver.resolve(selected, assetLibrary).map { it.track } },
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
                shortFiles = emptyList()
                thumbnailFiles = emptyList()
                metadataFile = null
                deliveryZip = null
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

    fun generateShortsAndThumbnails() {
        val selected = project ?: return
        if (finalFile?.isFile != true) { errorMessage = "Render and independently verify the long-form documentary first."; return }
        if (busy) return
        busy = true
        errorMessage = ""
        stage = "Preparing three vertical Shorts and five thumbnail options…"
        progress = 0f
        renderJob?.cancel()
        renderJob = scope.launch {
            val activeContext = currentCoroutineContext()
            val frameProvider = CreatorAndroidAssetFrameProvider(assetLibrary)
            try {
                val outputDirectory = File(context.filesDir, "creator-projects/$projectId/generated/delivery")
                if (!outputDirectory.exists() && !outputDirectory.mkdirs()) throw IllegalStateException("Could not create the private delivery-assets directory.")
                val allAudioTracks = withContext(Dispatchers.IO) {
                    narrationTracks + CreatorTimelineAudioTrackResolver.resolve(selected, assetLibrary).map { it.track }
                }
                val generated = withContext(Dispatchers.IO) {
                    CreatorShortsThumbnailAutomation().generate(
                        project = selected,
                        trust = trust,
                        audioTracks = allAudioTracks,
                        evidence = evidenceRecords,
                        outputDirectory = outputDirectory,
                        assetFrameProvider = frameProvider,
                        shortCount = 3,
                        thumbnailCount = 5,
                        checkActive = { activeContext.ensureActive() },
                        onProgress = { label, completed, total ->
                            scope.launch(Dispatchers.Main.immediate) {
                                stage = label
                                progress = if (total > 0L) (completed.toFloat() / total).coerceIn(0f, 1f) else 0f
                            }
                        }
                    )
                }
                shortFiles = generated.shortVideos
                thumbnailFiles = generated.thumbnails
                metadataFile = generated.metadataText
                deliveryZip = null
                stage = "Generated exactly three Shorts, five thumbnail options and metadata/references TXT."
                progress = 1f
            } catch (cancelled: CancellationException) {
                stage = "Shorts/thumbnail generation cancelled. Completed files have been preserved."
                throw cancelled
            } catch (failure: Exception) {
                errorMessage = failure.message ?: "Shorts/thumbnail generation failed."
                stage = "Delivery asset generation blocked or failed."
            } finally {
                frameProvider.close()
                busy = false
            }
        }
    }

    fun buildDeliveryZip() {
        val documentary = finalFile?.takeIf { it.isFile } ?: return
        val shorts = shortFiles.filter { it.isFile && it.length() > 0L }
        val thumbnails = thumbnailFiles.filter { it.isFile && it.length() > 0L }
        val metadata = metadataFile?.takeIf { it.isFile && it.length() > 0L }
        if (shorts.size != 3 || thumbnails.size !in setOf(3, 5) || metadata == null) {
            errorMessage = "Delivery ZIP requires the final documentary, exactly three Shorts, one metadata TXT and three or five thumbnails."
            return
        }
        if (busy) return
        busy = true
        errorMessage = ""
        stage = "Building and verifying the exact delivery ZIP…"
        renderJob = scope.launch {
            try {
                val directory = File(context.filesDir, "creator-projects/$projectId/generated/delivery")
                val result = CreatorDeliveryPackager().packageDelivery(
                    CreatorDeliveryInput(documentary, shorts, metadata, thumbnails),
                    File(directory, "final-delivery.zip")
                )
                deliveryZip = result.archive
                stage = "Verified delivery ZIP · ${result.entryNames.size} files · SHA-256 ${result.archiveSha256.take(16)}…"
                progress = 1f
            } catch (cancelled: CancellationException) {
                stage = "Delivery ZIP creation cancelled."
                throw cancelled
            } catch (failure: Exception) {
                errorMessage = failure.message ?: "Delivery ZIP verification failed."
                stage = "Delivery packaging blocked or failed."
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
                title = "TRUSTED VISUAL ASSETS · ${assetRecords.size}",
                body = if (assetRecords.isEmpty()) "No described video footage has been imported into this project's private asset library." else assetRecords.joinToString("\\n") { "${it.id} · ${it.mimeType} · ${it.rights} · ${it.byteCount / 1024L} KB · ${it.sourceReference.take(100)}" },
                warning = assetRecords.any { it.rights != CreatorAssetRights.CLEARED_FOR_COMMERCIAL_USE }
            )
            OutlinedTextField(
                value = assetDescriptionText,
                onValueChange = { assetDescriptionText = it },
                label = { Text("What does this asset show or contain? Add source/provenance details") },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
                supportingText = { Text("Describe the imported media and its source. Only import material you are allowed to use; do not enter passwords or private data.") }
            )
            OutlinedButton(
                onClick = { assetPicker.launch(arrayOf("video/mp4", "video/webm", "audio/wav", "audio/mpeg", "audio/aac", "audio/mp4", "audio/flac", "audio/x-flac")) },
                enabled = !busy && assetDescriptionText.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("IMPORT DESCRIBED VIDEO / WAV ASSET")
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
            val wavAssets = assetRecords.filter { it.mimeType == "audio/wav" }
            StatusPanel(
                title = "TIMELINE SOUNDTRACK ASSETS · ${wavAssets.size} WAV FILES",
                body = if (wavAssets.isEmpty()) "Import 16-bit mono/stereo PCM WAV music, ambience or sound effects. Commercial-use licence evidence is required."
                    else wavAssets.joinToString("\\n") { "${it.id} · ${it.rights} · ${it.byteCount / 1024L} KB · ${it.sourceReference.take(72)}" },
                warning = wavAssets.any { it.rights != CreatorAssetRights.CLEARED_FOR_COMMERCIAL_USE }
            )
            if (wavAssets.isNotEmpty()) {
                OutlinedTextField(value = audioAssetId, onValueChange = { audioAssetId = it },
                    label = { Text("WAV asset ID") }, modifier = Modifier.fillMaxWidth(), enabled = !busy)
                Text("AUDIO ROLE", color = PreviewMuted, fontSize = 9.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(CreatorTimelineTrack.MUSIC, CreatorTimelineTrack.AMBIENCE, CreatorTimelineTrack.SOUND_EFFECTS).forEach { role ->
                        OutlinedButton(onClick = { audioTrack = role }, enabled = !busy) {
                            Text(if (audioTrack == role) "✓ ${role.name}" else role.name)
                        }
                    }
                }
                OutlinedTextField(value = audioStartSeconds, onValueChange = { audioStartSeconds = it },
                    label = { Text("Start time (seconds)") }, modifier = Modifier.fillMaxWidth(), enabled = !busy)
                OutlinedTextField(value = audioGain, onValueChange = { audioGain = it },
                    label = { Text("Clip gain (0–4; safe role gain is applied automatically)") },
                    modifier = Modifier.fillMaxWidth(), enabled = !busy)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = audioFadeInSeconds, onValueChange = { audioFadeInSeconds = it },
                        label = { Text("Fade in (s)") }, modifier = Modifier.weight(1f), enabled = !busy)
                    OutlinedTextField(value = audioFadeOutSeconds, onValueChange = { audioFadeOutSeconds = it },
                        label = { Text("Fade out (s)") }, modifier = Modifier.weight(1f), enabled = !busy)
                }
                OutlinedButton(onClick = ::addTimelineAudioClip,
                    enabled = !busy && wavAssets.any { it.id == audioAssetId.trim() && it.rights == CreatorAssetRights.CLEARED_FOR_COMMERCIAL_USE },
                    modifier = Modifier.fillMaxWidth()) { Text("ADD RIGHTS-CLEARED WAV TO TIMELINE") }
            }
            val timelineAudioClips = projectValue.clips.filter {
                it.track == CreatorTimelineTrack.MUSIC || it.track == CreatorTimelineTrack.AMBIENCE ||
                    it.track == CreatorTimelineTrack.SOUND_EFFECTS
            }
            StatusPanel(
                title = "TIMELINE AUDIO CLIPS · ${timelineAudioClips.size}",
                body = if (timelineAudioClips.isEmpty()) "No music, ambience or SFX clips are attached yet."
                    else timelineAudioClips.joinToString("\\n") {
                        "${it.track} · ${it.id} · start ${it.startFrame}f · duration ${it.durationFrames}f · gain ${it.audioGain} · fades ${it.audioFadeInFrames}/${it.audioFadeOutFrames}f"
                    },
                warning = timelineAudioClips.any { clip ->
                    projectValue.assets.none { asset -> asset.id in clip.assetIds } ||
                        clip.assetIds.any { id -> id !in trust.commerciallyClearedAssetIds }
                }
            )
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
                title = "SOURCE-LINKED DATA VISUAL AUTHORING",
                body = "Choose a visual clip and an owner-verified claim. Chart rows use Label,Value (2–24 rows); map rows use Label,Latitude,Longitude in decimal degrees (2–50 rows). Copy exact values from the reviewed source; no AI-generated estimates are accepted here.",
                warning = false
            )
            Text(
                "AVAILABLE VERIFIED CLAIMS: " + evidenceRecords.filter { it.status == CreatorClaimReviewStatus.VERIFIED }.joinToString { it.claimId }.ifBlank { "none yet" },
                color = PreviewMuted,
                fontSize = 9.sp
            )
            Text(
                "VISUAL CLIPS: " + projectValue.clips.filter { it.track.isVisual }
                    .joinToString(" · ") { "${it.id} [${it.visualTreatment ?: "unset"}]" }
                    .ifBlank { "No visual clips exist in this timeline." },
                color = PreviewMuted,
                fontSize = 9.sp
            )
            OutlinedTextField(
                value = dataVisualClipId,
                onValueChange = { dataVisualClipId = it },
                label = { Text("Existing visual clip ID") },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy
            )
            OutlinedTextField(
                value = dataVisualTitle,
                onValueChange = { dataVisualTitle = it },
                label = { Text("Chart / map title") },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy
            )
            OutlinedTextField(
                value = dataVisualSubtitle,
                onValueChange = { dataVisualSubtitle = it },
                label = { Text("Subtitle (optional)") },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy
            )
            OutlinedTextField(
                value = dataVisualClaimId,
                onValueChange = { dataVisualClaimId = it },
                label = { Text("Owner-verified source claim ID") },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy
            )
            OutlinedTextField(
                value = dataVisualRows,
                onValueChange = { dataVisualRows = it },
                label = { Text("Data rows — one per line") },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
                minLines = 4,
                supportingText = { Text("Chart: Year,Value · Map: Location,Latitude,Longitude. No header row; plain decimal numbers only.") }
            )
            OutlinedButton(
                onClick = { saveStructuredDataVisual("LINE") },
                enabled = !busy && dataVisualRows.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) { Text("SAVE AS ANIMATED LINE CHART") }
            OutlinedButton(
                onClick = { saveStructuredDataVisual("BAR") },
                enabled = !busy && dataVisualRows.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) { Text("SAVE AS ANIMATED BAR CHART") }
            OutlinedButton(
                onClick = { saveStructuredDataVisual("MAP") },
                enabled = !busy && dataVisualRows.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) { Text("SAVE AS ANIMATED COORDINATE MAP") }
            if (projectValue.dataVisuals.isNotEmpty()) {
                StatusPanel(
                    title = "SAVED DATA VISUALS · ${projectValue.dataVisuals.size}",
                    body = projectValue.dataVisuals.joinToString("\n") {
                        "${it.clipId} · ${if (it.chartType != null) it.chartType.name else "MAP"} · ${it.title} · claim ${it.sourceClaimId}"
                    },
                    warning = false
                )
            }

            StatusPanel(
                title = "NARRATION INPUT",
                body = if (narrationTracks.isEmpty()) {
                    "No complete SHA-256 verified offline Android TTS WAV manifest was found for this project."
                } else {
                    "$narrationVoice · ${narrationTracks.size} verified WAV chunks · music/ambience/SFX tracks have not been attached yet."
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

        finalFile?.takeIf { it.isFile }?.let { file ->
            projectValue?.let { project -> CreatorYouTubePublishPanel(project, evidenceRecords, file) }
        }
        finalFile?.takeIf { it.isFile }?.let {
            StatusPanel(
                title = "SHORTS & THUMBNAILS · ${shortFiles.size}/3 SHORTS · ${thumbnailFiles.size} THUMBNAILS",
                body = metadataFile?.let { "Metadata/references: ${it.name} · ${it.length() / 1024L} KiB" }
                    ?: "Generate three vertical Shorts, three or five thumbnail options and the metadata/references TXT.",
                warning = shortFiles.size != 3 || thumbnailFiles.size !in setOf(3, 5) || metadataFile?.isFile != true
            )
            Button(
                onClick = ::generateShortsAndThumbnails,
                enabled = !busy && projectValue != null && narrationTracks.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = PreviewAccent)
            ) { Text(if (busy) "GENERATING DELIVERY ASSETS…" else "GENERATE 3 SHORTS + 5 THUMBNAILS") }
            Button(
                onClick = ::buildDeliveryZip,
                enabled = !busy && shortFiles.count { it.isFile } == 3 &&
                    thumbnailFiles.count { it.isFile } in setOf(3, 5) && metadataFile?.isFile == true,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF286B52))
            ) { Text("BUILD & VERIFY FINAL DELIVERY ZIP") }
            deliveryZip?.takeIf { it.isFile }?.let { zip ->
                StatusPanel(
                    title = "FINAL DELIVERY ZIP VERIFIED",
                    body = "${zip.name} · ${zip.length() / (1024L * 1024L)} MiB · final documentary + 3 Shorts + metadata TXT + ${thumbnailFiles.size} thumbnails.",
                    warning = false
                )
            }
        }
        StatusPanel(
            title = "YOUTUBE PUBLISHING · APPROVAL REQUIRED",
            body = if (deliveryZip?.isFile == true) {
                "The final documentary, exactly three Shorts, metadata/references TXT and ${thumbnailFiles.size} thumbnails are packaged in a verified delivery ZIP. YouTube upload remains a separate owner-approved action."
            } else if (finalFile?.isFile == true) {
                "Final documentary passed independent media QA. Generate and verify the three Shorts, metadata/references TXT and thumbnail options to unlock the exact delivery ZIP. YouTube upload remains a separate owner-approved action."
            } else {
                "After final render and independent QA, the system must still generate and validate the three Shorts, metadata/references TXT and thumbnail options before the exact delivery ZIP can be built. Upload and publication must wait for your explicit approval."
            },
            warning = true
        )
        Text(
            "Preview/export use verified narration and trusted asset IDs. MP3/AAC/FLAC sources are decoded to PCM WAV before mixing; factual claims and commercial rights still require reviewed evidence. This screen never invents those inputs.",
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

@Composable
private fun CreatorYouTubePublishPanel(
    project: CreatorTimelineProject,
    evidence: List<CreatorResearchEvidence>,
    videoFile: File
) {
    val context = LocalContext.current
    val store = remember(context) {
        CreatorYouTubePublishJobStore(
            File(context.filesDir, "creator-projects"),
            AndroidKeystoreCreatorProjectDataProtector()
        )
    }
    val draft = remember(project.id, videoFile.absolutePath, evidence.size) {
        CreatorYouTubeMetadataDraftFactory.create(
            project = project,
            evidence = evidence,
            language = "en",
            categoryId = "27",
            madeForKids = false
        )
    }
    var title by remember(project.id, videoFile.absolutePath) { mutableStateOf(draft.title) }
    var description by remember(project.id, videoFile.absolutePath) { mutableStateOf(draft.description) }
    var madeForKids by remember(project.id, videoFile.absolutePath) { mutableStateOf(false) }
    var ownerApproved by remember(project.id, videoFile.absolutePath) { mutableStateOf(false) }
    var status by remember(project.id, videoFile.absolutePath) { mutableStateOf("Review the exact metadata and approve a PRIVATE upload.") }
    var error by remember(project.id, videoFile.absolutePath) { mutableStateOf("") }

    StatusPanel(
        title = "YOUTUBE PRIVATE UPLOAD · OWNER APPROVAL",
        body = "This queues the exact final MP4 and reviewed metadata for a PRIVATE upload. Public release, scheduling and visibility changes are not automatic.",
        warning = false
    )
    OutlinedTextField(
        value = title,
        onValueChange = { title = it; ownerApproved = false },
        label = { Text("YouTube title · max 100 characters") },
        modifier = Modifier.fillMaxWidth()
    )
    OutlinedTextField(
        value = description,
        onValueChange = { description = it; ownerApproved = false },
        label = { Text("YouTube description · references and chapters included") },
        modifier = Modifier.fillMaxWidth(),
        minLines = 5
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = madeForKids, onCheckedChange = { madeForKids = it; ownerApproved = false })
        Text("This video is made for kids", color = PreviewText, fontSize = 11.sp)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = ownerApproved, onCheckedChange = { ownerApproved = it })
        Text("I reviewed this exact MP4 and metadata and approve uploading it as PRIVATE.", color = PreviewText, fontSize = 11.sp)
    }
    Button(
        onClick = {
            error = ""
            try {
                require(ownerApproved) { "Explicit owner approval is required before upload." }
                require(videoFile.isFile && videoFile.canRead() && videoFile.length() > 0L) {
                    "The final MP4 is missing or unreadable."
                }
                val metadata = draft.copy(
                    title = title.trim(),
                    description = description.trim(),
                    madeForKids = madeForKids
                )
                val validation = metadata.validate()
                require(validation.isEmpty()) { validation.joinToString(" ") }
                val videoHash = creatorPublishFileSha256(videoFile)
                val metadataHash = metadata.sha256()
                val jobId = "yt-" + UUID.randomUUID().toString()
                store.saveDraft(
                    CreatorYouTubePublishJob(
                        id = jobId,
                        projectId = project.id,
                        videoPath = videoFile.canonicalPath,
                        videoSha256 = videoHash,
                        metadata = metadata,
                        metadataSha256 = metadataHash,
                        visibility = CreatorYouTubeVisibility.PRIVATE
                    )
                )
                store.approve(
                    jobId,
                    CreatorYouTubePublishApproval(
                        videoSha256 = videoHash,
                        metadataSha256 = metadataHash,
                        visibility = CreatorYouTubeVisibility.PRIVATE,
                        approvedAtEpochMillis = System.currentTimeMillis(),
                        ownerConfirmed = true
                    )
                )
                CreatorYouTubeUploadWorker.enqueue(context, jobId)
                ownerApproved = false
                status = "PRIVATE upload queued. WorkManager will resume it after process death or network recovery. Job: $jobId"
            } catch (failure: Exception) {
                error = failure.message ?: "Could not queue the approved YouTube upload."
            }
        },
        enabled = ownerApproved,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(containerColor = PreviewAccent)
    ) { Text("APPROVE & QUEUE PRIVATE YOUTUBE UPLOAD") }
    Text(status, color = PreviewMuted, fontSize = 10.sp)
    if (error.isNotBlank()) StatusPanel(title = "UPLOAD NOT QUEUED", body = error, warning = true)
}

private fun creatorPublishFileSha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
