package com.aegis.fisherman.ml

import android.content.Context
import android.graphics.Bitmap
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable

/**
 * Offline LiteRT classifier for AEGIS FishGuard.
 *
 * Required Android assets (app/src/main/assets/):
 *   - fishguard_mobilenetv3.tflite
 *   - labels.json
 *   - species_metadata.json
 *
 * All inference and metadata lookups run 100% offline with zero network calls.
 */
class FishClassifier(
    context: Context,
    modelAssetPath: String = DEFAULT_MODEL_ASSET,
    labelsAssetPath: String = DEFAULT_LABELS_ASSET,
    metadataAssetPath: String = DEFAULT_METADATA_ASSET,
    private val confidenceThreshold: Float = DEFAULT_CONFIDENCE_THRESHOLD,
    private val marginThreshold: Float = DEFAULT_MARGIN_THRESHOLD,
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

    data class ClassificationResult(
        val isUnknown: Boolean,
        val speciesId: String?,
        val displayLabel: String,
        val datasetLabel: String?,
        val confidence: Float,
        val margin: Float,
        val top3: List<PredictionCandidate>,
        val reason: String,
        val metadata: SpeciesMetadata?,
        val advisoryNotice: String
    )

    private val model: CompiledModel
    private val labels: List<LabelEntry>
    private val metadataById: Map<String, SpeciesMetadata>
    private val metadataByLabel: Map<String, SpeciesMetadata>
    @Volatile
    private var isClosed = false

    init {
        val assets = context.assets
        labels = loadLabels(assets.open(labelsAssetPath).bufferedReader().use { it.readText() })
        val loadedMeta = loadMetadata(assets.open(metadataAssetPath).bufferedReader().use { it.readText() })
        metadataById = loadedMeta.first
        metadataByLabel = loadedMeta.second

        val options = CompiledModel.Options(accelerator)
        model = CompiledModel.create(assets, modelAssetPath, options)
    }

    /**
     * Classify an Android [Bitmap] offline and return top-3 predictions + metadata.
     *
     * Note: Closed-set softmax over 8 species applies confidence/margin gating to
     * flag uncertain predictions as "Undefined", but does not replace a dedicated
     * fish/non-fish detector on arbitrary out-of-distribution scenes.
     */
    @Synchronized
    fun classify(bitmap: Bitmap): ClassificationResult {
        check(!isClosed) { "FishClassifier has already been closed." }

        val inputArray: FloatArray = try {
            ImagePreprocessor.preprocessToFloatArray(bitmap)
        } catch (exc: IllegalArgumentException) {
            return ClassificationResult(
                isUnknown = true,
                speciesId = null,
                displayLabel = UNDEFINED_LABEL,
                datasetLabel = null,
                confidence = 0f,
                margin = 0f,
                top3 = emptyList(),
                reason = "Invalid image input: ${exc.message}",
                metadata = null,
                advisoryNotice = MISSING_METADATA_MESSAGE
            )
        }

        val inputBuffers = model.createInputBuffers()
        val outputBuffers = model.createOutputBuffers()
        val probabilities: FloatArray = try {
            inputBuffers[0].writeFloat(inputArray)
            model.run(inputBuffers, outputBuffers)
            outputBuffers[0].readFloat()
        } finally {
            inputBuffers.forEach { runCatching { it.close() } }
            outputBuffers.forEach { runCatching { it.close() } }
        }

        if (probabilities.size != labels.size) {
            throw IllegalStateException(
                "Model output length ${probabilities.size} does not match labels size ${labels.size}"
            )
        }

        val rankedIndices = probabilities.indices
            .sortedByDescending { probabilities[it] }

        val top3 = rankedIndices.take(3).map { idx ->
            val label = labels[idx]
            PredictionCandidate(
                index = idx,
                speciesId = label.speciesId,
                datasetLabel = label.datasetLabel,
                displayLabel = label.displayLabel,
                confidence = probabilities[idx]
            )
        }

        val top1 = top3[0]
        val top2Confidence = if (top3.size > 1) top3[1].confidence else 0f
        val margin = top1.confidence - top2Confidence

        if (top1.confidence < confidenceThreshold) {
            return ClassificationResult(
                isUnknown = true,
                speciesId = null,
                displayLabel = UNDEFINED_LABEL,
                datasetLabel = null,
                confidence = top1.confidence,
                margin = margin,
                top3 = top3,
                reason = "Confidence ${(top1.confidence * 100).toInt()}% is below threshold ${(confidenceThreshold * 100).toInt()}%.",
                metadata = null,
                advisoryNotice = MISSING_METADATA_MESSAGE
            )
        }

        if (marginThreshold > 0f && margin < marginThreshold) {
            return ClassificationResult(
                isUnknown = true,
                speciesId = null,
                displayLabel = UNDEFINED_LABEL,
                datasetLabel = null,
                confidence = top1.confidence,
                margin = margin,
                top3 = top3,
                reason = "Ambiguous prediction: top-1 vs top-2 margin ${(margin * 100).toInt()}% is below ${(marginThreshold * 100).toInt()}%.",
                metadata = null,
                advisoryNotice = MISSING_METADATA_MESSAGE
            )
        }

        val topLabelEntry = labels[top1.index]
        val resolvedMeta = resolveMetadata(topLabelEntry)
        val advisoryNotice = when {
            resolvedMeta == null || !resolvedMeta.hasAnyDescriptiveField ->
                MISSING_METADATA_MESSAGE
            resolvedMeta.metadataVerified ->
                "Verified species metadata loaded."
            else ->
                "Partial metadata provided (unverified)."
        }

        return ClassificationResult(
            isUnknown = false,
            speciesId = topLabelEntry.speciesId.ifBlank { null },
            displayLabel = topLabelEntry.displayLabel,
            datasetLabel = topLabelEntry.datasetLabel,
            confidence = top1.confidence,
            margin = margin,
            top3 = top3,
            reason = "Prediction accepted above confidence and margin thresholds.",
            metadata = resolvedMeta,
            advisoryNotice = advisoryNotice
        )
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

    private fun loadLabels(jsonText: String): List<LabelEntry> {
        val root = JSONObject(jsonText)
        val arr = root.getJSONArray("classes")
        return List(arr.length()) { i ->
            val obj = arr.getJSONObject(i)
            LabelEntry(
                index = obj.getInt("index"),
                datasetLabel = obj.getString("dataset_label"),
                displayLabel = obj.optString("display_label", obj.getString("dataset_label")),
                speciesId = obj.optString("species_id", ""),
                metadataLabel = obj.optString("metadata_label", obj.getString("dataset_label"))
            )
        }.sortedBy { it.index }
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
        const val DEFAULT_MODEL_ASSET = "fishguard_mobilenetv3.tflite"
        const val DEFAULT_LABELS_ASSET = "labels.json"
        const val DEFAULT_METADATA_ASSET = "species_metadata.json"
        const val DEFAULT_CONFIDENCE_THRESHOLD = 0.65f
        const val DEFAULT_MARGIN_THRESHOLD = 0.15f
        const val UNDEFINED_LABEL = "Undefined"
        const val MISSING_METADATA_MESSAGE = "Species information not provided yet."
    }
}
