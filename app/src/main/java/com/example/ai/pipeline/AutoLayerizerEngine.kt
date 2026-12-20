package com.example.ai.pipeline

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import com.example.ai.model.AiModelId
import com.example.ai.model.ExecutionBackend
import com.example.ai.model.LayerItem
import com.example.ai.model.LayerRole
import com.example.ai.model.PipelineProgress
import com.example.ai.model.PotencyLevel
import com.example.ai.model.ProcessingStage
import com.example.ai.runtime.OnnxQnnRuntimeProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

data class DeconstructionOutput(
  val layers: List<LayerItem>,
  val psdFile: File,
  val totalMs: Long,
)

class AutoLayerizerEngine(
  private val context: Context,
  private val runtimeProvider: OnnxQnnRuntimeProvider,
  private val ocrEngine: OcrTextMaskEngine,
  private val inpaintingEngine: InpaintingEngine,
  private val mattingEngine: MattingEngine,
  private val mobileSamEngine: MobileSamEngine,
  private val psdExporter: com.example.export.PsdExporter,
  private val onLog: (tag: String, message: String, isError: Boolean) -> Unit,
) {

  /**
   * Executes FigPin's 5-stage layer separation pipeline sequentially within 8 GB RAM:
   * 1. ML Kit OCR + Glyph-Refined Text Mask
   * 2. MI-GAN 512 / Telea Background Inpainting (1X..6X Potency)
   * 3. RMBG-1.4 / U2NetP Subject Cutout (chained from Stage 2's clean text-free image)
   * 4. Hybrid MobileSAM + Connected-Component Sub-Object Isolation (from Stage 2 clean image)
   * 5. Native Binary Photoshop .PSD Assembly
   */
  suspend fun runPipeline(
    projectId: String,
    sourceBitmap: Bitmap,
    potency: PotencyLevel,
    preferredMattingModel: AiModelId,
    backend: ExecutionBackend,
    strictNoCpuFallback: Boolean,
    onProgress: (PipelineProgress) -> Unit,
  ): DeconstructionOutput =
    withContext(Dispatchers.Default) {
      val pipelineStart = System.currentTimeMillis()
      val jobDir = File(context.cacheDir, "projects/$projectId").apply { if (!exists()) mkdirs() }
      val width = sourceBitmap.width
      val height = sourceBitmap.height

      onProgress(
        PipelineProgress(
          stage = ProcessingStage.INITIALIZING,
          progress = 0.06f,
          description = "Initializing ${potency.title} on ${backend.shortBadge}...",
        )
      )
      onLog(
        "PIPE",
        "Starting 5-Stage DarkRoom Deconstruction ($width×$height, ${potency.title}, ${backend.shortBadge})",
        false,
      )

      // STAGE 1: Glyph-Refined OCR Text Mask
      onProgress(
        PipelineProgress(
          stage = ProcessingStage.OCR_DETECTION,
          progress = 0.20f,
          description = "Stage 1/5: Detecting typography & building glyph mask...",
          elapsedMs = System.currentTimeMillis() - pipelineStart,
        )
      )
      val ocrResult = ocrEngine.detectAndCreateGlyphMask(sourceBitmap)
      val textMaskFile = savePngLayer(ocrResult.maskOverlayBitmap, File(jobDir, "text_mask.png"))
      onLog(
        "OCR",
        "Detected ${ocrResult.regionCount} text lines; generated glyph-refined mask.",
        false,
      )

      // STAGE 2: AI Inpainted Background (No Text)
      onProgress(
        PipelineProgress(
          stage = ProcessingStage.INPAINTING_BACKGROUND,
          progress = 0.42f,
          description = "Stage 2/5: Reconstructing text-free background (${potency.title})...",
          elapsedMs = System.currentTimeMillis() - pipelineStart,
        )
      )
      val cleanBgBitmap =
        inpaintingEngine.inpaint(
          sourceBitmap = sourceBitmap,
          maskBytes = ocrResult.maskBytes,
          potency = potency,
          backend = backend,
          strictNoCpuFallback = strictNoCpuFallback,
        )
      val bgFile = savePngLayer(cleanBgBitmap, File(jobDir, "background_no_text.png"))
      runtimeProvider.releaseActiveSession()

      // STAGE 3: Subject Cutout (chained cleanly from Stage 2's text-free image!)
      onProgress(
        PipelineProgress(
          stage = ProcessingStage.SUBJECT_SEGMENTATION,
          progress = 0.65f,
          description = "Stage 3/5: Extracting subject cutout from clean image...",
          elapsedMs = System.currentTimeMillis() - pipelineStart,
        )
      )
      val mattingResult =
        mattingEngine.extractForegroundSubject(
          sourceBitmap = cleanBgBitmap,
          preferredModel = preferredMattingModel,
          potency = potency,
          backend = backend,
          strictNoCpuFallback = strictNoCpuFallback,
        )
      val subjectFile = savePngLayer(mattingResult.cutoutBitmap, File(jobDir, "subjects.png"))
      runtimeProvider.releaseActiveSession()

      // STAGE 4: Hybrid MobileSAM + Connected-Component Sub-Object Isolation (from Stage 2 clean image)
      onProgress(
        PipelineProgress(
          stage = ProcessingStage.OBJECT_DETECTION,
          progress = 0.82f,
          description = "Stage 4/5: Isolating foreground sub-objects...",
          elapsedMs = System.currentTimeMillis() - pipelineStart,
        )
      )
      val samCutouts =
        if (mobileSamEngine.isSmartSnapAvailable()) {
          mobileSamEngine.isolateGridObjects(
            imageKey = "${projectId}_clean",
            cleanBitmap = cleanBgBitmap,
            backend = backend,
            strictNoCpuFallback = strictNoCpuFallback,
          )
        } else {
          emptyList()
        }
      val isolatedCutouts =
        samCutouts.ifEmpty {
          extractConnectedContourObjects(cleanBgBitmap, mattingResult.alphaMask)
        }
      runtimeProvider.releaseActiveSession()

      val layers = mutableListOf<LayerItem>()
      layers.add(
        LayerItem(
          id = "bg_${UUID.randomUUID()}",
          name = "Inpainted Background (No Text)",
          role = LayerRole.BACKGROUND_INPAINTED,
          filePath = bgFile.absolutePath,
          width = width,
          height = height,
          details = "${potency.title} • ${ocrResult.regionCount} text regions cleared",
        )
      )
      layers.add(
        LayerItem(
          id = "subj_${UUID.randomUUID()}",
          name = "Foreground Subject Cutout",
          role = LayerRole.SUBJECT_CUTOUT,
          filePath = subjectFile.absolutePath,
          width = width,
          height = height,
          details = "${mattingResult.usedNpuModel} (${potency.title})",
        )
      )
      for (obj in isolatedCutouts) {
        val objFile = savePngLayer(obj.bitmap, File(jobDir, "isolated_object_${obj.index}.png"))
        obj.bitmap.recycle()
        layers.add(
          LayerItem(
            id = "obj_${obj.index}_${UUID.randomUUID()}",
            name = "Isolated Object #${obj.index}",
            role = LayerRole.ISOLATED_OBJECT,
            filePath = objFile.absolutePath,
            width = width,
            height = height,
            details =
              "Bounds ${obj.boundingBox.width()}×${obj.boundingBox.height()} • Conf ${(obj.confidence * 100).toInt()}%",
          )
        )
      }
      layers.add(
        LayerItem(
          id = "text_${UUID.randomUUID()}",
          name = "OCR Text Layer",
          role = LayerRole.TEXT_MASK,
          filePath = textMaskFile.absolutePath,
          width = width,
          height = height,
          details = "${ocrResult.regionCount} typography regions isolated",
        )
      )

      // Recycle temporary stage bitmaps cleanly
      ocrResult.maskOverlayBitmap.recycle()
      cleanBgBitmap.recycle()
      mattingResult.cutoutBitmap.recycle()

      // STAGE 5: Native Binary Photoshop .PSD Assembly
      onProgress(
        PipelineProgress(
          stage = ProcessingStage.PSD_ASSEMBLY,
          progress = 0.94f,
          description = "Stage 5/5: Assembling multi-layer Photoshop .PSD...",
          elapsedMs = System.currentTimeMillis() - pipelineStart,
        )
      )
      val psdFile = File(jobDir, "poster_layers.psd")
      psdExporter.exportPsdFromLayerItems(layers, psdFile)

      val totalMs = System.currentTimeMillis() - pipelineStart
      onLog("PSD", "Exported ${layers.size}-layer binary .PSD (${psdFile.length() / 1024} KB) in ${totalMs}ms.", false)

      onProgress(
        PipelineProgress(
          stage = ProcessingStage.COMPLETED,
          progress = 1.0f,
          description = "Deconstruction complete (${layers.size} layers in ${totalMs / 1000f}s)",
          elapsedMs = totalMs,
        )
      )

      DeconstructionOutput(layers = layers, psdFile = psdFile, totalMs = totalMs)
    }

  internal fun extractConnectedContourObjects(
    cleanBitmap: Bitmap,
    alphaMask: ByteArray,
    maxObjects: Int = 4,
  ): List<IsolatedObjectCutout> {
    val w = cleanBitmap.width
    val h = cleanBitmap.height
    val visited = BooleanArray(w * h)
    val minArea = (w * h * 0.012f).toInt()
    val queue = IntArray(w * h)
    val srcPixels = IntArray(w * h)
    cleanBitmap.getPixels(srcPixels, 0, w, 0, 0, w, h)

    data class Component(val area: Int, val bounds: Rect, val indices: IntArray)
    val components = mutableListOf<Component>()

    for (startY in 0 until h step 2) {
      for (startX in 0 until w step 2) {
        val startIdx = startY * w + startX
        if (visited[startIdx] || (alphaMask[startIdx].toInt() and 0xFF) < 128) continue

        var qHead = 0
        var qTail = 0
        queue[qTail++] = startIdx
        visited[startIdx] = true

        var left = startX
        var top = startY
        var right = startX + 1
        var bottom = startY + 1

        while (qHead < qTail) {
          val cur = queue[qHead++]
          val cx = cur % w
          val cy = cur / w
          if (cx < left) left = cx
          if (cx + 1 > right) right = cx + 1
          if (cy < top) top = cy
          if (cy + 1 > bottom) bottom = cy + 1

          val neighbors = intArrayOf(cur - 1, cur + 1, cur - w, cur + w)
          for (nIdx in neighbors) {
            if (nIdx in 0 until (w * h) && !visited[nIdx]) {
              val nx = nIdx % w
              if (kotlin.math.abs(nx - cx) <= 1 && (alphaMask[nIdx].toInt() and 0xFF) >= 128) {
                visited[nIdx] = true
                queue[qTail++] = nIdx
              }
            }
          }
        }

        if (qTail >= minArea) {
          components.add(Component(qTail, Rect(left, top, right, bottom), queue.copyOf(qTail)))
        }
      }
    }

    return components
      .sortedByDescending { it.area }
      .take(maxObjects)
      .mapIndexed { idx, comp ->
        val outPixels = IntArray(w * h)
        for (pixelIdx in comp.indices) {
          if (pixelIdx in outPixels.indices) {
            outPixels[pixelIdx] = srcPixels[pixelIdx]
          }
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.setPixels(outPixels, 0, w, 0, 0, w, h)
        IsolatedObjectCutout(
          index = idx + 1,
          boundingBox = comp.bounds,
          bitmap = bmp,
          confidence = 0.85f,
        )
      }
  }

  private fun savePngLayer(bitmap: Bitmap, file: File): File {
    FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
    return file
  }
}
