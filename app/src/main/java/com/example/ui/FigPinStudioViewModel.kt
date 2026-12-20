package com.example.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.PointF
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.model.AiModelId
import com.example.ai.model.CanvasTool
import com.example.ai.model.EraseMode
import com.example.ai.model.ExecutionBackend
import com.example.ai.model.HardwareCapabilities
import com.example.ai.model.LayerItem
import com.example.ai.model.LayerRole
import com.example.ai.model.LogEntry
import com.example.ai.model.LogSeverity
import com.example.ai.model.ModelRegistryEntry
import com.example.ai.model.PipelineProgress
import com.example.ai.model.PotencyLevel
import com.example.ai.model.ProcessingStage
import com.example.ai.pipeline.AutoLayerizerEngine
import com.example.ai.pipeline.InpaintingEngine
import com.example.ai.pipeline.MattingEngine
import com.example.ai.pipeline.MobileSamEngine
import com.example.ai.pipeline.OcrTextMaskEngine
import com.example.ai.runtime.ModelManager
import com.example.ai.runtime.OnnxQnnRuntimeProvider
import com.example.canvas.DiskUndoManager
import com.example.canvas.InteractiveEditEngine
import com.example.canvas.ResizeUpscaleParams
import com.example.data.StudioPreferences
import com.example.data.StudioSettings
import com.example.export.PsdExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.max

enum class StudioTab(val title: String) {
  WORKSPACE("Studio"),
  CANVAS("Canvas"),
  ENGINE("Engine"),
}

data class StudioUiState(
  val activeTab: StudioTab = StudioTab.WORKSPACE,
  val hardware: HardwareCapabilities? = null,
  val settings: StudioSettings = StudioSettings(),
  val models: Map<AiModelId, ModelRegistryEntry> = emptyMap(),
  val projectId: String = "proj_init",
  val sourceImageName: String = "",
  val sourceImagePath: String? = null,
  val imageWidth: Int = 0,
  val imageHeight: Int = 0,
  val layers: List<LayerItem> = emptyList(),
  val activeLayerId: String? = null,
  val pipelineProgress: PipelineProgress = PipelineProgress(),
  val isPipelineRunning: Boolean = false,
  val lastPsdFilePath: String? = null,
  val activeTool: CanvasTool = CanvasTool.PAN_ZOOM,
  val eraseMode: EraseMode = EraseMode.AI_GENERATIVE_FILL,
  val brushRadiusPx: Float = 36f,
  val isolateSourceAction: EraseMode? = EraseMode.TRANSPARENT_CUTOUT,
  val isCanvasBusy: Boolean = false,
  val canUndo: Boolean = false,
  val canRedo: Boolean = false,
  val splitCompareEnabled: Boolean = false,
  val splitPosition: Float = 0.5f,
  val logs: List<LogEntry> = emptyList(),
  val snackbarMessage: String? = null,
)

class FigPinStudioViewModel(application: Application) : AndroidViewModel(application) {

  companion object {
    private const val MAX_CANVAS_EDGE = 2048
    private const val MAX_LOG_LINES = 250
  }

  private val appContext = application.applicationContext
  private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
  private var logIdCounter = 0L

  private val preferences = StudioPreferences(appContext)
  private val runtimeProvider = OnnxQnnRuntimeProvider(appContext)
  private val psdExporter = PsdExporter(appContext)
  private val diskUndoManager = DiskUndoManager(appContext)

  private val modelManager =
    ModelManager(appContext, runtimeProvider) { tag, msg, isErr ->
      appendLog(tag, msg, if (isErr) LogSeverity.ERROR else LogSeverity.INFO)
    }

  private val ocrEngine = OcrTextMaskEngine()
  private val inpaintingEngine =
    InpaintingEngine(runtimeProvider, modelManager) { tag, msg, isErr ->
      appendLog(tag, msg, if (isErr) LogSeverity.ERROR else LogSeverity.NPU)
    }
  private val mattingEngine =
    MattingEngine(runtimeProvider, modelManager) { tag, msg, isErr ->
      appendLog(tag, msg, if (isErr) LogSeverity.ERROR else LogSeverity.NPU)
    }
  private val mobileSamEngine =
    MobileSamEngine(runtimeProvider, modelManager) { tag, msg, isErr ->
      appendLog(tag, msg, if (isErr) LogSeverity.ERROR else LogSeverity.NPU)
    }

