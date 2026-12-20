package com.deadshot.ai.core.audio

import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import java.io.Closeable

data class SpeakerTurn(val startSeconds: Float, val endSeconds: Float, val speakerIndex: Int)

/**
 * Optional offline speaker-turn segmentation. This distinguishes speaker turns only;
 * it does not identify a real-world person. Model packs must be verified and explicitly installed.
 */
class SherpaSpeakerTurnAnalyzer(
    segmentationModelPath: String,
    embeddingModelPath: String,
    private val clusteringThreshold: Float = 0.5f,
) : Closeable {
    private val diarizer = OfflineSpeakerDiarization(
        config = OfflineSpeakerDiarizationConfig(
            segmentation = OfflineSpeakerSegmentationModelConfig(
                pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(model = segmentationModelPath),
                numThreads = 1,
                debug = false,
                provider = "cpu",
            ),
            embedding = SpeakerEmbeddingExtractorConfig(
                model = embeddingModelPath,
                numThreads = 1,
                debug = false,
                provider = "cpu",
            ),
            clustering = FastClusteringConfig(numClusters = -1, threshold = clusteringThreshold),
        )
    )

    @Synchronized fun analyze(samples: FloatArray): List<SpeakerTurn> {
        require(samples.size >= 16_000) { "At least one second of audio is required." }
        return diarizer.process(samples).map {
            SpeakerTurn(it.start, it.end, it.speaker)
        }
    }

    override fun close() = diarizer.release()
}
