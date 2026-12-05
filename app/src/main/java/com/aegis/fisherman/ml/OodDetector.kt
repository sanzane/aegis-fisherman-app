package com.aegis.fisherman.ml

import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.SerializedName
import kotlin.math.max
import kotlin.math.sqrt

enum class PredictionStatus {
    ACCEPTED_FISH,
    REJECTED_NON_FISH,
    UNCERTAIN
}

data class OodThresholds(
    @SerializedName("reject_threshold") val rejectThreshold: Float,
    @SerializedName("accept_threshold") val acceptThreshold: Float,
    @SerializedName("confidence_threshold") val confidenceThreshold: Float,
    @SerializedName("margin_threshold") val marginThreshold: Float
)

data class QualityThresholds(
    @SerializedName("min_brightness") val minBrightness: Float,
    @SerializedName("max_brightness") val maxBrightness: Float,
    @SerializedName("min_blur_variance") val minBlurVariance: Float,
    @SerializedName("min_std") val minStd: Float
)

data class OodConfigJson(
    @SerializedName("schema_version") val schemaVersion: String?,
    @SerializedName("selected_method") val selectedMethod: String?,
    @SerializedName("embedding_layer") val embeddingLayer: String?,
    @SerializedName("embedding_dim") val embeddingDim: Int,
    @SerializedName("num_classes") val numClasses: Int,
    @SerializedName("species_ids") val speciesIds: List<String>?,
    @SerializedName("thresholds") val thresholds: OodThresholds?,
    @SerializedName("quality_thresholds") val qualityThresholds: QualityThresholds?
)

data class OodCentroidsJson(
    @SerializedName("schema_version") val schemaVersion: String?,
    @SerializedName("model_version") val modelVersion: String?,
    @SerializedName("embedding_layer") val embeddingLayer: String?,
    @SerializedName("embedding_dim") val embeddingDim: Int,
    @SerializedName("num_classes") val numClasses: Int,
    @SerializedName("species_ids") val speciesIds: List<String>?,
    @SerializedName("score_definition") val scoreDefinition: String?,
    @SerializedName("centroids") val centroids: List<List<Float>>?
)

data class OodLabelClassJson(
    @SerializedName("index") val index: Int,
    @SerializedName("dataset_label") val datasetLabel: String,
    @SerializedName("display_label") val displayLabel: String?,
    @SerializedName("species_id") val speciesId: String?,
    @SerializedName("metadata_label") val metadataLabel: String?
)

data class OodLabelsJson(
    @SerializedName("schema_version") val schemaVersion: String?,
    @SerializedName("num_classes") val numClasses: Int,
    @SerializedName("classes") val classes: List<OodLabelClassJson>?
)

data class OodInputTensorInfoJson(
    @SerializedName("name") val name: String?,
    @SerializedName("shape") val shape: List<Int>?,
    @SerializedName("dtype") val dtype: String?,
    @SerializedName("color_format") val colorFormat: String?,
    @SerializedName("pixel_range") val pixelRange: List<Float>?
)

data class OodOutputTensorInfoJson(
    @SerializedName("role") val role: String?,
    @SerializedName("name") val name: String?,
    @SerializedName("index") val index: Int?,
    @SerializedName("shape") val shape: List<Int>?,
    @SerializedName("dtype") val dtype: String?
)

data class OodModelInfoJson(
    @SerializedName("model_name") val modelName: String?,
    @SerializedName("model_version") val modelVersion: String?,
    @SerializedName("tflite_file") val tfliteFile: String?,
    @SerializedName("input_tensor") val inputTensor: OodInputTensorInfoJson?,
    @SerializedName("output_tensors") val outputTensors: List<OodOutputTensorInfoJson>?
)

data class ImageQualityReport(
    val status: String,
    val passed: Boolean,
    val brightness: Float,
    val intensityStd: Float,
    val blurVariance: Float,
    val failureReason: String?
)

data class OodDecision(
    val status: PredictionStatus,
    val speciesId: String?,
    val confidence: Float?,
    val oodScore: Float,
    val qualityStatus: String,
    val reason: String
)

