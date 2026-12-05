# AEGIS FishGuard — Android OOD (Non-Fish Rejection) Deployment Package

This folder contains the standalone, offline-ready **dual-output** LiteRT package for 3-state fish classification (`ACCEPTED_FISH`, `REJECTED_NON_FISH`, `UNCERTAIN`). The original single-output `android_export/fishguard_mobilenetv3.tflite` is preserved untouched.

---

## 1. Files to Copy to Android

### Copy to `app/src/main/assets/ood/` (or `app/src/main/assets/`)
1. `fishguard_mobilenetv3_ood.tflite` (`12.34 MB`, `FLOAT32`, `TFLITE_BUILTINS`)
2. `centroids.json` (`8 × 960` L2-normalized training class centroids)
3. `ood_config.json` (calibrated thresholds + quality thresholds)
4. `labels.json` (exact `0..7` output index → `species_id` / `dataset_label` / `display_label`)
5. `ood_model_info.json` (tensor names, indices, shapes, and parity metadata)

---

## 2. Input Preprocessing Contract

Identical to the base FishGuard classifier:
- **Input Tensor:** `serving_default_rgb_image:0`
- **Shape & Layout:** `[1, 224, 224, 3]` (`NHWC`)
- **Dtype:** `FLOAT32`
- **Color Format:** `RGB` (NOT BGR)
- **Resize:** Bilinear stretch to `224×224`
- **Pixel Range:** `[0.0f, 255.0f]` **UNNORMALIZED** (internal `Rescaling(1/127.5, -1.0)` is embedded in `.tflite`)

---

## 3. Dual-Output Tensors

| Role | Tensor Name | Tensor Index | Shape | Dtype |
| --- | --- | ---: | --- | --- |
| **Embeddings** | `StatefulPartitionedCall_1:1` | `251` | `[1, 960]` | `float32` |
| **Probabilities** | `StatefulPartitionedCall_1:0` | `254` | `[1, 8]` | `float32` |

> **Note:** Identify outputs by tensor shape/last-dimension (`8` vs `960`) or tensor name rather than hardcoding output slot order, as TFLite buffer ordering puts `embeddings` (`251`) and `probabilities` (`254`).

---

## 4. Cosine Similarity & Three-State Decision Logic

1. **L2-normalize** the `960`-dim embedding vector `e`:
   $$\hat{e} = \frac{e}{\max(\|e\|_2, 10^{-8})}$$
2. **Compute `ood_score`:**
   $$\text{ood\_score} = \max_{c \in \{0..7\}} (\hat{e} \cdot \hat{\mu}_c)$$
   where $\hat{\mu}_c$ are the pre-normalized centroids in `centroids.json`.
3. **Apply Quality Check (`quality_status`)** separately from OOD:
   - If brightness (`< 20` or `> 245`), intensity std (`< 5`), or Laplacian blur variance (`< 15`) fails → return **`UNCERTAIN`** with `quality_status != "PASS"` (never label a blurry fish as `REJECTED_NON_FISH`).
4. **Apply Three-State Thresholds (`ood_config.json`):**
   - If `ood_score < 0.35` (`reject_threshold`) → **`REJECTED_NON_FISH`** (`species_id = null`, `confidence = null`)
   - Else if `ood_score < 0.5054` (`accept_threshold`) OR `top1_conf < 0.65` OR `(top1_conf - top2_conf) < 0.15` → **`UNCERTAIN`** (`species_id = null`, `confidence = null`)
   - Else → **`ACCEPTED_FISH`** (`species_id = labels[top1_idx].species_id`, `confidence = top1_conf`)

---

## 5. Expected Output Structure

```json
{
  "status": "ACCEPTED_FISH",
  "species_id": "type_1_pomfret",
  "confidence": 0.9999,
  "ood_score": 0.8587,
  "quality_status": "PASS"
}
```

Possible `status` values: `"ACCEPTED_FISH"`, `"REJECTED_NON_FISH"`, `"UNCERTAIN"`.

---

## 6. Model Version & Parity

- **Model Version:** `1.0.0-ood` (exported from `models/final_model/fishguard_mobilenetv3.keras` without retraining)
- **Verified Keras vs. TFLite Parity (`n = 40` test images across 8 classes):**
  - Top-1 match: `100.0%` | Three-state decision match: `100.0%`
  - Max prob diff: `2.27e-11` | Max embedding diff: `4.77e-05` | Max OOD score diff: `2.38e-07`
