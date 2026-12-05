# AEGIS FishGuard — Android OOD Integration Report

## 1. Summary

Integrated the dual-output MobileNetV3Large OOD (Non-Fish Rejection) package from `app/src/main/assets/ood/` into `AegisFishermanApp` while preserving the existing offline architecture, `fish_species_seed.json` / `species_metadata.json` / `restricted_zones_seed.json` catalogues, camera/gallery flows, and legacy `fishguard_mobilenetv3.tflite` model.

---

## 2. Files Created

- `app/src/main/java/com/aegis/fisherman/ml/OodDetector.kt`
  - Defines `PredictionStatus` (`ACCEPTED_FISH`, `REJECTED_NON_FISH`, `UNCERTAIN`), JSON schema data classes, `OodAssetValidator`, and `OodDetector` (`l2Normalize`, `maxCosineSimilarity`, `evaluateImageQuality`, `evaluateThreeStateDecision`).
- `app/src/test/java/com/aegis/fisherman/ml/OodDetectionTest.kt`
  - 9 JVM unit tests covering actual bundled `assets/ood/*.json` parsing, centroid unit-norm validation, dimension/missing-JSON rejection, L2 normalization + zero-vector guard, cosine similarity, 3-state decisions and boundary conditions, quality-failure isolation, and invalid input dimensions.
- `ANDROID_OOD_INTEGRATION_REPORT.md`
  - This integration report.

---

## 3. Files Modified

- `app/src/main/java/com/aegis/fisherman/ml/FishClassifier.kt`
  - Updated to load `ood/fishguard_mobilenetv3_ood.tflite`, `ood/ood_config.json`, `ood/centroids.json`, `ood/labels.json`, `ood/ood_model_info.json`, and existing `species_metadata.json`.
  - Runs dual-output LiteRT `CompiledModel` inference, identifies output tensors by vector size (`8` for probabilities, `960` for embeddings) rather than hardcoding slot index, evaluates image quality, L2-normalizes embeddings, computes max cosine similarity against centroids, applies the 3-state decision policy, and records `InferenceMetrics` (`modelInitMs`, `classificationInferenceMs`, `embeddingInferenceMs`, `cosineSimilarityMs`, `totalInferenceMs`).
- `app/src/main/java/com/aegis/fisherman/ml/FishSpeciesResolver.kt`
  - Updated `resolve()` to require `PredictionStatus.ACCEPTED_FISH` before resolving English/Tamil names and catalogue metadata; returns `null` species/names for `REJECTED_NON_FISH` and `UNCERTAIN`.
- `app/src/main/java/com/aegis/fisherman/ui/guide/GuideScreen.kt`
  - Updated `IdentifyCatchCard` to render:
    - `ACCEPTED_FISH`: Existing English name, Tamil name, scientific/depth/season info, confidence, and top-3 candidates.
    - `REJECTED_NON_FISH`: Title `"Not a Fish"`, message `"This image does not appear to contain a known fish. Please capture a fish image."`, no guessed species info, and a `"Capture Again"` action.
    - `UNCERTAIN`: Title `"Unable to Verify"`, message `"We couldn't confidently identify this image. Try another photo with better lighting and a clearer view."`, no guessed species info, and a `"Capture Again"` action.
- `app/src/test/java/com/aegis/fisherman/ml/FishSpeciesResolverTest.kt`
  - Updated `ClassificationResult` fixtures to include `status`, `oodScore`, and `qualityStatus`, and added an explicit assertion for `REJECTED_NON_FISH`.

---

## 4. Model Assets Loaded & Tensor Details

All assets are loaded offline from `app/src/main/assets/`:

- `ood/fishguard_mobilenetv3_ood.tflite` (`12,941,160` bytes / `12.34 MB`, `FLOAT32`, `TFLITE_BUILTINS`)
- `ood/ood_config.json` (`schema_version = "1.0"`, `selected_method = "cosine_centroid"`)
- `ood/centroids.json` (`model_version = "1.0.0-ood"`, `8 x 960` L2-normalized centroids)
- `ood/labels.json` (`8` classes, `0..7` contiguous indices)
- `ood/ood_model_info.json` (`model_version = "1.0.0-ood"`)
- `species_metadata.json` (existing metadata preserved)

