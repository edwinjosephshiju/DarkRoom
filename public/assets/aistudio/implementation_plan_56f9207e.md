# FigPin Studio for Android (Snapdragon 8 Gen 2 NPU Edition)

FigPin Studio converts the desktop **FigPin Layer Separator Studio** into a fully local, offline-capable Android image layerizer and interactive canvas editor engineered around the **Snapdragon 8 Gen 2 (`SM8550`)** Hexagon HTP v73 NPU, Adreno 740 GPU, and an 8 GB RAM memory budget. Following the hardware-accelerated ONNX Runtime + Qualcomm QNN architecture of **Demucs Studio**, it delivers FigPin's 5-stage poster deconstruction pipeline, progressive `1X–6X` generative fill, native multi-layer `.psd` export, and full touch-first **BG Remover**, **Brush Eraser**, **Lasso Isolate**, and **Lasso Erase** tools.

---

## User Review & Critical Decisions

> \[!IMPORTANT\] The core product, AI pipeline, hardware runtime, and visual choices below reflect your confirmed preferences plus Snapdragon 8 Gen 2 HTP v73 engineering safeguards.

* **Confirmed — Model Delivery**: **On-demand download from Hugging Face with local `.onnx` file import fallback**, followed by a one-time **"Optimize for NPU"** context-binary compilation step cached on-device.
* **Confirmed — Workflow & Export Scope**: **Interactive canvas editor + 5-Stage Auto-Layerizer pipeline with native binary `.psd` and transparent `.png` export**.
* **Confirmed — Eraser & Lasso Erase Behavior**: **AI generative fill with a live toggle for transparent pixel cutout** on both Brush Eraser and Lasso Erase.
* **Confirmed — Visual Aesthetic**: **Dark Figma-styled studio** matching FigPin desktop (`#0F0F12`–`#18181B` zinc canvas, crisp borders, monospace engine console, and verified hardware NPU status pill).
* **Hardware Strategy (Snapdragon 8 Gen 2 / 8 GB RAM)**:
  * **Hexagon HTP v73 NPU**: Runs static-shape ONNX models (`RMBG-1.4`, `MI-GAN 512`, `MobileSAM TinyViT Encoder`) sequentially with strict session unloading, explicit `libcdsprpc.so` + `ADSP_LIBRARY_PATH` bootstrap, and versioned QNN context caching.
  * **Adreno 740 GPU**: Dedicated to **Jetpack Compose `RuntimeShader` (AGSL)** for 120 fps canvas compositing, transparency checkerboard, live feathered brush/lasso masks, and before/after split-screen rendering, plus optional QNN GPU inference fallback.
  * **8 GB RAM Protection**: Zero-copy direct `ByteBuffer` tensor I/O, sequential `OrtSession` teardown, and a **disk-backed dirty-rect Undo/Redo stack** capped at a 128 MB in-memory LRU budget.

---

## 1. Overview & Core Concept

* **What It Does**:
  1. **5-Stage Auto-Layerizer (FigPin Pipeline)**: Automatically deconstructs any imported graphic, poster, or photo into distinct RGBA layers—**Glyph-Refined OCR Text Mask**, **AI Inpainted Text-Free Background**, **Foreground Subject Cutout**, and **Semantically Isolated Sub-Objects**—and assembles them into a standard multi-layer Adobe Photoshop `.psd` file alongside individual transparent PNGs.
  2. **Interactive Touch Canvas Editor**: Lets creators zoom, pan, and refine any layer at 120 fps using **BG Remover**, **Brush Eraser** (AI Fill or Transparent Cutout), **Lasso Isolate** (freehand polygon + MobileSAM Smart Snap to extract objects onto new layers), and **Lasso Erase** (AI Fill or Transparent Cutout).
  3. **Snapdragon NPU & Model Hub**: Allows switching between **QNN NPU (Hexagon HTP v73 FP16/W8A16)**, **QNN GPU (Adreno)**, and **CPU (Low-RAM Safe)** backends, downloading and compiling compact NPU-ready ONNX models on demand, importing local `.onnx` files, and inspecting verified NPU execution telemetry.
* **Target Audience & Context**: Mobile graphic designers, poster remixers, sticker/collage creators, and illustrators using Snapdragon flagship phones who want desktop-grade PSD layer extraction and generative object removal without cloud uploads or subscriptions.
* **Key Value**: Zero-latency local privacy, topology-aware cutouts (preserving enclosed negative spaces like letters and handles), true multi-layer `.psd` interoperability (Photoshop, Photopea, GIMP), and verified Hexagon NPU power efficiency.

