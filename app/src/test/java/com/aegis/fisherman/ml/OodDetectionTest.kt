package com.aegis.fisherman.ml

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.sqrt

class OodDetectionTest {

    private fun locateOodAssetsDir(): File {
        val candidates = listOf(
            File("src/main/assets/ood"),
            File("app/src/main/assets/ood")
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate app/src/main/assets/ood from ${File(".").absolutePath}")
    }

    private fun loadBundledOodBundle(): ValidatedOodBundle {
        val dir = locateOodAssetsDir()
        return OodAssetValidator.parseAndValidate(
            configJsonText = File(dir, "ood_config.json").readText(),
            centroidsJsonText = File(dir, "centroids.json").readText(),
            labelsJsonText = File(dir, "labels.json").readText(),
            modelInfoJsonText = File(dir, "ood_model_info.json").readText()
        )
    }

    @Test
    fun parsesAndValidatesActualBundledOodAssets() {
        val bundle = loadBundledOodBundle()
        assertEquals("1.0.0-ood", bundle.modelVersion)
        assertEquals(960, bundle.embeddingDim)
        assertEquals(8, bundle.numClasses)
        assertEquals(8, bundle.centroids.size)
        assertEquals(8, bundle.labels.size)
        assertEquals(0.35f, bundle.thresholds.rejectThreshold, 1e-6f)
        assertEquals(0.5054f, bundle.thresholds.acceptThreshold, 1e-6f)
        assertEquals(0.65f, bundle.thresholds.confidenceThreshold, 1e-6f)
        assertEquals(0.15f, bundle.thresholds.marginThreshold, 1e-6f)
        assertEquals(20.0f, bundle.qualityThresholds.minBrightness, 1e-6f)
        assertEquals(245.0f, bundle.qualityThresholds.maxBrightness, 1e-6f)
        assertEquals(15.0f, bundle.qualityThresholds.minBlurVariance, 1e-6f)
        assertEquals(5.0f, bundle.qualityThresholds.minStd, 1e-6f)

        // Every centroid must have 960 dims and unit L2 norm
        for (centroid in bundle.centroids) {
            assertEquals(960, centroid.size)
            val norm = sqrt(centroid.sumOf { (it * it).toDouble() }).toFloat()
            assertEquals(1.0f, norm, 1e-4f)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMismatchedEmbeddingDimension() {
        val dir = locateOodAssetsDir()
        val badConfig = File(dir, "ood_config.json").readText()
            .replace("\"embedding_dim\": 960", "\"embedding_dim\": 512")
        OodAssetValidator.parseAndValidate(
            configJsonText = badConfig,
            centroidsJsonText = File(dir, "centroids.json").readText(),
            labelsJsonText = File(dir, "labels.json").readText(),
            modelInfoJsonText = File(dir, "ood_model_info.json").readText()
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMissingJsonContent() {
        val dir = locateOodAssetsDir()
        OodAssetValidator.parseAndValidate(
            configJsonText = "{}",
            centroidsJsonText = File(dir, "centroids.json").readText(),
            labelsJsonText = File(dir, "labels.json").readText(),
            modelInfoJsonText = File(dir, "ood_model_info.json").readText()
        )
    }

    @Test
    fun l2NormalizeProducesUnitVectorAndGuardsZeroVector() {
        val normalized = OodDetector.l2Normalize(floatArrayOf(3f, 4f, 0f))
        assertEquals(0.6f, normalized[0], 1e-6f)
        assertEquals(0.8f, normalized[1], 1e-6f)
        assertEquals(0.0f, normalized[2], 1e-6f)

        val zeroNormalized = OodDetector.l2Normalize(floatArrayOf(0f, 0f, 0f))
        assertEquals(0f, zeroNormalized[0], 1e-6f)
        assertTrue(zeroNormalized.all { it.isFinite() })
    }

    @Test
    fun cosineSimilarityMatchesExactCentroidAndOrthogonalVector() {
        val bundle = loadBundledOodBundle()
        // Querying with centroid 0 itself must yield cosine similarity ~ 1.0
        val selfScore = OodDetector.maxCosineSimilarity(bundle.centroids[0], bundle.centroids)
        assertEquals(1.0f, selfScore, 1e-4f)

        // Synthetic orthogonal test
        val c0 = floatArrayOf(1f, 0f, 0f)
        val c1 = floatArrayOf(0f, 1f, 0f)
        val query = floatArrayOf(0f, 0f, 1f)
        assertEquals(0f, OodDetector.maxCosineSimilarity(query, listOf(c0, c1)), 1e-6f)
    }

    @Test
    fun threeStateDecisionCoversAcceptedRejectedUncertainAndBoundaries() {
        val bundle = loadBundledOodBundle()
        val t = bundle.thresholds
        val passQuality = ImageQualityReport(
            status = "PASS",
            passed = true,
            brightness = 120f,
            intensityStd = 40f,
            blurVariance = 100f,
            failureReason = null
        )

        // ACCEPTED_FISH above all thresholds
        val accepted = OodDetector.evaluateThreeStateDecision(
            oodScore = 0.8587f,
            top1SpeciesId = "type_1_pomfret",
            top1Confidence = 0.9999f,
            margin = 0.99f,
            qualityReport = passQuality,
            thresholds = t
        )
        assertEquals(PredictionStatus.ACCEPTED_FISH, accepted.status)
        assertEquals("type_1_pomfret", accepted.speciesId)
        assertEquals(0.9999f, accepted.confidence!!, 1e-5f)

        // Boundary: exact accept_threshold, confidence_threshold, margin_threshold -> ACCEPTED_FISH
        val exactBoundaryAccept = OodDetector.evaluateThreeStateDecision(
            oodScore = t.acceptThreshold,
            top1SpeciesId = "mackerel",
            top1Confidence = t.confidenceThreshold,
            margin = t.marginThreshold,
            qualityReport = passQuality,
            thresholds = t
        )
        assertEquals(PredictionStatus.ACCEPTED_FISH, exactBoundaryAccept.status)
        assertEquals("mackerel", exactBoundaryAccept.speciesId)

        // Boundary: just below accept_threshold -> UNCERTAIN
        val justBelowAccept = OodDetector.evaluateThreeStateDecision(
            oodScore = t.acceptThreshold - 0.0001f,
            top1SpeciesId = "mackerel",
            top1Confidence = 0.95f,
            margin = 0.80f,
            qualityReport = passQuality,
            thresholds = t
        )
        assertEquals(PredictionStatus.UNCERTAIN, justBelowAccept.status)
        assertNull(justBelowAccept.speciesId)
        assertNull(justBelowAccept.confidence)

        // Boundary: exact reject_threshold -> UNCERTAIN (since < reject_threshold is REJECTED_NON_FISH)
        val exactRejectBoundary = OodDetector.evaluateThreeStateDecision(
            oodScore = t.rejectThreshold,
            top1SpeciesId = "mackerel",
            top1Confidence = 0.95f,
            margin = 0.80f,
            qualityReport = passQuality,
            thresholds = t
        )
        assertEquals(PredictionStatus.UNCERTAIN, exactRejectBoundary.status)

        // Below reject_threshold -> REJECTED_NON_FISH
        val rejected = OodDetector.evaluateThreeStateDecision(
            oodScore = t.rejectThreshold - 0.0001f,
            top1SpeciesId = "mackerel",
            top1Confidence = 0.95f,
            margin = 0.80f,
            qualityReport = passQuality,
            thresholds = t
        )
        assertEquals(PredictionStatus.REJECTED_NON_FISH, rejected.status)
        assertNull(rejected.speciesId)
        assertNull(rejected.confidence)

        // Low classifier confidence -> UNCERTAIN
        val lowConf = OodDetector.evaluateThreeStateDecision(
            oodScore = 0.85f,
            top1SpeciesId = "prawn",
            top1Confidence = t.confidenceThreshold - 0.01f,
            margin = 0.40f,
            qualityReport = passQuality,
            thresholds = t
        )
        assertEquals(PredictionStatus.UNCERTAIN, lowConf.status)
        assertNull(lowConf.speciesId)

        // Low margin -> UNCERTAIN
        val lowMargin = OodDetector.evaluateThreeStateDecision(
            oodScore = 0.85f,
            top1SpeciesId = "prawn",
            top1Confidence = 0.70f,
            margin = t.marginThreshold - 0.01f,
            qualityReport = passQuality,
            thresholds = t
        )
        assertEquals(PredictionStatus.UNCERTAIN, lowMargin.status)
        assertNull(lowMargin.speciesId)
    }

    @Test
    fun qualityFailureAlwaysReturnsUncertainNeverRejectedNonFish() {
        val bundle = loadBundledOodBundle()
        val blurryQuality = ImageQualityReport(
            status = "BLURRY",
            passed = false,
            brightness = 110f,
            intensityStd = 25f,
            blurVariance = 4.0f,
            failureReason = "Too blurry"
        )
        // Even if oodScore is below rejectThreshold, quality failure must return UNCERTAIN
        val decision = OodDetector.evaluateThreeStateDecision(
            oodScore = 0.10f,
            top1SpeciesId = "type_1_pomfret",
            top1Confidence = 0.95f,
            margin = 0.80f,
            qualityReport = blurryQuality,
            thresholds = bundle.thresholds
        )
        assertEquals(PredictionStatus.UNCERTAIN, decision.status)
        assertEquals("BLURRY", decision.qualityStatus)
        assertNull(decision.speciesId)
        assertNull(decision.confidence)
    }

    @Test
    fun imageQualityEvaluatorDetectsDarkFlatAndSharpImages() {
        val qt = loadBundledOodBundle().qualityThresholds
        val w = 16
        val h = 16

        // Flat dark image (brightness = 10 < 20)
        val dark = FloatArray(w * h * 3) { 10f }
        val darkReport = OodDetector.evaluateImageQuality(dark, w, h, qt)
        assertFalse(darkReport.passed)
        assertEquals("LOW_BRIGHTNESS", darkReport.status)

        // Sharp checkerboard image with mid brightness and high Laplacian variance
        val sharp = FloatArray(w * h * 3)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val v = if ((x + y) % 2 == 0) 60f else 180f
                val base = (y * w + x) * 3
                sharp[base] = v
                sharp[base + 1] = v
                sharp[base + 2] = v
            }
        }
        val sharpReport = OodDetector.evaluateImageQuality(sharp, w, h, qt)
        assertTrue(sharpReport.passed)
        assertEquals("PASS", sharpReport.status)
    }

    @Test(expected = IllegalArgumentException::class)
    fun imageQualityEvaluatorRejectsInvalidDimensions() {
        val qt = loadBundledOodBundle().qualityThresholds
        OodDetector.evaluateImageQuality(FloatArray(12), 2, 2, qt)
    }
}