data class ValidatedOodBundle(
    val modelVersion: String,
    val embeddingDim: Int,
    val numClasses: Int,
    val thresholds: OodThresholds,
    val qualityThresholds: QualityThresholds,
    val centroids: List<FloatArray>,
    val labels: List<FishClassifier.LabelEntry>
)

object OodAssetValidator {

    private val gson = Gson()

    fun parseAndValidate(
        configJsonText: String,
        centroidsJsonText: String,
        labelsJsonText: String,
        modelInfoJsonText: String
    ): ValidatedOodBundle {
        val config = parseJson<OodConfigJson>(configJsonText, "ood_config.json")
        val centroidsObj = parseJson<OodCentroidsJson>(centroidsJsonText, "centroids.json")
        val labelsObj = parseJson<OodLabelsJson>(labelsJsonText, "labels.json")
        val modelInfo = parseJson<OodModelInfoJson>(modelInfoJsonText, "ood_model_info.json")

        val thresholds = requireNotNull(config.thresholds) {
            "ood_config.json is missing 'thresholds'."
        }
        val qualityThresholds = requireNotNull(config.qualityThresholds) {
            "ood_config.json is missing 'quality_thresholds'."
        }
        require(thresholds.rejectThreshold in 0f..1f && thresholds.acceptThreshold in 0f..1f) {
            "OOD thresholds out of [0, 1] range: reject=${thresholds.rejectThreshold}, accept=${thresholds.acceptThreshold}"
        }
        require(thresholds.rejectThreshold <= thresholds.acceptThreshold) {
            "reject_threshold (${thresholds.rejectThreshold}) must be <= accept_threshold (${thresholds.acceptThreshold})."
        }
        require(thresholds.confidenceThreshold in 0f..1f && thresholds.marginThreshold in 0f..1f) {
            "Classifier thresholds out of [0, 1] range."
        }

        val embeddingDim = config.embeddingDim
        val numClasses = config.numClasses
        require(embeddingDim > 0) { "Invalid embedding_dim: $embeddingDim" }
        require(numClasses > 0) { "Invalid num_classes: $numClasses" }

        require(centroidsObj.embeddingDim == embeddingDim) {
            "Embedding dimension mismatch: ood_config=$embeddingDim, centroids=${centroidsObj.embeddingDim}"
        }
        require(centroidsObj.numClasses == numClasses) {
            "Class count mismatch: ood_config=$numClasses, centroids=${centroidsObj.numClasses}"
        }
        require(labelsObj.numClasses == numClasses) {
            "Class count mismatch: ood_config=$numClasses, labels=${labelsObj.numClasses}"
        }

        val modelVersion = modelInfo.modelVersion?.trim().orEmpty()
        require(modelVersion.isNotEmpty()) { "ood_model_info.json is missing 'model_version'." }
        val centroidsVersion = centroidsObj.modelVersion?.trim().orEmpty()
        require(centroidsVersion == modelVersion) {
            "Model version mismatch: ood_model_info=$modelVersion, centroids=$centroidsVersion"
        }

        // Validate input preprocessing contract from ood_model_info.json
        val inputInfo = requireNotNull(modelInfo.inputTensor) {
            "ood_model_info.json is missing 'input_tensor'."
        }
        require(
            inputInfo.shape == listOf(1, ImagePreprocessor.INPUT_HEIGHT, ImagePreprocessor.INPUT_WIDTH, ImagePreprocessor.INPUT_CHANNELS)
        ) {
            "Incompatible input shape in ood_model_info.json: ${inputInfo.shape}"
        }
        require(inputInfo.dtype.equals("FLOAT32", ignoreCase = true)) {
            "Incompatible input dtype in ood_model_info.json: ${inputInfo.dtype}"
        }
        require(inputInfo.colorFormat.equals("RGB", ignoreCase = true)) {
            "Incompatible color format in ood_model_info.json: ${inputInfo.colorFormat}"
        }
        require(inputInfo.pixelRange == listOf(0.0f, 255.0f)) {
            "Incompatible pixel range in ood_model_info.json: ${inputInfo.pixelRange}"
        }

        // Validate dual output tensor metadata
        val outputTensors = modelInfo.outputTensors.orEmpty()
        val embTensorInfo = outputTensors.firstOrNull { it.role == "embeddings" }
            ?: throw IllegalArgumentException("ood_model_info.json missing 'embeddings' output tensor.")
        val probTensorInfo = outputTensors.firstOrNull { it.role == "probabilities" }
            ?: throw IllegalArgumentException("ood_model_info.json missing 'probabilities' output tensor.")
        require(embTensorInfo.shape == listOf(1, embeddingDim)) {
            "Embedding tensor shape mismatch: expected [1, $embeddingDim], got ${embTensorInfo.shape}"
        }
        require(probTensorInfo.shape == listOf(1, numClasses)) {
            "Probabilities tensor shape mismatch: expected [1, $numClasses], got ${probTensorInfo.shape}"
        }

        // Validate labels & species IDs
        val rawClasses = requireNotNull(labelsObj.classes) { "labels.json missing 'classes'." }
        require(rawClasses.size == numClasses) {
            "labels.json class count ${rawClasses.size} != num_classes $numClasses"
        }
        val sortedLabels = rawClasses.sortedBy { it.index }.mapIndexed { expectedIdx, item ->
            require(item.index == expectedIdx) {
                "labels.json indices must be contiguous 0..${numClasses - 1}, found ${item.index} at $expectedIdx"
            }
            FishClassifier.LabelEntry(
                index = item.index,
                datasetLabel = item.datasetLabel,
                displayLabel = item.displayLabel ?: item.datasetLabel,
                speciesId = item.speciesId.orEmpty(),
                metadataLabel = item.metadataLabel ?: item.datasetLabel
            )
        }

        val configSpeciesIds = requireNotNull(config.speciesIds) { "ood_config.json missing 'species_ids'." }
        val centroidSpeciesIds = requireNotNull(centroidsObj.speciesIds) { "centroids.json missing 'species_ids'." }
        val labelSpeciesIds = sortedLabels.map { it.speciesId }
        require(configSpeciesIds.size == numClasses && centroidSpeciesIds.size == numClasses) {
            "species_ids length mismatch against num_classes=$numClasses"
        }
        require(configSpeciesIds == labelSpeciesIds && centroidSpeciesIds == labelSpeciesIds) {
            "species_ids mismatch between ood_config.json, centroids.json, and labels.json"
        }

        // Validate and L2-normalize centroids
        val rawCentroids = requireNotNull(centroidsObj.centroids) { "centroids.json missing 'centroids'." }
        require(rawCentroids.size == numClasses) {
            "Centroids count ${rawCentroids.size} != num_classes $numClasses"
        }
        val normalizedCentroids = rawCentroids.mapIndexed { idx: Int, row: List<Float> ->
            require(row.size == embeddingDim) {
                "Centroid $idx dimension ${row.size} != expected $embeddingDim"
            }
            val arr = FloatArray(embeddingDim) { j: Int ->
                val v = row[j]
                require(v.isFinite()) { "Non-finite value in centroid $idx at index $j" }
                v
            }
            OodDetector.l2Normalize(arr)
        }

        return ValidatedOodBundle(
            modelVersion = modelVersion,
            embeddingDim = embeddingDim,
            numClasses = numClasses,
            thresholds = thresholds,
            qualityThresholds = qualityThresholds,
            centroids = normalizedCentroids,
            labels = sortedLabels
        )
    }

