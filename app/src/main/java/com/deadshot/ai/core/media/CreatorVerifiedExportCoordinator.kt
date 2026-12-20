package com.deadshot.ai.core.media

import java.io.File

/**
 * Production boundary that couples a final render to an independent post-commit MP4 inspection.
 *
 * Callers must persist the returned receipt with the project/version and pass it to the delivery
 * packager. A failed inspection removes the untrusted output so it cannot be mistaken for a
 * deliverable. This does not replace owner preview approval or the timeline trust gates.
 */
data class CreatorVerifiedExportResult(
    val export: CreatorMp4ExportResult,
    val qa: CreatorIndependentMediaQaReceipt
)

class CreatorVerifiedExportCoordinator(
    private val exportPipeline: CreatorMp4ExportPipeline = CreatorMp4ExportPipeline(),
    private val independentQa: CreatorIndependentMediaQa = CreatorIndependentMediaQa()
) {
    suspend fun exportAndInspect(
        project: CreatorTimelineProject,
        trust: CreatorTimelineTrustContext,
        audioTracks: List<CreatorAudioMixTrack>,
        approval: CreatorPreviewApproval,
        destination: File,
        assetFrameProvider: CreatorTimelineAssetFrameProvider? = null,
        onProgress: ((stage: String, completed: Long, total: Long) -> Unit)? = null
    ): CreatorVerifiedExportResult {
        val export = exportPipeline.exportFinal(
            project = project,
            trust = trust,
            audioTracks = audioTracks,
            approval = approval,
            destination = destination,
            assetFrameProvider = assetFrameProvider,
            onProgress = onProgress
        )
        val receipt = independentQa.inspect(project, trust, export)
        if (!receipt.passed) {
            // The output failed an independent gate; never leave it at the requested final path.
            if (export.file.exists() && !export.file.delete()) {
                throw IllegalStateException(
                    "Independent media QA failed and the rejected MP4 could not be removed: " +
                        receipt.issues.joinToString { it.code }
                )
            }
            throw CreatorIndependentMediaQaException(receipt)
        }
        return CreatorVerifiedExportResult(export, receipt)
    }
}

class CreatorIndependentMediaQaException(
    val receipt: CreatorIndependentMediaQaReceipt
) : IllegalStateException(
    "Independent media QA rejected the final MP4: " +
        receipt.issues.joinToString { "${it.code}: ${it.message}" }
)
