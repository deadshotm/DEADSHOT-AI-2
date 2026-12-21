package com.deadshot.ai.core.workflow

import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.security.MessageDigest
import kotlin.math.min
import kotlinx.coroutines.CancellationException

class CreatorYouTubeUploadSessionExpiredException(message: String) : IOException(message)

sealed class CreatorYouTubeUploadServerState {
    data class Incomplete(val nextOffset: Long) : CreatorYouTubeUploadServerState()
    data class Complete(val videoId: String) : CreatorYouTubeUploadServerState()
}

/**
 * HTTP boundary for the resumable protocol. The production API adapter owns OAuth and HTTP;
 * this coordinator owns job identity, encrypted checkpointing and restart recovery.
 */
interface CreatorYouTubeResumableUploadTransport {
    suspend fun createSession(metadata: CreatorYouTubeMetadata, totalBytes: Long): String
    suspend fun querySession(sessionUrl: String, totalBytes: Long): CreatorYouTubeUploadServerState
    suspend fun uploadChunk(
        sessionUrl: String,
        file: File,
        startOffset: Long,
        chunkBytes: Int,
        totalBytes: Long
    ): CreatorYouTubeUploadServerState
}

/**
 * Resumable private upload coordinator.
 *
 * The encrypted job journal stores the server-issued session URL and the last acknowledged byte
 * offset. On restart the server is queried first; its Range header is authoritative, so a lost
 * response cannot cause the already-accepted part of a chunk to be uploaded twice.
 */
class CreatorYouTubeResumableUploadEngine(
    private val transport: CreatorYouTubeResumableUploadTransport,
    private val jobs: CreatorYouTubePublishJobStore,
    private val chunkSizeBytes: Int = DEFAULT_CHUNK_BYTES
) {
    suspend fun upload(
        jobId: String,
        file: File,
        onProgress: (acknowledgedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): CreatorYouTubePublishJob {
        require(chunkSizeBytes >= MIN_CHUNK_BYTES && chunkSizeBytes % MIN_CHUNK_BYTES == 0) {
            "YouTube chunk size must be a positive multiple of 256 KiB."
        }
        require(file.isFile && file.canRead() && file.length() > 0L) {
            "The approved MP4 is missing, unreadable or empty."
        }

        var job = jobs.get(jobId) ?: throw IOException("YouTube publish job not found.")
        require(job.videoPath.isNotBlank() &&
            File(job.videoPath).canonicalFile == file.canonicalFile) {
            "The selected MP4 does not match the approved job path."
        }
        require(job.visibility == CreatorYouTubeVisibility.PRIVATE) {
            "Resumable uploads must be staged as private."
        }
        require(job.metadataSha256.equals(job.metadata.sha256(), ignoreCase = true)) {
            "The approved metadata snapshot has changed."
        }
        require(fileSha256(file).equals(job.videoSha256, ignoreCase = true)) {
            "The MP4 changed after owner approval; create and approve a new publish job."
        }

        job = when (job.state) {
            CreatorYouTubeJobState.APPROVED, CreatorYouTubeJobState.FAILED -> jobs.beginUpload(jobId)
            CreatorYouTubeJobState.UPLOAD_PENDING -> jobs.resumeUpload(jobId)
            else -> throw IllegalStateException("This YouTube job is not ready for upload or resume.")
        }

        val totalBytes = file.length()
        try {
            var sessionUrl = job.uploadSessionUrl
            if (sessionUrl == null) {
                sessionUrl = transport.createSession(job.metadata, totalBytes)
                job = jobs.saveUploadSession(jobId, sessionUrl, totalBytes)
            } else {
                require(job.uploadTotalBytes == totalBytes) {
                    "The approved MP4 size changed after the upload session was created."
                }
                validateYouTubeUploadSessionUrl(sessionUrl)
            }

            var serverState = transport.querySession(sessionUrl, totalBytes)
            if (serverState is CreatorYouTubeUploadServerState.Complete) {
                return jobs.markUploadedPrivate(jobId, serverState.videoId)
            }

            var offset = (serverState as CreatorYouTubeUploadServerState.Incomplete).nextOffset
            require(offset in 0L..totalBytes) { "YouTube returned an invalid resumable upload offset." }
            jobs.recordUploadOffset(jobId, offset)
            onProgress(offset, totalBytes)

            while (offset < totalBytes) {
                val count = min(chunkSizeBytes.toLong(), totalBytes - offset).toInt()
                serverState = transport.uploadChunk(sessionUrl, file, offset, count, totalBytes)
                when (serverState) {
                    is CreatorYouTubeUploadServerState.Complete ->
                        return jobs.markUploadedPrivate(jobId, serverState.videoId)
                    is CreatorYouTubeUploadServerState.Incomplete -> {
                        val next = serverState.nextOffset
                        require(next > offset && next <= totalBytes) {
                            "YouTube did not acknowledge forward progress for the uploaded chunk."
                        }
                        offset = next
                        jobs.recordUploadOffset(jobId, offset)
                        onProgress(offset, totalBytes)
                    }
                }
            }

            // Some endpoints may acknowledge the last byte range with 308 before returning the
            // completed resource. Confirm completion rather than guessing that upload succeeded.
            serverState = transport.querySession(sessionUrl, totalBytes)
            if (serverState is CreatorYouTubeUploadServerState.Complete) {
                return jobs.markUploadedPrivate(jobId, serverState.videoId)
            }
            throw IOException("YouTube acknowledged all bytes but has not returned a completed video ID.")
        } catch (cancelled: CancellationException) {
            runCatching { jobs.recordUploadInterruption(jobId, "Upload paused by owner or Android process cancellation.") }
            throw cancelled
        } catch (expired: CreatorYouTubeUploadSessionExpiredException) {
            runCatching { jobs.invalidateExpiredUploadSession(jobId, expired.message ?: "YouTube upload session expired.") }
            throw expired
        } catch (error: Exception) {
            runCatching {
                jobs.recordUploadInterruption(
                    jobId,
                    error.message ?: error.javaClass.simpleName
                )
            }
            throw error
        }
    }

    private fun fileSha256(file: File): String = FileInputStream(file).use { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(256 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val MIN_CHUNK_BYTES = 256 * 1024
        const val DEFAULT_CHUNK_BYTES = 8 * 1024 * 1024
    }
}