Verified TFLite tensor inspection via `tf.lite.Interpreter`:

- **Input tensor:** `serving_default_rgb_image:0`, index `0`, shape `[1, 224, 224, 3]`, dtype `float32`, NHWC, RGB, `[0.0, 255.0]` unnormalized (internal `Rescaling` embedded in `.tflite`).
- **Output tensor (slot 0):** `StatefulPartitionedCall_1:1`, index `251`, shape `[1, 960]`, dtype `float32` (feature embeddings).
- **Output tensor (slot 1):** `StatefulPartitionedCall_1:0`, index `254`, shape `[1, 8]`, dtype `float32` (species probabilities).

`FishClassifier` identifies output buffers by tensor length (`8` vs `960`) rather than assuming output slot order.

---

## 5. JSON Parsing & Threshold Configuration

`OodAssetValidator.parseAndValidate` parses all 4 OOD JSON files with `Gson` and validates `embedding_dim == 960`, `num_classes == 8`, `model_version == "1.0.0-ood"`, `species_ids` alignment across `ood_config.json` / `centroids.json` / `labels.json`, input preprocessing contract, and dual-output tensor shapes.

Thresholds loaded dynamically from `ood/ood_config.json`:
- `reject_threshold`: `0.35`
- `accept_threshold`: `0.5054`
- `confidence_threshold`: `0.65`
- `margin_threshold`: `0.15`
- `quality_thresholds`: `min_brightness = 20.0`, `max_brightness = 245.0`, `min_blur_variance = 15.0`, `min_std = 5.0`

---

## 6. Python / Kotlin Decision Parity

`OodDetector` implements the exact Python decision sequence documented in `README_OOD_ANDROID.md`:
1. Image quality check (`brightness`, `intensityStd`, 4-neighbor Laplacian `blurVariance`) runs first; any failure returns `UNCERTAIN` with `qualityStatus != "PASS"` (never `REJECTED_NON_FISH`).
2. `oodScore < reject_threshold` -> `REJECTED_NON_FISH` (`speciesId = null`, `confidence = null`).
3. `oodScore < accept_threshold` OR `top1_conf < confidence_threshold` OR `margin < margin_threshold` -> `UNCERTAIN` (`speciesId = null`, `confidence = null`).
4. Otherwise -> `ACCEPTED_FISH`.

---

## 7. Verification Results

- **Unit Tests (`.\gradlew.bat testDebugUnitTest --console=plain`):** **PASSED**
  - `FishSpeciesResolverTest`: `3` tests, `0` skipped, `0` failures, `0` errors.
  - `OodDetectionTest`: `9` tests, `0` skipped, `0` failures, `0` errors.
- **Debug Build (`.\gradlew.bat assembleDebug --console=plain`):** **PASSED** (`BUILD SUCCESSFUL`).
- **On-Device / Emulator Runtime Testing:** **Not run** (`adb` is not available in this environment and no Android device/emulator is attached). Therefore, live camera/gallery TFLite runtime latency measurements and real-image inference checks remain unverified on hardware.

---

## 8. Remaining Limitations

- **Pending real-world non-fish validation:** Per `ood/ood_config.json` (`calibration_data_status.production_validated = false`, `non_fish_count = 13`, `non_fish_source = "synthetic_sanity_only_external_missing"`), the ML thresholds have not yet been validated against an external real-world non-fish dataset.
- **On-device verification pending:** Run on a physical Android device or emulator to measure `FishClassifier.InferenceMetrics` and verify camera/gallery behavior with real fish, human face, everyday object, and blurry fish images.
- **Legacy model retained:** `app/src/main/assets/fishguard_mobilenetv3.tflite` and `app/src/main/assets/labels.json` were intentionally preserved until on-device verification is complete.