---

## 2. User Experience & Visual Design

### Visual Identity & Theme

* **Aesthetic Direction**: Dark Figma-inspired pro creative studio matching FigPin desktop's precision layout and Demucs Studio's hardware telemetry clarity.
* **Color Palette & Surface Hierarchy**:
  * *Primary Canvas Background*: Deep Charcoal `#0F0F12` with AGSL-rendered checkered transparency grid (`#16161B` / `#1D1D23`) behind RGBA layers.
  * *Elevated Panels & Toolbars*: Zinc `#18181B` and `#1F1F22` with crisp `1.dp` hairline borders (`#27272A` / `#3F3F46`).
  * *Accents*: Electric Figma Blue `#3B82F6` for active tools/selection paths, Violet `#8B5CF6` for AI generative operations, Emerald `#10B981` for verified NPU Ready badges, Amber `#F59E0B` for multi-pass potency & GPU indicators, and Coral Red `#EF4444` for erase/destructive masks.
* **Typography & Hierarchy**:
  * *UI & Headings*: **Plus Jakarta Sans** / **Inter** bundled locally for crisp tool labels, layer titles, and potency badges.
  * *Telemetry & Console Logs*: **JetBrains Mono** bundled locally for live NPU inference timings, memory usage, and the AI Engine Log stream.
* **Component Styling & Ergonomics**:
  * Edge-to-edge layout respecting `WindowInsets.safeDrawing` and navigation bar padding.
  * All primary buttons, layer toggles, and floating tool icons maintain at least `48.dp × 48.dp` touch targets.
  * Tablet/foldable adaptive support: side-by-side Layer Stack + Canvas on `Expanded` screens; compact bottom tool dock + slide-up Layer Sheet on `Compact` phones.

### Key User Flows

1. **First-Run Model Setup & NPU Context Compilation**:
   * User launches into the **Studio Workspace** with a verified hardware badge (`QNN HTP v73 • Ready` or `Model Required`) and selects an image via the zero-permission Android **Photo Picker**.
   * In the **Model Hub sheet**, the user downloads the compact ONNX pack from Hugging Face (or imports local `.onnx` files). Immediately after download, a one-time **"Optimize for NPU"** pass compiles and caches the HTP v73 context binary (`_ctx.onnx` + `.bin`), making all subsequent launches instant.
2. **Auto-Layerizer Deconstruction (FigPin Flow)**:
   * User selects **Potency (`1X`–`6X`)** and taps **Deconstruct Layers**.
   * Live progress bar and stage indicator step through `1/5 Glyph-Refined OCR Text Mask -> 2/5 Generative Fill Background -> 3/5 Subject Cutout -> 4/5 Hybrid MobileSAM Sub-Object Isolation -> 5/5 PSD Assembly`.
   * Resulting layers appear as interactive cards (`Inpainted Background`, `Subject Cutout`, `OCR Text Mask`, `Isolated Objects`) with individual PNG save/share, one-tap **Export .PSD**, and **Open in Canvas Editor**.
3. **Interactive Canvas Editing (BG Remover, Brush, Lasso)**:
   * User switches to the **Canvas Editor** tab (or opens any layer directly).
   * **BG Remover**: One-tap subject isolation (`RMBG-1.4`) with enclosed inner-loop cleanup on the active layer.
   * **Brush Eraser**: Finger-paint mask overlay with adjustable radius (`8px–120px`), feathering, and a pill toggle between **AI Fill** (runs MI-GAN around the stroke bounding box) and **Cutout** (punches transparent alpha).
   * **Lasso Isolate**: Draw a freehand polygon around any object; toggle **Smart Snap (MobileSAM)** to auto-refine the lasso contour to exact object edges, then extract it into a brand-new transparent layer while optionally keeping or inpainting the original layer.
   * **Lasso Erase**: Draw a freehand polygon and either seamlessly fill it with **AI Fill** or cut it to transparency with **Cutout**.
   * Pinch-to-zoom, two-finger pan, **Before/After split slider**, and **Undo/Redo** run at locked 120 fps via Adreno 740 AGSL shaders.
4. **Engine Telemetry & Terminal Console**:
   * **Engine & Logs** tab combines Demucs Studio's backend switcher (`QNN NPU`, `QNN GPU`, `CPU Low-RAM`), a developer **"Strict NPU (No CPU Fallback)"** verification toggle, and FigPin's live monospace terminal log viewer with stage latency and RAM readouts.

---

## 3. Key Product Decisions & Trade-Offs