    private inline fun <reified T> parseJson(jsonText: String, fileName: String): T {
        return try {
            gson.fromJson(jsonText, T::class.java)
                ?: throw IllegalArgumentException("$fileName parsed to null.")
        } catch (exc: JsonSyntaxException) {
            throw IllegalArgumentException("Malformed JSON in $fileName: ${exc.message}", exc)
        }
    }
}

object OodDetector {

    private const val L2_EPSILON = 1e-8f

    /**
     * L2-normalizes [embedding] using e / max(||e||_2, 1e-8), matching the Python OOD pipeline.
     */
    fun l2Normalize(embedding: FloatArray, eps: Float = L2_EPSILON): FloatArray {
        require(embedding.isNotEmpty()) { "Embedding vector must not be empty." }
        var sumSq = 0.0
        for (value in embedding) {
            require(value.isFinite()) { "Embedding contains non-finite value." }
            sumSq += value.toDouble() * value.toDouble()
        }
        val norm = max(sqrt(sumSq).toFloat(), eps)
        return FloatArray(embedding.size) { i -> embedding[i] / norm }
    }

    /**
     * Computes max_{c in 0..C-1} (e_hat . mu_hat_c) where [normalizedEmbedding] and
     * [normalizedCentroids] are L2-normalized.
     */
    fun maxCosineSimilarity(
        normalizedEmbedding: FloatArray,
        normalizedCentroids: List<FloatArray>
    ): Float {
        require(normalizedCentroids.isNotEmpty()) { "Reference centroids must not be empty." }
        var maxScore = Float.NEGATIVE_INFINITY
        for (centroid in normalizedCentroids) {
            require(centroid.size == normalizedEmbedding.size) {
                "Embedding dimension ${normalizedEmbedding.size} != centroid dimension ${centroid.size}"
            }
            var dot = 0.0
            for (i in normalizedEmbedding.indices) {
                dot += normalizedEmbedding[i].toDouble() * centroid[i].toDouble()
            }
            val score = dot.toFloat()
            if (score > maxScore) {
                maxScore = score
            }
        }
        return maxScore
    }