  private val autoLayerizerEngine =
    AutoLayerizerEngine(
      context = appContext,
      runtimeProvider = runtimeProvider,
      ocrEngine = ocrEngine,
      inpaintingEngine = inpaintingEngine,
      mattingEngine = mattingEngine,
      mobileSamEngine = mobileSamEngine,
      psdExporter = psdExporter,
    ) { tag, msg, isErr ->
      appendLog(tag, msg, if (isErr) LogSeverity.ERROR else LogSeverity.NPU)
    }

  private val interactiveEditEngine =
    InteractiveEditEngine(
      context = appContext,
      runtimeProvider = runtimeProvider,
      mattingEngine = mattingEngine,
      inpaintingEngine = inpaintingEngine,
      mobileSamEngine = mobileSamEngine,
      undoManager = diskUndoManager,
    ) { tag, msg, isErr ->
      appendLog(tag, msg, if (isErr) LogSeverity.ERROR else LogSeverity.INFO)
    }

  private val _uiState = MutableStateFlow(StudioUiState())
  val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

  private var activeJob: Job? = null

  init {
    val hw = runtimeProvider.detectHardwareCapabilities()
    val defaultBackend =
      when {
        runtimeProvider.isQnnNpuSupported() -> ExecutionBackend.QNN_NPU
        runtimeProvider.isQnnGpuSupported() -> ExecutionBackend.QNN_GPU
        else -> ExecutionBackend.CPU_LOW_RAM
      }
    _uiState.update { it.copy(hardware = hw) }
    appendLog(
      "SYS",
      "Initialized DarkRoom Studio • SoC=${hw.socModel} • RAM=${hw.totalRamMb}MB • NPU=${runtimeProvider.isQnnNpuSupported()} • AGSL=${hw.agslSupported}",
      LogSeverity.NPU,
    )

    viewModelScope.launch {
      preferences.settingsFlow(defaultBackend).collect { settings ->
        _uiState.update { it.copy(settings = settings) }
      }
    }
    viewModelScope.launch {
      modelManager.models.collect { models -> _uiState.update { it.copy(models = models) } }
    }
  }

  fun selectTab(tab: StudioTab) {
    _uiState.update { it.copy(activeTab = tab) }
  }

  fun consumeSnackbar() {
    _uiState.update { it.copy(snackbarMessage = null) }
  }

  fun clearLogs() {
    _uiState.update { it.copy(logs = emptyList()) }
  }

  fun setBackend(backend: ExecutionBackend) {
    viewModelScope.launch {
      val strict = _uiState.value.settings.strictNpuNoFallback
      val effective = runtimeProvider.resolveEffectiveBackend(backend, strict)
      preferences.setBackend(backend)
      runtimeProvider.releaseActiveSession()
      if (effective != backend) {
        appendLog(
          "NPU",
          "${backend.shortBadge} unavailable on this device; routing to ${effective.shortBadge}.",
          LogSeverity.WARN,
        )
        _uiState.update {
          it.copy(
            snackbarMessage =
              "${backend.shortBadge} unavailable here; using ${effective.shortBadge}"
          )
        }
      } else {
        appendLog("NPU", "Switched execution backend to ${backend.label}.", LogSeverity.NPU)
      }
    }
  }

  fun setPotency(potency: PotencyLevel) {
    viewModelScope.launch {
      preferences.setPotency(potency)
      appendLog("PIPE", "AI Potency set to ${potency.title}.", LogSeverity.INFO)
    }
  }

  fun setPreferredMattingModel(modelId: AiModelId) {
    viewModelScope.launch {
      preferences.setPreferredMattingModel(modelId)
      appendLog("MODEL", "Selected matting preset: ${modelId.displayName}.", LogSeverity.INFO)
    }
  }

