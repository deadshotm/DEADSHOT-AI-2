package com.deadshot.ai.core.workflow

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/**
 * Process-death-safe continuation for an already owner-approved, private YouTube upload.
 * The encrypted journal is authoritative; the worker never creates or refreshes approval.
 */
class CreatorYouTubeUploadWorker(
    appContext: Context,
    params: androidx.work.WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val jobId = inputData.getString(KEY_JOB_ID)
            ?.takeIf { it.matches(Regex("[A-Za-z0-9._-]{4,96}")) }
            ?: return Result.failure()

        return try {
            val store = CreatorYouTubePublishJobStore(
                File(applicationContext.filesDir, "creator-projects"),
                AndroidKeystoreCreatorProjectDataProtector()
            )
            val job = store.get(jobId) ?: return Result.failure()
            if (job.state == CreatorYouTubeJobState.UPLOADED_PRIVATE ||
                job.state == CreatorYouTubeJobState.PUBLISHED
            ) return Result.success()
            if (job.visibility != CreatorYouTubeVisibility.PRIVATE) return Result.failure()
            val video = File(job.videoPath)
            if (!video.isFile || !video.canRead() || video.length() <= 0L) return Result.failure()

            val oauth = GoogleYouTubeOAuthSession(applicationContext)
            val api = CreatorYouTubeApiClient(oauth, publishJobs = store)
            api.resumableUploadEngine.upload(jobId, video)
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (expired: CreatorYouTubeUploadSessionExpiredException) {
            // Session expiry invalidates the transfer. A new owner approval is required.
            Result.failure()
        } catch (failure: IOException) {
            if (runAttemptCount < MAX_TRANSIENT_RETRIES) Result.retry() else Result.failure()
        } catch (failure: Exception) {
            // Missing OAuth consent, invalid approval, changed content and policy failures
            // are not transient and must not be retried in the background.
            Result.failure()
        }
    }

    companion object {
        const val KEY_JOB_ID = "creator_youtube_job_id"
        private const val MAX_TRANSIENT_RETRIES = 5
        private const val WORK_PREFIX = "deadshot-youtube-upload-"

        fun enqueue(context: Context, jobId: String) {
            require(jobId.matches(Regex("[A-Za-z0-9._-]{4,96}"))) { "Invalid YouTube job ID." }
            val request = OneTimeWorkRequestBuilder<CreatorYouTubeUploadWorker>()
                .setInputData(workDataOf(KEY_JOB_ID to jobId))
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag(WORK_PREFIX + jobId)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(WORK_PREFIX + jobId, ExistingWorkPolicy.KEEP, request)
        }

        fun cancel(context: Context, jobId: String) {
            require(jobId.matches(Regex("[A-Za-z0-9._-]{4,96}"))) { "Invalid YouTube job ID." }
            WorkManager.getInstance(context.applicationContext)
                .cancelUniqueWork(WORK_PREFIX + jobId)
        }
    }
}