    /**
     * Evaluates image quality (brightness, intensity std, Laplacian blur variance) separately
     * from OOD similarity so blurry or poorly lit fish are never labeled non-fish.
     */
    fun evaluateImageQuality(
        rgbFloatArray: FloatArray,
        width: Int,
        height: Int,
        thresholds: QualityThresholds
    ): ImageQualityReport {
        val pixelCount = width * height
        require(width > 2 && height > 2) { "Image dimensions must exceed 2x2 for blur check." }
        require(rgbFloatArray.size == pixelCount * 3) {
            "Expected ${pixelCount * 3} RGB floats, got ${rgbFloatArray.size}."
        }

        val gray = FloatArray(pixelCount)
        var sum = 0.0
        var srcIdx = 0
        for (i in 0 until pixelCount) {
            val r = rgbFloatArray[srcIdx++]
            val g = rgbFloatArray[srcIdx++]
            val b = rgbFloatArray[srcIdx++]
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            gray[i] = lum
            sum += lum.toDouble()
        }

        val meanBrightness = (sum / pixelCount).toFloat()

        var varSum = 0.0
        for (i in 0 until pixelCount) {
            val diff = gray[i] - meanBrightness
            varSum += diff.toDouble() * diff.toDouble()
        }
        val intensityStd = sqrt(varSum / pixelCount).toFloat()

        // 4-neighbor Laplacian variance on interior pixels
        val lapCount = (width - 2) * (height - 2)
        var lapSum = 0.0
        var lapSqSum = 0.0
        for (y in 1 until height - 1) {
            val rowOffset = y * width
            for (x in 1 until width - 1) {
                val idx = rowOffset + x
                val lap = gray[idx - width] + gray[idx + width] + gray[idx - 1] + gray[idx + 1] - 4f * gray[idx]
                lapSum += lap.toDouble()
                lapSqSum += lap.toDouble() * lap.toDouble()
            }
        }
        val lapMean = lapSum / lapCount
        val blurVariance = max(0.0, (lapSqSum / lapCount) - (lapMean * lapMean)).toFloat()

        return when {
            meanBrightness < thresholds.minBrightness -> ImageQualityReport(
                status = "LOW_BRIGHTNESS",
                passed = false,
                brightness = meanBrightness,
                intensityStd = intensityStd,
                blurVariance = blurVariance,
                failureReason = "Image is too dark (brightness=${"%.1f".format(meanBrightness)} < ${thresholds.minBrightness})."
            )
            meanBrightness > thresholds.maxBrightness -> ImageQualityReport(
                status = "OVEREXPOSED",
                passed = false,
                brightness = meanBrightness,
                intensityStd = intensityStd,
                blurVariance = blurVariance,
                failureReason = "Image is overexposed (brightness=${"%.1f".format(meanBrightness)} > ${thresholds.maxBrightness})."
            )
            intensityStd < thresholds.minStd -> ImageQualityReport(
                status = "LOW_CONTRAST",
                passed = false,
                brightness = meanBrightness,
                intensityStd = intensityStd,
                blurVariance = blurVariance,
                failureReason = "Image lacks contrast (std=${"%.1f".format(intensityStd)} < ${thresholds.minStd})."
            )
            blurVariance < thresholds.minBlurVariance -> ImageQualityReport(
                status = "BLURRY",
                passed = false,
                brightness = meanBrightness,
                intensityStd = intensityStd,
                blurVariance = blurVariance,
                failureReason = "Image is too blurry (blur=${"%.1f".format(blurVariance)} < ${thresholds.minBlurVariance})."
            )
            else -> ImageQualityReport(
                status = "PASS",
                passed = true,
                brightness = meanBrightness,
                intensityStd = intensityStd,
                blurVariance = blurVariance,
                failureReason = null
            )
        }
    }