  fun setStrictNpuNoFallback(enabled: Boolean) {
    viewModelScope.launch {
      preferences.setStrictNpuNoFallback(enabled)
      runtimeProvider.releaseActiveSession()
      val npuReady = runtimeProvider.isQnnNpuSupported()
      appendLog(
        "NPU",
        when {
          enabled && npuReady ->
            "Enabled Force Pure NPU mode (sustained HTP v73 with safe hybrid fallback)."
          enabled && !npuReady ->
            "Force NPU toggled, but Hexagon HTP NPU is unavailable here; using safe CPU Low-RAM."
          else -> "Disabled Force Pure NPU mode (standard hybrid QNN/CPU routing)."
        },
        if (enabled && !npuReady) LogSeverity.WARN else LogSeverity.NPU,
      )
      if (enabled && !npuReady) {
        _uiState.update {
          it.copy(
            snackbarMessage =
              "Hexagon NPU not present on this device; safely using CPU Low-RAM."
          )
        }
      }
    }
  }

  fun setSmartSnapEnabled(enabled: Boolean) {
    viewModelScope.launch { preferences.setSmartSnapEnabled(enabled) }
  }

  fun setActiveTool(tool: CanvasTool) {
    _uiState.update { it.copy(activeTool = tool) }
  }

  fun setEraseMode(mode: EraseMode) {
    _uiState.update { it.copy(eraseMode = mode) }
  }

  fun setBrushRadius(radiusPx: Float) {
    _uiState.update { it.copy(brushRadiusPx = radiusPx.coerceIn(8f, 120f)) }
  }

  fun setIsolateSourceAction(mode: EraseMode?) {
    _uiState.update { it.copy(isolateSourceAction = mode) }
  }

  fun setSplitCompareEnabled(enabled: Boolean) {
    _uiState.update { it.copy(splitCompareEnabled = enabled) }
  }

  fun setSplitPosition(pos: Float) {
    _uiState.update { it.copy(splitPosition = pos.coerceIn(0.05f, 0.95f)) }
  }

  fun selectActiveLayer(layerId: String) {
    _uiState.update { it.copy(activeLayerId = layerId) }
  }

  fun toggleLayerVisibility(layerId: String) {
    _uiState.update { state ->
      state.copy(
        layers = state.layers.map { if (it.id == layerId) it.copy(visible = !it.visible) else it }
      )
    }
  }

  fun setLayerOpacity(layerId: String, opacity: Float) {
    _uiState.update { state ->
      state.copy(
        layers =
          state.layers.map {
            if (it.id == layerId) it.copy(opacity = opacity.coerceIn(0f, 1f)) else it
          }
      )
    }
  }

  fun deleteLayer(layerId: String) {
    _uiState.update { state ->
      if (state.layers.size <= 1) {
        return@update state.copy(snackbarMessage = "At least one layer must remain in the stack.")
      }
      val filtered = state.layers.filterNot { it.id == layerId }
      val nextActive =
        if (state.activeLayerId == layerId) filtered.lastOrNull()?.id else state.activeLayerId
      state.copy(layers = filtered, activeLayerId = nextActive)
    }
  }

  fun downloadModel(modelId: AiModelId) {
    viewModelScope.launch {
      modelManager.downloadModel(
        modelId = modelId,
        strictNoCpuFallback = _uiState.value.settings.strictNpuNoFallback,
      )
    }
  }

  fun importLocalModel(modelId: AiModelId, uri: Uri) {
    viewModelScope.launch {
      modelManager.importLocalModel(
        modelId = modelId,
        uri = uri,
        strictNoCpuFallback = _uiState.value.settings.strictNpuNoFallback,
      )
    }
  }

  fun compileNpuContext(modelId: AiModelId) {
    viewModelScope.launch {
      modelManager.compileNpuContextForModel(
        modelId = modelId,
        strictNoCpuFallback = _uiState.value.settings.strictNpuNoFallback,
      )
    }
  }

  fun deleteModel(modelId: AiModelId) {
    viewModelScope.launch { modelManager.deleteModel(modelId) }
  }

