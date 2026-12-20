package com.example.ai.model

import android.graphics.Rect

enum class ExecutionBackend(val label: String, val shortBadge: String) {
  QNN_NPU("Qualcomm QNN NPU (HTP v73)", "HTP v73 NPU"),
  QNN_GPU("Qualcomm QNN GPU (Adreno 740)", "Adreno GPU"),
  CPU_LOW_RAM("CPU Safe (Low-RAM)", "CPU Low-RAM"),
}

enum class PotencyLevel(val multiplier: Int, val title: String, val description: String) {
  P1X(1, "1X Standard", "Fast single-pass NPU fill & cutout"),
  P2X(2, "2X Enhanced", "Two-pass refinement + inner-loop cleanup"),
  P4X(4, "4X High Detail", "Multi-pass structural continuation"),
  P6X(6, "6X Max Quality", "Sustained 6-pass maximum edge & fill precision"),
}

enum class AiModelId(
  val fileName: String,
  val displayName: String,
  val roleTag: String,
  val summary: String,
  val approxSizeMb: Int,
  val minValidBytes: Long,
  val downloadUrl: String,
  val supportsNpuContext: Boolean,
) {
  RMBG_1_4(
    fileName = "rmbg_1_4_fp16.onnx",
    displayName = "RMBG-1.4 Matting (FP16)",
    roleTag = "BG & Subject",
    summary = "Static 1024×1024 CNN matting for crisp cutouts & negative-space loops on HTP v73.",
    approxSizeMb = 88,
    minValidBytes = 10_000_000L,
    downloadUrl = "https://huggingface.co/briaai/RMBG-1.4/resolve/main/onnx/model_fp16.onnx",
    supportsNpuContext = true,
  ),
  U2NETP(
    fileName = "u2netp.onnx",
    displayName = "U2NetP Portable",
    roleTag = "Fast BG",
    summary = "Ultra-light 320×320 subject segmentation (~4.4 MB) for instant previews.",
    approxSizeMb = 5,
    minValidBytes = 1_000_000L,
    downloadUrl = "https://huggingface.co/edgetools/u2netp/resolve/main/u2netp.onnx",
    supportsNpuContext = true,
  ),
  MIGAN_512(
    fileName = "migan_512.onnx",
    displayName = "MI-GAN 512 Inpainter",
    roleTag = "AI Eraser & Fill",
    summary = "Mobile-first 512×512 depthwise CNN inpainter without FP16-breaking FFT ops.",
    approxSizeMb = 29,
    minValidBytes = 5_000_000L,
    downloadUrl = "https://huggingface.co/imagingforgood/mi-gan-512-onnx/resolve/main/migan.onnx",
    supportsNpuContext = true,
  ),
  MOBILESAM_ENCODER(
    fileName = "mobile_sam_image_encoder.onnx",
    displayName = "MobileSAM TinyViT Encoder",
    roleTag = "Smart Lasso NPU",
    summary = "Computes 1024×1024 image embeddings once per photo on Hexagon HTP v73.",
    approxSizeMb = 19,
    minValidBytes = 4_000_000L,
    downloadUrl =
      "https://huggingface.co/Acly/MobileSAM/resolve/main/mobile_sam_image_encoder.onnx",
    supportsNpuContext = true,
  ),
  MOBILESAM_DECODER(
    fileName = "sam_mask_decoder_single.onnx",
    displayName = "MobileSAM Mask Decoder",
    roleTag = "Smart Lasso CPU",
    summary = "Sub-25ms interactive prompt decoder on Cortex-X3 CPU without unloading HTP.",
    approxSizeMb = 16,
    minValidBytes = 2_000_000L,
    downloadUrl =
      "https://huggingface.co/Acly/MobileSAM/resolve/main/sam_mask_decoder_single.onnx",
    supportsNpuContext = false,
  ),
}

enum class ModelInstallStatus {
  NOT_INSTALLED,
  DOWNLOADING,
  COMPILING_NPU_CONTEXT,
  READY,
  ERROR,
}

data class ModelRegistryEntry(
  val modelId: AiModelId,
  val status: ModelInstallStatus = ModelInstallStatus.NOT_INSTALLED,
  val fileSizeMb: Long = 0L,
  val downloadProgress: Float = 0f,
  val downloadSpeedText: String = "",
  val npuContextReady: Boolean = false,
  val statusMessage: String = "Not downloaded",
)

enum class LayerRole(val defaultTitle: String) {
  ORIGINAL("Original Image"),
  BACKGROUND_INPAINTED("Inpainted Background (No Text)"),
  SUBJECT_CUTOUT("Foreground Subject Cutout"),
  TEXT_MASK("OCR Text Mask"),
  ISOLATED_OBJECT("Isolated Object"),
  CUSTOM_LAYER("Edited Layer"),
}

data class LayerItem(
  val id: String,
  val name: String,
  val role: LayerRole,
  val filePath: String,
  val width: Int,
  val height: Int,
  val visible: Boolean = true,
  val opacity: Float = 1.0f,
  val details: String = "",
  val version: Long = System.currentTimeMillis(),
)

data class UndoPatchEntry(
  val id: String,
  val layerId: String,
  val dirtyRect: Rect,
  val beforePatchPath: String,
  val afterPatchPath: String,
  val description: String,
)

data class ResizeUndoEntry(
  val id: String,
  val beforeWidth: Int,
  val beforeHeight: Int,
  val afterWidth: Int,
  val afterHeight: Int,
  val beforeSourcePath: String?,
  val afterSourcePath: String?,
  val beforeLayers: List<LayerItem>,
  val afterLayers: List<LayerItem>,
  val description: String,
)

enum class ProcessingStage(val label: String) {
  IDLE("Ready"),
  INITIALIZING("Initializing"),
  OCR_DETECTION("1/5 OCR Text Mask"),
  INPAINTING_BACKGROUND("2/5 AI Inpaint Background"),
  SUBJECT_SEGMENTATION("3/5 Subject Cutout"),
  OBJECT_DETECTION("4/5 Sub-Object Isolation"),
  PSD_ASSEMBLY("5/5 PSD Assembly"),
  COMPLETED("Completed"),
  FAILED("Failed"),
}

data class PipelineProgress(
  val stage: ProcessingStage = ProcessingStage.IDLE,
  val progress: Float = 0f,
  val description: String = "Import an image to begin layer deconstruction.",
  val elapsedMs: Long = 0L,
)

enum class CanvasTool(val label: String) {
  PAN_ZOOM("Pan"),
  BG_REMOVE("BG Cut"),
  BRUSH_ERASE("Brush"),
  LASSO_ISOLATE("Isolate"),
  LASSO_ERASE("Lasso"),
  RESIZE_UPSCALE("Resize"),
}

enum class EraseMode(val label: String) {
  AI_GENERATIVE_FILL("AI Fill"),
  TRANSPARENT_CUTOUT("Cutout"),
}

enum class LogSeverity {
  INFO,
  NPU,
  WARN,
  ERROR,
}

data class LogEntry(
  val id: Long,
  val timestamp: String,
  val tag: String,
  val severity: LogSeverity,
  val message: String,
)

data class HardwareCapabilities(
  val socModel: String,
  val hardwareName: String,
  val totalRamMb: Long,
  val availableRamMb: Long,
  val isSnapdragon8Gen2: Boolean,
  val adspPathReady: Boolean,
  val agslSupported: Boolean,
)