* **Decision 1: HTP v73–Verified Static-Shape Model Lineup**

  * *Chosen Approach*:
    * **Background & Subject Matting (Default NPU)**: **RMBG-1.4 (IS-Net)** exported with static `[1, 3, 1024, 1024]` input (pure CNN, \~247 standard ops, W8A16/INT8 QDQ or FP16) for crisp topology-aware matting on Hexagon HTP v73, paired with **U2NetP** (`[1, 3, 320, 320]`, \~4.4 MB) for instant previews. *BiRefNet-Lite* is demoted to an optional high-detail/CPU preset because Swin Transformer / `DeformConv` ops fail clean mobile NPU offload and spike RAM.
    * **Generative Fill & Eraser**: **MI-GAN 512 ONNX** (\~29 MB) exported with strictly static `[1, 4, 512, 512]` (or fixed `[1, 3, 512, 512]` + `[1, 1, 512, 512]`) inputs, W8A16/INT8 QDQ or FP16, avoiding LaMa's FP16-breaking FFT ops. Paired with multi-scale **Telea Fast-Marching** native continuation for `2X–6X` progressive edge passes and offline/no-model fallback.
    * **Lasso Smart Snap & Sub-Object Isolation**: **MobileSAM Split Architecture**—run the heavy **TinyViT Image Encoder** (`[1, 3, 1024, 1024]` static) **once per image on QNN HTP v73 NPU**, and run the tiny **Mask Decoder** on **ORT CPU/XNNPACK** (\~15–25 ms on SD8G2 Cortex-X3, avoiding HTP's dynamic prompt-shape rejection; optional fixed-padded `N=8` HTP mode).
    * **OCR Text Masking**: Bundled **Google ML Kit Text Recognition** (`com.google.mlkit:text-recognition`, zero extra download) refined with **local adaptive thresholding + 3–5 px stroke dilation** inside each detected polygon so MI-GAN inpaints only actual glyph strokes rather than large rectangular background gaps.
  * *Why*: Guarantees genuine Hexagon HTP v73 execution without silent CPU fallbacks while matching desktop FigPin's clean typography removal and multi-object layer separation.

* **Decision 2: Mandatory QNN HTP v73 Bootstrap, Context Caching & Sequential Teardown**

  * *Chosen Approach*:
    * Declare `<uses-native-library android:name="libcdsprpc.so" android:required="false" />` in `AndroidManifest.xml` and set `ADSP_LIBRARY_PATH` to `nativeLibraryDir` + vendor DSP paths before initializing `OrtEnvironment`.
    * Pass `enable_htp_fp16_precision = "1"`, `htp_performance_mode = "burst"` (or `"sustained_high_performance"` for `4X–6X` passes), `setCPUArenaAllocator(false)`, and `setMemoryPatternOptimization(false)`.
    * Load precompiled `_ctx.onnx` + `.bin` context binaries with `OptLevel.NO_OPT` (`ORT_DISABLE_ALL`), stored in `filesDir/qnn_cache/<qnn_runtime_version>/` so runtime upgrades automatically invalidate stale binaries.
    * **Explicitly close and release each `OrtSession`** between Auto-Layerizer stages or model switches, and use reusable `ByteBuffer.allocateDirect` (`FLOAT32`/`UINT8` I/O boundary) to eliminate JNI copy overhead.

* **Decision 3: Hybrid Stage 4 Sub-Object Isolation & Patch-Based Local Inpainting**

  * *Chosen Approach*:
    * **Stage 4 (Sub-Object Isolation)**: Combine connected-component contours with a fast `5×5` grid of point prompts fed into the **already-cached MobileSAM NPU image embedding** (with IoU + stability NMS filtering), separating touching/overlapping foreground objects into distinct layers in under 1.5 seconds with zero extra models.
    * **Local Inpainting**: Crop a padded `512×512` context window centered on the brush/lasso bounding box, run MI-GAN at full local resolution, and feather-blend back into the full-res layer bitmap (scaling to multi-tile passes for large masks and `2X–6X` potency).

* **Decision 4: Adreno 740 AGSL Canvas, Disk-Backed Undo & Pure Kotlin `.psd` Writer**

  * *Chosen Approach*:
    * Offload canvas checkerboard, live feathered brush/lasso masks, layer opacity blending, and Before/After split-screen rendering to **Jetpack Compose `RuntimeShader` (AGSL)** on the Adreno 740 GPU.
    * Store Undo/Redo history as **cropped dirty-rect lossless WebP/PNG patches in `cacheDir`** with a 128 MB in-memory bitmap LRU cap and explicit `Bitmap.recycle()`.
    * Implement a zero-native-dependency binary Adobe Photoshop `.psd` encoder in Kotlin (Version 1, 8-bit RGBA, PackBits RLE channel compression, Layer & Mask Information records + composite preview) exported via `MediaStore` (`Downloads/FigPin Outputs` & `Pictures/FigPin`) + `FileProvider` share intents.

---

## 4. Technical Architecture & Data Strategy

### Architecture & Component Diagram

```text
┌───────────────────────────────────────────────────────────────────────────┐
│              Jetpack Compose UI (Figma Dark + Adreno 740 AGSL)            │
│  ┌─────────────────────┐ ┌─────────────────────┐ ┌─────────────────────┐  │
│  │  Studio Workspace   │ │    Canvas Editor    │ │   Engine & Logs     │  │
│  │ • Photo Picker      │ │ • AGSL 120fps View  │ │ • QNN NPU/GPU/CPU   │  │
│  │ • 1X–6X Potency     │ │ • Layer Stack Dock  │ │ • Strict NPU Verify │  │
│  │ • 5-Stage Progress  │ │ • BG / Brush / Lasso│ │ • Model Hub & Cache │  │
│  │ • Layer Cards & PSD │ │ • AI Fill vs Cutout │ │ • Monospace Console │  │
│  └──────────┬──────────┘ └──────────┬──────────┘ └──────────┬──────────┘  │
└─────────────┼───────────────────────┼───────────────────────┼─────────────┘
              │                       │                       │
              ▼                       ▼                       ▼
┌───────────────────────────────────────────────────────────────────────────┐
│                 FigPinStudioViewModel (StateFlow + Coroutines)            │
│   • Active Project & Layer Stack State     • Disk-Backed Dirty-Rect Undo  │
│   • Pipeline Job Orchestration             • Log Ring Buffer & Telemetry  │
└──────┬──────────────────────────┬───────────────────────────┬─────────────┘
       │                          │                           │
       ▼                          ▼                           ▼
┌─────────────────────┐ ┌───────────────────────┐ ┌─────────────────────────┐
│ AutoLayerizerEngine │ │ InteractiveEditEngine │ │  ModelManager & Export  │
│ 1. ML Kit OCR +     │ │ • BG Remover (RMBG)   │ │ • OkHttp HF Downloader  │
│    Glyph Refinement │ │ • Brush Stroke Mask   │ │ • NPU Context Compiler  │
│ 2. MI-GAN + Telea   │ │ • Lasso Polygon +     │ │ • Local .onnx Importer  │
│    (1X–6X Inpaint)  │ │   MobileSAM Smart Snap│ │ • Binary PSD Writer     │
│ 3. RMBG-1.4 Matting │ │ • 512px Patch & Blend │ │   (PackBits RLE RGBA)   │
│ 4. Hybrid MobileSAM │ │ • AGSL Shader Uniforms│ │ • MediaStore PNG/PSD    │
│    + Contour Split  │ │                       │ │                         │
└──────────┬──────────┘ └───────────┬───────────┘ └─────────────────────────┘
           │                        │
           ▼                        ▼
┌───────────────────────────────────────────────────────────────────────────┐
│         OnnxQnnRuntimeProvider (arm64-v8a / Legacy JNI / Direct IO)       │
│  • FastRPC (libcdsprpc.so) + ADSP_LIBRARY_PATH Bootstrap                  │
│  • QNN HTP v73 NPU (FP16/W8A16, Burst, Versioned Context Cache, NO_OPT)   │
│  • QNN Adreno GPU (libQnnGpu.so) & CPU XNNPACK (MobileSAM Decoder / Safe) │
└───────────────────────────────────────────────────────────────────────────┘
```

### Data Model & State

* **`LayerItem`**: Unique ID, title, layer role (`BACKGROUND_INPAINTED`, `SUBJECT_CUTOUT`, `TEXT_MASK`, `ISOLATED_OBJECT`, `CUSTOM_LAYER`), file-backed full-res bitmap URI + LRU preview reference, visibility boolean, opacity (`0f–1f`), width/height, and origin metadata (`"MI-GAN 2X"` / `"Lasso Isolate"`).
* **`UndoPatchEntry`**: Target `layerId`, dirty bounding `Rect`, pre-edit and post-edit lossless WebP/PNG patch file paths in `cacheDir` (bounded history depth, auto-pruned on project close).
* **`CanvasToolState`**: Active tool (`PAN_ZOOM`, `BG_REMOVE`, `BRUSH_ERASE`, `LASSO_ISOLATE`, `LASSO_ERASE`), erase mode (`AI_GENERATIVE_FILL` vs `TRANSPARENT_CUTOUT`), brush size & feather, `smartSnapEnabled` toggle for MobileSAM, active freehand polygon points, and before/after split offset.
* **`ModelRegistryState`**: Installation status (`NOT_INSTALLED`, `DOWNLOADING`, `COMPILING_NPU_CONTEXT`, `READY`), file size, download progress/MBps, cached QNN runtime version, and selected preset for each model family:
  * *Matting*: `RMBG-1.4 Static 1024` (default NPU), `U2NetP 320` (fast preview), `BiRefNet-Lite` (optional CPU/high-detail).
  * *Inpainting*: `MI-GAN 512 Static ONNX` (+ built-in Telea continuation fallback).
  * *Smart Lasso & Sub-Objects*: `MobileSAM TinyViT Encoder (NPU)` + `Mask Decoder (CPU/XNNPACK)`.
* **`ExecutionBackend`**: `QNN_NPU` (default on Snapdragon 8 Gen 2), `QNN_GPU`, `CPU_LOW_RAM`, plus `strictNpuNoFallback: Boolean` for hardware verification.
* **`LogEntry`**: Timestamp, subsystem tag (`[NPU]`, `[OCR]`, `[INPAINT]`, `[SAM]`, `[AGSL]`, `[PSD]`), severity, and message streamed to the monospace console.

### Interactive Component & State Mapping

* **Photo Picker -> Project Initialization**: Decodes image with safe `inSampleSize` capping working canvas dimensions (max `2048px` longest edge to protect 8 GB RAM during multi-layer RGBA compositing), initializes Base Layer, and clears stale MobileSAM embeddings.
* **Deconstruct Layers Button -> 5-Stage Pipeline**: Runs sequentially on `Dispatchers.IO`, updating `PipelineProgressState` (`0%–100%`), emitting stage logs, closing each ONNX session before opening the next (while retaining the lightweight MobileSAM embedding tensor between Stage 3/4 and Canvas editing), and populating the `LayerItem` stack + auto-saving `.psd` artifact to cache ready for export.
* **Canvas Gestures -> Tool Execution**:
  * `BRUSH_ERASE` / `LASSO_ERASE`: Captures touch strokes or closed polygon path in image coordinates -> writes dirty-rect pre-edit patch to disk Undo stack -> executes either **AI Generative Fill** (MI-GAN `512×512` local crop inference via direct `ByteBuffer` + Telea multi-pass if `Potency > 1X` or model not yet downloaded) or **Transparent Cutout** (`PorterDuff.Mode.CLEAR` feathered mask).
  * `LASSO_ISOLATE`: Captures freehand polygon -> if Smart Snap is enabled & MobileSAM is installed, computes/reuses cached NPU image embeddings, feeds polygon bounding box + centroid point to `sam_mask_decoder` on CPU/XNNPACK, refines mask -> copies masked pixels into a new `LayerItem`, and optionally removes/inpaints from source layer.
* **Export Actions**: Exports single layers as transparent `.png` or full layer stack as binary `.psd` via `MediaStore` (`Downloads/FigPin Outputs`) with toast/snackbar confirmation and Android Share sheet support.

### Key Dependencies & Manifest Configuration

* **ONNX & Qualcomm NPU (ABI-Matched)**: `com.microsoft.onnxruntime:onnxruntime-android-qnn:1.27.0` + `com.qualcomm.qti:qnn-runtime:2.48.0` (single-route QNN integration, `abiFilters += listOf("arm64-v8a")`, `jniLibs.useLegacyPackaging = true`).
* **Manifest FastRPC Declaration**:

  ```xml
  <uses-native-library
      android:name="libcdsprpc.so"
      android:required="false" />
  ```
* **On-Device Text Masking**: `com.google.mlkit:text-recognition:16.0.1` (bundled, no network needed).
* **Networking & Image Rendering**: `okhttp` for resumable Hugging Face `.onnx` downloads, `coil-compose` for thumbnail & layer card previews, `kotlinx-coroutines-android`, Jetpack Compose `RuntimeShader` (AGSL, API 33+), and local fonts (`Plus Jakarta Sans`, `JetBrains Mono`).
* **Permissions**: Only `INTERNET` (for optional Hugging Face model downloads) and `ACCESS_NETWORK_STATE`; zero broad media/storage permissions thanks to Android Photo Picker and `MediaStore`.