  fun importImageFromUri(uri: Uri) {
    viewModelScope.launch(Dispatchers.IO) {
      try {
        val projectId = "proj_${UUID.randomUUID().toString().take(8)}"
        val projDir =
          File(appContext.cacheDir, "projects/$projectId").apply { if (!exists()) mkdirs() }
        val baseBitmap = decodeSoftwareWorkingBitmap(uri)
        val baseFile = File(projDir, "source_original.png")
        FileOutputStream(baseFile).use { out ->
          baseBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }

        // Duplicate working layer so Original remains intact for Before/After Split Compare
        val workingFile = File(projDir, "working_base.png")
        baseFile.copyTo(workingFile, overwrite = true)

        val w = baseBitmap.width
        val h = baseBitmap.height
        baseBitmap.recycle()

        diskUndoManager.clearAll()
        mobileSamEngine.clearCache()

        val initialLayer =
          LayerItem(
            id = "base_${UUID.randomUUID()}",
            name = "Base Layer",
            role = LayerRole.ORIGINAL,
            filePath = workingFile.absolutePath,
            width = w,
            height = h,
            details = "${w}×${h} ARGB_8888",
          )

        val name = resolveDisplayName(uri)
        appendLog("IO", "Loaded '$name' ($w×$h, software ARGB_8888).", LogSeverity.INFO)

        _uiState.update {
          it.copy(
            projectId = projectId,
            sourceImageName = name,
            sourceImagePath = baseFile.absolutePath,
            imageWidth = w,
            imageHeight = h,
            layers = listOf(initialLayer),
            activeLayerId = initialLayer.id,
            lastPsdFilePath = null,
            pipelineProgress =
              PipelineProgress(
                stage = ProcessingStage.IDLE,
                progress = 0f,
                description = "Ready to deconstruct or edit in Canvas.",
              ),
            canUndo = false,
            canRedo = false,
            snackbarMessage = "Loaded $name ($w×$h)",
          )
        }
      } catch (e: Throwable) {
        val msg = e.localizedMessage ?: "Failed to load image"
        appendLog("IO", "Image load failed: $msg", LogSeverity.ERROR)
        _uiState.update { it.copy(snackbarMessage = "Load failed: $msg") }
      }
    }
  }

  fun runAutoDeconstruction() {
    val state = _uiState.value
    val sourcePath = state.sourceImagePath ?: return
    if (state.isPipelineRunning) return

    activeJob =
      viewModelScope.launch {
        _uiState.update { it.copy(isPipelineRunning = true) }
        try {
          val srcBmp =
            withContext(Dispatchers.IO) {
              BitmapFactory.decodeFile(
                sourcePath,
                BitmapFactory.Options().apply {
                  inPreferredConfig = Bitmap.Config.ARGB_8888
                  inMutable = false
                },
              )
            } ?: throw IllegalStateException("Source image unavailable.")

          val output =
            try {
              autoLayerizerEngine.runPipeline(
                projectId = state.projectId,
                sourceBitmap = srcBmp,
                potency = state.settings.potency,
                preferredMattingModel = state.settings.preferredMattingModel,
                backend = state.settings.backend,
                strictNoCpuFallback = state.settings.strictNpuNoFallback,
              ) { progress ->
                _uiState.update { it.copy(pipelineProgress = progress) }
              }
            } finally {
              srcBmp.recycle()
            }

          diskUndoManager.clearAll()
          _uiState.update {
            it.copy(
              layers = output.layers,
              activeLayerId = output.layers.getOrNull(1)?.id ?: output.layers.firstOrNull()?.id,
              lastPsdFilePath = output.psdFile.absolutePath,
              isPipelineRunning = false,
              canUndo = false,
              canRedo = false,
              snackbarMessage = "Extracted ${output.layers.size} layers & built .PSD",
            )
          }
        } catch (e: Throwable) {
          val msg = e.localizedMessage ?: e.javaClass.simpleName
          appendLog("PIPE", "Pipeline failed: $msg", LogSeverity.ERROR)
          _uiState.update {
            it.copy(
              isPipelineRunning = false,
              pipelineProgress =
                PipelineProgress(
                  stage = ProcessingStage.FAILED,
                  progress = 0f,
                  description = "Error: $msg",
                ),
              snackbarMessage = "Deconstruction failed: $msg",
            )
          }
        }
      }
  }

