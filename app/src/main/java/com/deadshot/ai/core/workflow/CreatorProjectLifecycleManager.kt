package com.deadshot.ai.core.workflow

import java.io.File
import java.io.IOException

/**
 * Coordinates permanent project deletion across the text history, editable timeline,
 * imported assets, narration/evidence files, preview approvals and final MP4 artifacts.
 * Soft delete and archive remain owned by CreatorProjectHistoryStore.
 */
class CreatorProjectLifecycleManager(
    private val filesDirectory: File,
    private val historyStore: CreatorProjectHistoryStore
) {
    fun permanentlyDelete(projectId: String): Boolean {
        require(PROJECT_ID.matches(projectId)) { "Creator project ID is invalid." }
        if (historyStore.get(projectId) == null) return false

        // Remove all media and evidence first. Keep the recoverable text-history record
        // until every app-private artifact directory has been removed successfully.
        deleteChild(File(filesDirectory, "creator-media/creator-timelines"), projectId)
        deleteChild(File(filesDirectory, "creator-projects"), projectId)
        deleteChild(File(filesDirectory, "creator-projects/preview-approvals"), projectId)

        if (!historyStore.permanentlyDelete(projectId)) {
            throw IOException("Project media was removed, but the text-history record could not be deleted.")
        }
        return true
    }

    private fun deleteChild(parent: File, childName: String) {
        val canonicalRoot = filesDirectory.canonicalFile
        val canonicalParent = parent.canonicalFile
        require(canonicalParent.path.startsWith(canonicalRoot.path + File.separator)) {
            "Project storage parent resolves outside the app-private files directory."
        }
        if (!canonicalParent.exists()) return
        require(canonicalParent.isDirectory) { "Project storage parent is not a directory." }
        val child = File(canonicalParent, childName).canonicalFile
        require(child.parentFile == canonicalParent) { "Project deletion path escapes its storage root." }
        if (child.exists() && !child.deleteRecursively()) {
            throw IOException("Could not permanently remove project storage at ${child.name}.")
        }
    }

    private companion object {
        val PROJECT_ID = Regex("^[A-Za-z0-9._-]{4,64}$")
    }
}
