package com.deadshot.ai.core.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import java.io.File

/**
 * Connects timeline asset IDs to the trusted private asset library.
 * Video frames are decoded on demand; the previous decoded video frame is recycled to bound memory.
 * Caller must close this provider when the preview/export session ends.
 */
class CreatorAndroidAssetFrameProvider(
    private val library: CreatorTrustedAssetLibrary,
    private val frameRate: Double = 30.0
) : CreatorTimelineAssetFrameProvider, AutoCloseable {
    private var cachedVideoId: String? = null
    private var cachedVideoFrame: Bitmap? = null
    private var cachedFrameIndex: Long? = null
    private var activeRetriever: MediaMetadataRetriever? = null

    init { require(frameRate > 0.0 && frameRate <= 60.0) }

    @Synchronized
    override fun frameFor(asset: CreatorTimelineAsset, timelineFrame: Long): Bitmap? {
        require(timelineFrame >= 0L)
        val record = library.record(asset.id)
        require(record.sha256.equals(asset.sha256, ignoreCase = true)) {
            "Timeline asset hash does not match the trusted private library record."
        }
        val file = library.resolve(asset.id)
        return when (record.mimeType) {
            "image/jpeg", "image/png", "image/webp" -> {
                if (cachedVideoId == asset.id && cachedVideoFrame != null && !cachedVideoFrame!!.isRecycled) {
                    cachedVideoFrame
                } else {
                    clearCachedFrame()
                    BitmapFactory.decodeFile(file.absolutePath)?.also {
                        cachedVideoId = asset.id
                        cachedFrameIndex = -1L
                        cachedVideoFrame = it
                    }
                }
            }
            "video/mp4", "video/webm" -> decodeVideoFrame(asset.id, file, timelineFrame)
            else -> throw IllegalArgumentException("Asset ${asset.id} is not a supported visual image/video.")
        }
    }

    private fun decodeVideoFrame(id: String, file: File, timelineFrame: Long): Bitmap? {
        if (cachedVideoId == id && cachedFrameIndex == timelineFrame &&
            cachedVideoFrame != null && !cachedVideoFrame!!.isRecycled
        ) return cachedVideoFrame

        if (cachedVideoId != id || activeRetriever == null) {
            clearCachedFrame()
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                activeRetriever = retriever
                cachedVideoId = id
            } catch (error: Exception) {
                retriever.release()
                throw error
            }
        }

        cachedVideoFrame?.takeUnless { it.isRecycled }?.recycle()
        cachedVideoFrame = null
        cachedFrameIndex = null
        val timeUs = (timelineFrame.toDouble() * 1_000_000.0 / frameRate).toLong()
        return activeRetriever?.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)?.also {
            cachedFrameIndex = timelineFrame
            cachedVideoFrame = it
        }
    }

    private fun clearCachedFrame() {
        cachedVideoFrame?.takeUnless { it.isRecycled }?.recycle()
        cachedVideoFrame = null
        cachedVideoId = null
        cachedFrameIndex = null
        runCatching { activeRetriever?.release() }
        activeRetriever = null
    }

    @Synchronized
    override fun close() {
        clearCachedFrame()
    }
}