  fun runBgRemovalOnActiveLayer() {
    val state = _uiState.value
    val activeLayer = state.layers.find { it.id == state.activeLayerId } ?: return
    if (state.isCanvasBusy) return

    viewModelScope.launch {
      _uiState.update { it.copy(isCanvasBusy = true) }
      try {
        val updated =
          interactiveEditEngine.removeBackgroundOnLayer(
            layer = activeLayer,
            preferredModel = state.settings.preferredMattingModel,
            potency = state.settings.potency,
            backend = state.settings.backend,
            strictNoCpuFallback = state.settings.strictNpuNoFallback,
          )
        replaceLayer(updated, snackbar = "Removed background on ${updated.name}")
      } catch (e: Throwable) {
        appendLog("EDIT", "BG remove error: ${e.localizedMessage}", LogSeverity.ERROR)
        _uiState.update {
          it.copy(isCanvasBusy = false, snackbarMessage = "BG remove failed: ${e.localizedMessage}")
        }
      }
    }
  }

  fun commitBrushStrokes(strokes: List<List<PointF>>) {
    val state = _uiState.value
    val activeLayer = state.layers.find { it.id == state.activeLayerId } ?: return
    if (strokes.isEmpty() || state.isCanvasBusy) return

    viewModelScope.launch {
      _uiState.update { it.copy(isCanvasBusy = true) }
      try {
        val updated =
          interactiveEditEngine.applyBrushErase(
            layer = activeLayer,
            strokePaths = strokes,
            brushRadiusPx = state.brushRadiusPx,
            eraseMode = state.eraseMode,
            potency = state.settings.potency,
            backend = state.settings.backend,
            strictNoCpuFallback = state.settings.strictNpuNoFallback,
          )
        replaceLayer(updated, snackbar = null)
      } catch (e: Throwable) {
        appendLog("EDIT", "Brush erase error: ${e.localizedMessage}", LogSeverity.ERROR)
        _uiState.update {
          it.copy(isCanvasBusy = false, snackbarMessage = "Erase failed: ${e.localizedMessage}")
        }
      }
    }
  }

  fun commitLassoErase(polygon: List<PointF>) {
    val state = _uiState.value
    val activeLayer = state.layers.find { it.id == state.activeLayerId } ?: return
    if (polygon.size < 3 || state.isCanvasBusy) return

    viewModelScope.launch {
      _uiState.update { it.copy(isCanvasBusy = true) }
      try {
        val updated =
          interactiveEditEngine.applyLassoErase(
            layer = activeLayer,
            polygonPoints = polygon,
            eraseMode = state.eraseMode,
            potency = state.settings.potency,
            backend = state.settings.backend,
            strictNoCpuFallback = state.settings.strictNpuNoFallback,
          )
        replaceLayer(updated, snackbar = "Lasso ${state.eraseMode.label} applied")
      } catch (e: Throwable) {
        appendLog("EDIT", "Lasso erase error: ${e.localizedMessage}", LogSeverity.ERROR)
        _uiState.update {
          it.copy(
            isCanvasBusy = false,
            snackbarMessage = "Lasso erase failed: ${e.localizedMessage}",
          )
        }
      }
    }
  }

