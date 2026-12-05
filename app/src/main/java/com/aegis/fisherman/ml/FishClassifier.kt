package com.aegis.fisherman.ml

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable

/**
 * Offline dual-output LiteRT classifier + OOD detector for AEGIS FishGuard.
 *
 * Required Android assets (app/src/main/assets/):
 *   - ood/fishguard_mobilenetv3_ood.tflite
 *   - ood/ood_config.json
 *   - ood/centroids.json
 *   - ood/labels.json
 *   - ood/ood_model_info.json
 *   - species_metadata.json
 *
 * All inference, OOD cosine similarity, quality gating, and metadata lookups
 * run 100% offline with zero network calls.
 */
class FishClassifier(
    context: Context,
    modelAssetPath: String = DEFAULT_MODEL_ASSET,
    oodConfigAssetPath: String = DEFAULT_OOD_CONFIG_ASSET,
    centroidsAssetPath: String = DEFAULT_CENTROIDS_ASSET,
    labelsAssetPath: String = DEFAULT_LABELS_ASSET,
    modelInfoAssetPath: String = DEFAULT_MODEL_INFO_ASSET,
    metadataAssetPath: String = DEFAULT_METADATA_ASSET,
    accelerator: Accelerator = Accelerator.CPU
) : Closeable {

    data class LabelEntry(
        val index: Int,
        val datasetLabel: String,
        val displayLabel: String,
        val speciesId: String,
        val metadataLabel: String
    )

    data class SpeciesMetadata(
        val speciesId: String,
        val datasetLabel: String,
        val englishName: String?,
        val tamilName: String?,
        val scientificName: String?,
        val conservationStatus: String?,
        val catchAdvisory: String?,
        val sources: List<String>,
        val metadataVerified: Boolean
    ) {
        val hasAnyDescriptiveField: Boolean
            get() = listOf(
                englishName,
                tamilName,
                scientificName,
                conservationStatus,
                catchAdvisory
            ).any { !it.isNullOrBlank() }
    }

    data class PredictionCandidate(
        val index: Int,
        val speciesId: String,
        val datasetLabel: String,
        val displayLabel: String,
        val confidence: Float
    )

    data class InferenceMetrics(
        val modelInitMs: Double,
        val classificationInferenceMs: Double,
        val embeddingInferenceMs: Double,
        val cosineSimilarityMs: Double,
        val totalInferenceMs: Double
    )

    data class ClassificationResult(
        val status: PredictionStatus,
        val isUnknown: Boolean,
        val speciesId: String?,
        val displayLabel: String,
        val datasetLabel: String?,
        val confidence: Float?,
        val margin: Float,
        val oodScore: Float,
        val qualityStatus: String,
        val top3: List<PredictionCandidate>,
        val reason: String,
        val metadata: SpeciesMetadata?,
        val advisoryNotice: String,
        val metrics: InferenceMetrics? = null
    )

    private val model: CompiledModel
    private val oodBundle: ValidatedOodBundle
    private val labels: List<LabelEntry>
    private val metadataById: Map<String, SpeciesMetadata>
    private val metadataByLabel: Map<String, SpeciesMetadata>
    val modelInitMs: Double
    @Volatile
    private var isClosed = false

    init {
        val initStartNs = System.nanoTime()
        val assets = context.assets

        val configText = assets.open(oodConfigAssetPath).bufferedReader().use { it.readText() }
        val centroidsText = assets.open(centroidsAssetPath).bufferedReader().use { it.readText() }
        val labelsText = assets.open(labelsAssetPath).bufferedReader().use { it.readText() }
        val modelInfoText = assets.open(modelInfoAssetPath).bufferedReader().use { it.readText() }

        oodBundle = OodAssetValidator.parseAndValidate(
            configJsonText = configText,
            centroidsJsonText = centroidsText,
            labelsJsonText = labelsText,
            modelInfoJsonText = modelInfoText
        )
        labels = oodBundle.labels

        val loadedMeta = loadMetadata(assets.open(metadataAssetPath).bufferedReader().use { it.readText() })
        metadataById = loadedMeta.first
        metadataByLabel = loadedMeta.second

        val options = CompiledModel.Options(accelerator)
        model = CompiledModel.create(assets, modelAssetPath, options)
        modelInitMs = (System.nanoTime() - initStartNs) / 1_000_000.0
        Log.d(TAG, "OOD FishClassifier v${oodBundle.modelVersion} initialized in ${"%.2f".format(modelInitMs)} ms")
    }

    /**
     * Classify an Android [Bitmap] offline using the dual-output OOD model and return
     * a three-state decision (`ACCEPTED_FISH`, `REJECTED_NON_FISH`, `UNCERTAIN`).
     */
    @Synchronized
    fun classify(bitmap: Bitmap): ClassificationResult {
        check(!isClosed) { "FishClassifier has already been closed." }
        val totalStartNs = System.nanoTime()

        val inputArray: FloatArray = try {
            ImagePreprocessor.preprocessToFloatArray(bitmap)
        } catch (exc: IllegalArgumentException) {
            return ClassificationResult(
                status = PredictionStatus.UNCERTAIN,
                isUnknown = true,
                speciesId = null,
                displayLabel = UNCERTAIN_TITLE,
                datasetLabel = null,
                confidence = null,
                margin = 0f,
                oodScore = 0f,
                qualityStatus = "INVALID_INPUT",
                top3 = emptyList(),
                reason = "Invalid image input: ${exc.message}",
                metadata = null,
                advisoryNotice = MISSING_METADATA_MESSAGE
            )
        }

        val qualityReport = OodDetector.evaluateImageQuality(
            rgbFloatArray = inputArray,
            width = ImagePreprocessor.INPUT_WIDTH,
            height = ImagePreprocessor.INPUT_HEIGHT,
            thresholds = oodBundle.qualityThresholds
        )

        val inputBuffers = model.createInputBuffers()
        val outputBuffers = model.createOutputBuffers()
        var probabilities: FloatArray? = null
        var rawEmbedding: FloatArray? = null
        val forwardDurationMs: Double
        val probReadMs: Double
        val embReadMs: Double

        try {
            require(inputBuffers.isNotEmpty()) { "Model has no input buffers." }
            require(outputBuffers.size >= 2) {
                "Expected dual-output model with >=2 output tensors, found ${outputBuffers.size}."
            }

            inputBuffers[0].writeFloat(inputArray)

            val forwardStartNs = System.nanoTime()
            model.run(inputBuffers, outputBuffers)
            forwardDurationMs = (System.nanoTime() - forwardStartNs) / 1_000_000.0

            // Identify output tensors by size rather than assuming slot order
            var pReadTime = 0.0
            var eReadTime = 0.0
            for (buffer in outputBuffers) {
                val readStartNs = System.nanoTime()
                val data = buffer.readFloat()
                val readMs = (System.nanoTime() - readStartNs) / 1_000_000.0
                when (data.size) {
                    oodBundle.numClasses -> {
                        probabilities = data
                        pReadTime = readMs
                    }
                    oodBundle.embeddingDim -> {
                        rawEmbedding = data
                        eReadTime = readMs
                    }
                }
            }
            probReadMs = pReadTime
            embReadMs = eReadTime
        } finally {
            inputBuffers.forEach { runCatching { it.close() } }
            outputBuffers.forEach { runCatching { it.close() } }
        }

        val probs = probabilities ?: throw IllegalStateException(
            "Model did not produce probabilities tensor of length ${oodBundle.numClasses}."
        )
        val embedding = rawEmbedding ?: throw IllegalStateException(
            "Model did not produce embeddings tensor of length ${oodBundle.embeddingDim}."
        )

        val cosStartNs = System.nanoTime()
        val normalizedEmbedding = OodDetector.l2Normalize(embedding)
        val oodScore = OodDetector.maxCosineSimilarity(normalizedEmbedding, oodBundle.centroids)
        val cosineMs = (System.nanoTime() - cosStartNs) / 1_000_000.0

        val rankedIndices = probs.indices.sortedByDescending { probs[it] }
        val top1Idx = rankedIndices[0]
        val top1Conf = probs[top1Idx]
        val top2Conf = if (rankedIndices.size > 1) probs[rankedIndices[1]] else 0f
        val margin = top1Conf - top2Conf
        val topLabelEntry = labels[top1Idx]

        val decision = OodDetector.evaluateThreeStateDecision(
            oodScore = oodScore,
            top1SpeciesId = topLabelEntry.speciesId,
            top1Confidence = top1Conf,
            margin = margin,
            qualityReport = qualityReport,
            thresholds = oodBundle.thresholds
        )

        val totalMs = (System.nanoTime() - totalStartNs) / 1_000_000.0
        val metrics = InferenceMetrics(
            modelInitMs = modelInitMs,
            classificationInferenceMs = forwardDurationMs + probReadMs,
            embeddingInferenceMs = forwardDurationMs + embReadMs,
            cosineSimilarityMs = cosineMs,
            totalInferenceMs = totalMs
        )

        Log.d(
            TAG,
            "OOD result=${decision.status} score=${"%.4f".format(oodScore)} conf=${"%.4f".format(top1Conf)} " +
                "quality=${qualityReport.status} forward=${"%.2f".format(forwardDurationMs)}ms " +
                "cos=${"%.3f".format(cosineMs)}ms total=${"%.2f".format(totalMs)}ms"
        )

        return when (decision.status) {
            PredictionStatus.REJECTED_NON_FISH -> ClassificationResult(
                status = PredictionStatus.REJECTED_NON_FISH,
                isUnknown = true,
                speciesId = null,
                displayLabel = NOT_A_FISH_TITLE,
                datasetLabel = null,
                confidence = null,
                margin = margin,
                oodScore = oodScore,
                qualityStatus = decision.qualityStatus,
                top3 = emptyList(),
                reason = decision.reason,
                metadata = null,
                advisoryNotice = NOT_A_FISH_MESSAGE,
                metrics = metrics
            )

            PredictionStatus.UNCERTAIN -> ClassificationResult(
                status = PredictionStatus.UNCERTAIN,
                isUnknown = true,
                speciesId = null,
                displayLabel = UNCERTAIN_TITLE,
                datasetLabel = null,
                confidence = null,
                margin = margin,
                oodScore = oodScore,
                qualityStatus = decision.qualityStatus,
                top3 = emptyList(),
                reason = decision.reason,
                metadata = null,
                advisoryNotice = UNCERTAIN_MESSAGE,
                metrics = metrics
            )

            PredictionStatus.ACCEPTED_FISH -> {
                val top3 = rankedIndices.take(3).map { idx ->
                    val label = labels[idx]
                    PredictionCandidate(
                        index = idx,
                        speciesId = label.speciesId,
                        datasetLabel = label.datasetLabel,
                        displayLabel = label.displayLabel,
                        confidence = probs[idx]
                    )
                }
                val resolvedMeta = resolveMetadata(topLabelEntry)
                val advisoryNotice = when {
                    resolvedMeta == null || !resolvedMeta.hasAnyDescriptiveField ->
                        MISSING_METADATA_MESSAGE
                    resolvedMeta.metadataVerified ->
                        "Verified species metadata loaded."
                    else ->
                        "Partial metadata provided (unverified)."
                }
                ClassificationResult(
                    status = PredictionStatus.ACCEPTED_FISH,
                    isUnknown = false,
                    speciesId = decision.speciesId,
                    displayLabel = topLabelEntry.displayLabel,
                    datasetLabel = topLabelEntry.datasetLabel,
                    confidence = decision.confidence,
                    margin = margin,
                    oodScore = oodScore,
                    qualityStatus = decision.qualityStatus,
                    top3 = top3,
                    reason = decision.reason,
                    metadata = resolvedMeta,
                    advisoryNotice = advisoryNotice,
                    metrics = metrics
                )
            }
        }
    }

    private fun resolveMetadata(labelEntry: LabelEntry): SpeciesMetadata? {
        return metadataById[labelEntry.speciesId]
            ?: metadataByLabel[labelEntry.metadataLabel]
            ?: metadataByLabel[labelEntry.displayLabel]
            ?: metadataByLabel[labelEntry.datasetLabel]
    }

    @Synchronized
    override fun close() {
        if (!isClosed) {
            isClosed = true
            model.close()
        }
    }

    private fun loadMetadata(jsonText: String): Pair<Map<String, SpeciesMetadata>, Map<String, SpeciesMetadata>> {
        val root = JSONObject(jsonText)
        val arr = root.optJSONArray("species") ?: JSONArray()
        val byId = mutableMapOf<String, SpeciesMetadata>()
        val byLabel = mutableMapOf<String, SpeciesMetadata>()

        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val sourcesList = mutableListOf<String>()
            val rawSources = obj.opt("sources")
            if (rawSources is JSONArray) {
                for (j in 0 until rawSources.length()) {
                    val src = rawSources.optString(j).trim()
                    if (src.isNotEmpty()) sourcesList.add(src)
                }
            } else if (rawSources is String && rawSources.isNotBlank()) {
                sourcesList.add(rawSources.trim())
            }

            val record = SpeciesMetadata(
                speciesId = obj.optString("species_id", ""),
                datasetLabel = obj.optString("dataset_label", ""),
                englishName = obj.optNullableString("english_name"),
                tamilName = obj.optNullableString("tamil_name"),
                scientificName = obj.optNullableString("scientific_name"),
                conservationStatus = obj.optNullableString("conservation_status"),
                catchAdvisory = obj.optNullableString("catch_advisory"),
                sources = sourcesList,
                metadataVerified = obj.optBoolean("metadata_verified", false)
            )
            if (record.speciesId.isNotBlank()) byId[record.speciesId] = record
            if (record.datasetLabel.isNotBlank()) byLabel[record.datasetLabel] = record
        }
        return byId to byLabel
    }

    private fun JSONObject.optNullableString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val value = optString(key).trim()
        return value.ifEmpty { null }
    }

    companion object {
        private const val TAG = "FishClassifier"
        const val DEFAULT_MODEL_ASSET = "ood/fishguard_mobilenetv3_ood.tflite"
        const val DEFAULT_OOD_CONFIG_ASSET = "ood/ood_config.json"
        const val DEFAULT_CENTROIDS_ASSET = "ood/centroids.json"
        const val DEFAULT_LABELS_ASSET = "ood/labels.json"
        const val DEFAULT_MODEL_INFO_ASSET = "ood/ood_model_info.json"
        const val DEFAULT_METADATA_ASSET = "species_metadata.json"

        const val NOT_A_FISH_TITLE = "Not a Fish"
        const val NOT_A_FISH_MESSAGE =
            "This image does not appear to contain a known fish. Please capture a fish image."
        const val UNCERTAIN_TITLE = "Unable to Verify"
        const val UNCERTAIN_MESSAGE =
            "We couldn't confidently identify this image. Try another photo with better lighting and a clearer view."
        const val MISSING_METADATA_MESSAGE = "Species information not provided yet."
    }
}