    /**
     * Applies the exact three-state decision policy from the Python FishGuard OOD project:
     * 1. Quality gate failure -> UNCERTAIN (never REJECTED_NON_FISH)
     * 2. ood_score < reject_threshold -> REJECTED_NON_FISH
     * 3. ood_score < accept_threshold OR top1_conf < confidence_threshold OR margin < margin_threshold -> UNCERTAIN
     * 4. Otherwise -> ACCEPTED_FISH
     */
    fun evaluateThreeStateDecision(
        oodScore: Float,
        top1SpeciesId: String,
        top1Confidence: Float,
        margin: Float,
        qualityReport: ImageQualityReport,
        thresholds: OodThresholds
    ): OodDecision {
        if (!qualityReport.passed) {
            return OodDecision(
                status = PredictionStatus.UNCERTAIN,
                speciesId = null,
                confidence = null,
                oodScore = oodScore,
                qualityStatus = qualityReport.status,
                reason = qualityReport.failureReason ?: "Image quality check failed (${qualityReport.status})."
            )
        }

        if (oodScore < thresholds.rejectThreshold) {
            return OodDecision(
                status = PredictionStatus.REJECTED_NON_FISH,
                speciesId = null,
                confidence = null,
                oodScore = oodScore,
                qualityStatus = qualityReport.status,
                reason = "OOD similarity ${"%.4f".format(oodScore)} is below reject threshold ${thresholds.rejectThreshold}."
            )
        }

        if (oodScore < thresholds.acceptThreshold) {
            return OodDecision(
                status = PredictionStatus.UNCERTAIN,
                speciesId = null,
                confidence = null,
                oodScore = oodScore,
                qualityStatus = qualityReport.status,
                reason = "OOD similarity ${"%.4f".format(oodScore)} is in the uncertain band [${thresholds.rejectThreshold}, ${thresholds.acceptThreshold})."
            )
        }

        if (top1Confidence < thresholds.confidenceThreshold) {
            return OodDecision(
                status = PredictionStatus.UNCERTAIN,
                speciesId = null,
                confidence = null,
                oodScore = oodScore,
                qualityStatus = qualityReport.status,
                reason = "Classifier confidence ${(top1Confidence * 100).toInt()}% is below ${(thresholds.confidenceThreshold * 100).toInt()}%."
            )
        }

        if (thresholds.marginThreshold > 0f && margin < thresholds.marginThreshold) {
            return OodDecision(
                status = PredictionStatus.UNCERTAIN,
                speciesId = null,
                confidence = null,
                oodScore = oodScore,
                qualityStatus = qualityReport.status,
                reason = "Ambiguous prediction: top-1 vs top-2 margin ${(margin * 100).toInt()}% is below ${(thresholds.marginThreshold * 100).toInt()}%."
            )
        }

        return OodDecision(
            status = PredictionStatus.ACCEPTED_FISH,
            speciesId = top1SpeciesId.ifBlank { null },
            confidence = top1Confidence,
            oodScore = oodScore,
            qualityStatus = qualityReport.status,
            reason = "Prediction accepted above OOD, confidence, and margin thresholds."
        )
    }
}