  fun commitLassoIsolate(polygon: List<PointF>) {
    val state = _uiState.value
    val activeLayer = state.layers.find { it.id == state.activeLayerId } ?: return
    if (polygon.size < 3 || state.isCanvasBusy) return

    viewModelScope.launch {
      _uiState.update { it.copy(isCanvasBusy = true) }
      try {
        val res =
          interactiveEditEngine.applyLassoIsolate(
            projectId = state.projectId,
            sourceLayer = activeLayer,
            polygonPoints = polygon,
            smartSnapEnabled = state.settings.smartSnapEnabled,
            removeModeOnSource = state.isolateSourceAction,
            potency = state.settings.potency,
            backend = state.settings.backend,
            strictNoCpuFallback = state.settings.strictNpuNoFallback,
          )
        if (res != null) {
          _uiState.update { cur ->
            val updatedList =
              cur.layers.map {
                if (it.id == res.updatedSourceLayer.id) res.updatedSourceLayer else it
              } + res.isolatedLayer
            cur.copy(
              layers = updatedList,
              activeLayerId = res.isolatedLayer.id,
              isCanvasBusy = false,
              canUndo = diskUndoManager.canUndo,
              canRedo = diskUndoManager.canRedo,
              snackbarMessage = "Isolated onto '${res.isolatedLayer.name}'",
            )
          }
        } else {
          _uiState.update {
            it.copy(isCanvasBusy = false, snackbarMessage = "Selection was empty.")
          }
        }
      } catch (e: Throwable) {
        appendLog("EDIT", "Lasso isolate error: ${e.localizedMessage}", LogSeverity.ERROR)
        _uiState.update {
          it.copy(
            isCanvasBusy = false,
            snackbarMessage = "Lasso isolate failed: ${e.localizedMessage}",
          )
        }
      }
    }
  }

  fun applyResizeUpscale(
    targetWidth: Int,
    targetHeight: Int,
    sharpness: Float,
    detailClarity: Float,
  ) {
    val state = _uiState.value
    if (state.layers.isEmpty() || state.isCanvasBusy || state.isPipelineRunning) return

    val clampedW =
      targetWidth.coerceIn(
        com.example.canvas.ImageResizerUpscalerEngine.MIN_EDGE_PX,
        com.example.canvas.ImageResizerUpscalerEngine.MAX_EDGE_PX,
      )
    val clampedH =
      targetHeight.coerceIn(
        com.example.canvas.ImageResizerUpscalerEngine.MIN_EDGE_PX,
        com.example.canvas.ImageResizerUpscalerEngine.MAX_EDGE_PX,
      )

    viewModelScope.launch {
      _uiState.update { it.copy(isCanvasBusy = true) }
      try {
        val beforeWidth = state.imageWidth
        val beforeHeight = state.imageHeight
        val beforeSourcePath = state.sourceImagePath
        val beforeLayers = state.layers

        val result =
          interactiveEditEngine.resizeAndEnhanceProject(
            projectId = state.projectId,
            sourceImagePath = beforeSourcePath,
            layers = beforeLayers,
            params =
              ResizeUpscaleParams(
                targetWidth = clampedW,
                targetHeight = clampedH,
                sharpness = sharpness,
                detailClarity = detailClarity,
              ),
          )

        diskUndoManager.recordResizeSnapshot(
          beforeWidth = beforeWidth,
          beforeHeight = beforeHeight,
          afterWidth = result.width,
          afterHeight = result.height,
          beforeSourcePath = beforeSourcePath,
          afterSourcePath = result.sourceImagePath,
          beforeLayers = beforeLayers,
          afterLayers = result.layers,
          description = result.description,
        )
        mobileSamEngine.clearCache()

        val verb =
          when {
            result.width < beforeWidth || result.height < beforeHeight ->
              "Downscaled to ${result.width}×${result.height}"
            result.width > beforeWidth || result.height > beforeHeight ->
              "Upscaled & sharpened to ${result.width}×${result.height}"
            else -> "Enhanced quality & sharpness (${result.width}×${result.height})"
          }

        _uiState.update {
          it.copy(
            layers = result.layers,
            sourceImagePath = result.sourceImagePath,
            imageWidth = result.width,
            imageHeight = result.height,
            isCanvasBusy = false,
            canUndo = diskUndoManager.canUndo,
            canRedo = diskUndoManager.canRedo,
            snackbarMessage = verb,
          )
        }
      } catch (e: Throwable) {
        appendLog("RESIZE", "Resize/Upscale error: ${e.localizedMessage}", LogSeverity.ERROR)
        _uiState.update {
          it.copy(
            isCanvasBusy = false,
            snackbarMessage = "Resize failed: ${e.localizedMessage}",
          )
        }
      }
    }
  }

  fun undo() {
    val state = _uiState.value
    if (!diskUndoManager.canUndo || state.isCanvasBusy) return
    viewModelScope.launch {
      val result =
        diskUndoManager.undoProject(
          layers = state.layers,
          sourceImagePath = state.sourceImagePath,
          imageWidth = state.imageWidth,
          imageHeight = state.imageHeight,
        ) ?: return@launch
      if (result.dimensionsChanged) {
        mobileSamEngine.clearCache()
      }
      _uiState.update {
        it.copy(
          layers = result.layers,
          sourceImagePath = result.sourceImagePath,
          imageWidth = result.imageWidth,
          imageHeight = result.imageHeight,
          isCanvasBusy = false,
          canUndo = diskUndoManager.canUndo,
          canRedo = diskUndoManager.canRedo,
          snackbarMessage = result.message,
        )
      }
    }
  }

  fun redo() {
    val state = _uiState.value
    if (!diskUndoManager.canRedo || state.isCanvasBusy) return
    viewModelScope.launch {
      val result =
        diskUndoManager.redoProject(
          layers = state.layers,
          sourceImagePath = state.sourceImagePath,
          imageWidth = state.imageWidth,
          imageHeight = state.imageHeight,
        ) ?: return@launch
      if (result.dimensionsChanged) {
        mobileSamEngine.clearCache()
      }
      _uiState.update {
        it.copy(
          layers = result.layers,
          sourceImagePath = result.sourceImagePath,
          imageWidth = result.imageWidth,
          imageHeight = result.imageHeight,
          isCanvasBusy = false,
          canUndo = diskUndoManager.canUndo,
          canRedo = diskUndoManager.canRedo,
          snackbarMessage = result.message,
        )
      }
    }
  }

  fun exportPsdToDownloads() {
    val state = _uiState.value
    if (state.layers.isEmpty()) return
    viewModelScope.launch {
      _uiState.update { it.copy(isCanvasBusy = true) }
      try {
        val psdFile =
          withContext(Dispatchers.IO) {
            val outDir =
              File(appContext.cacheDir, "projects/${state.projectId}").apply {
                if (!exists()) mkdirs()
              }
            val file = File(outDir, "darkroom_layers.psd")
            psdExporter.exportPsdFromLayerItems(state.layers, file)
            val savedUri =
              psdExporter.savePsdToDownloads(
                file,
                "DarkRoom_${System.currentTimeMillis()}.psd",
              )
            if (savedUri == null) {
              throw IllegalStateException("Unable to write .PSD into Downloads.")
            }
            file
          }
        appendLog("PSD", "Saved multi-layer .PSD to Downloads/DarkRoom Outputs.", LogSeverity.INFO)
        _uiState.update {
          it.copy(
            lastPsdFilePath = psdFile.absolutePath,
            isCanvasBusy = false,
            snackbarMessage = "Saved .PSD to Downloads/DarkRoom Outputs",
          )
        }
      } catch (e: Throwable) {
        appendLog("PSD", "PSD export error: ${e.localizedMessage}", LogSeverity.ERROR)
        _uiState.update {
          it.copy(
            isCanvasBusy = false,
            snackbarMessage = "PSD export failed: ${e.localizedMessage}",
          )
        }
      }
    }
  }

  fun exportLayerPng(layer: LayerItem) {
    viewModelScope.launch(Dispatchers.IO) {
      try {
        val safeName = layer.name.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val savedUri =
          psdExporter.savePngToPictures(
            File(layer.filePath),
            "DarkRoom_${safeName}_${System.currentTimeMillis()}.png",
          )
        if (savedUri == null) {
          throw IllegalStateException("Unable to write PNG into Pictures.")
        }
        appendLog("IO", "Saved '${layer.name}' PNG to Pictures/DarkRoom.", LogSeverity.INFO)
        _uiState.update {
          it.copy(snackbarMessage = "Saved ${layer.name}.png to Pictures/DarkRoom")
        }
      } catch (e: Throwable) {
        _uiState.update {
          it.copy(snackbarMessage = "PNG save failed: ${e.localizedMessage}")
        }
      }
    }
  }

  fun buildShareIntentForFile(filePath: String, mimeType: String, title: String): Intent {
    val uri = psdExporter.getShareUri(File(filePath))
    val shareIntent =
      Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
    return Intent.createChooser(shareIntent, title)
  }

  fun buildAndSharePsd(onIntentReady: (Intent) -> Unit) {
    val state = _uiState.value
    if (state.layers.isEmpty()) return
    viewModelScope.launch {
      _uiState.update { it.copy(isCanvasBusy = true) }
      try {
        val psdFile =
          withContext(Dispatchers.IO) {
            val outDir =
              File(appContext.cacheDir, "projects/${state.projectId}").apply {
                if (!exists()) mkdirs()
              }
            val file = File(outDir, "darkroom_share.psd")
            psdExporter.exportPsdFromLayerItems(state.layers, file)
          }
        _uiState.update {
          it.copy(lastPsdFilePath = psdFile.absolutePath, isCanvasBusy = false)
        }
        onIntentReady(
          buildShareIntentForFile(
            psdFile.absolutePath,
            "application/octet-stream",
            "Share DarkRoom .PSD Project",
          )
        )
      } catch (e: Throwable) {
        _uiState.update {
          it.copy(
            isCanvasBusy = false,
            snackbarMessage = "Share failed: ${e.localizedMessage}",
          )
        }
      }
    }
  }

  private fun replaceLayer(updated: LayerItem, snackbar: String?) {
    _uiState.update { state ->
      state.copy(
        layers = state.layers.map { if (it.id == updated.id) updated else it },
        isCanvasBusy = false,
        canUndo = diskUndoManager.canUndo,
        canRedo = diskUndoManager.canRedo,
        snackbarMessage = snackbar ?: state.snackbarMessage,
      )
    }
  }

  private fun decodeSoftwareWorkingBitmap(uri: Uri): Bitmap {
    val raw =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val src = ImageDecoder.createSource(appContext.contentResolver, uri)
        ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
          decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
          decoder.isMutableRequired = true
          val maxDim = max(info.size.width, info.size.height)
          if (maxDim > MAX_CANVAS_EDGE) {
            val scale = MAX_CANVAS_EDGE.toFloat() / maxDim.toFloat()
            decoder.setTargetSize(
              (info.size.width * scale).toInt().coerceAtLeast(1),
              (info.size.height * scale).toInt().coerceAtLeast(1),
            )
          }
        }
      } else {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        appContext.contentResolver.openInputStream(uri)?.use {
          BitmapFactory.decodeStream(it, null, boundsOpts)
        }
        val maxDim = max(boundsOpts.outWidth, boundsOpts.outHeight)
        var sample = 1
        while (maxDim / sample > MAX_CANVAS_EDGE) sample *= 2
        val decodeOpts =
          BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = true
          }
        appContext.contentResolver.openInputStream(uri)?.use {
          BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: throw IllegalStateException("Cannot decode selected image.")
      }

    return if (raw.config == Bitmap.Config.ARGB_8888 && raw.isMutable) {
      raw
    } else {
      raw.copy(Bitmap.Config.ARGB_8888, true).also { raw.recycle() }
    }
  }

  private fun resolveDisplayName(uri: Uri): String {
    val cursor =
      appContext.contentResolver.query(
        uri,
        arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
        null,
        null,
        null,
      )
    cursor?.use {
      if (it.moveToFirst()) {
        val idx = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
        if (idx >= 0) return it.getString(idx)
      }
    }
    return "poster_${System.currentTimeMillis() % 10000}.png"
  }

  private fun appendLog(tag: String, message: String, severity: LogSeverity) {
    val entry =
      LogEntry(
        id = ++logIdCounter,
        timestamp = timeFormat.format(Date()),
        tag = tag,
        severity = severity,
        message = message,
      )
    _uiState.update { state ->
      val next = (state.logs + entry).takeLast(MAX_LOG_LINES)
      state.copy(logs = next)
    }
  }

  override fun onCleared() {
    super.onCleared()
    activeJob?.cancel()
    viewModelScope.launch { runtimeProvider.releaseAll() }
    diskUndoManager.clearAll()
  }
}
