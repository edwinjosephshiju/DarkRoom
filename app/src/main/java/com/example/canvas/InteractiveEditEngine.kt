package com.example.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import com.example.ai.model.AiModelId
import com.example.ai.model.EraseMode
import com.example.ai.model.ExecutionBackend
import com.example.ai.model.LayerItem
import com.example.ai.model.LayerRole
import com.example.ai.model.PotencyLevel
import com.example.ai.pipeline.InpaintingEngine
import com.example.ai.pipeline.MattingEngine
import com.example.ai.pipeline.MobileSamEngine
import com.example.ai.runtime.OnnxQnnRuntimeProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

data class LassoIsolateResult(
  val updatedSourceLayer: LayerItem,
  val isolatedLayer: LayerItem,
)

data class ResizeProjectResult(
  val layers: List<LayerItem>,
  val sourceImagePath: String?,
  val width: Int,
  val height: Int,
  val description: String,
)

class InteractiveEditEngine(
  private val context: Context,
  private val runtimeProvider: OnnxQnnRuntimeProvider,
  private val mattingEngine: MattingEngine,
  private val inpaintingEngine: InpaintingEngine,
  private val mobileSamEngine: MobileSamEngine,
  private val undoManager: DiskUndoManager,
  private val onLog: (tag: String, message: String, isError: Boolean) -> Unit,
) {

  /**
   * One-tap Background Remover on the active layer using RMBG-1.4 / U2NetP on HTP v73 NPU.
   */
  suspend fun removeBackgroundOnLayer(
    layer: LayerItem,
    preferredModel: AiModelId,
    potency: PotencyLevel,
    backend: ExecutionBackend,
    strictNoCpuFallback: Boolean,
  ): LayerItem =
    withContext(Dispatchers.Default) {
      val sourceBmp = loadMutableLayerBitmap(layer.filePath)
      try {
        val result =
          mattingEngine.extractForegroundSubject(
            sourceBitmap = sourceBmp,
            preferredModel = preferredModel,
            potency = potency,
            backend = backend,
            strictNoCpuFallback = strictNoCpuFallback,
          )
        runtimeProvider.releaseActiveSession()
        undoManager.recordPatch(
          layerId = layer.id,
          dirtyRect = Rect(0, 0, sourceBmp.width, sourceBmp.height),
          beforeBitmap = sourceBmp,
          afterBitmap = result.cutoutBitmap,
          description = "BG Remove (${result.usedNpuModel})",
        )
        saveLayerBitmap(result.cutoutBitmap, layer.filePath)
        result.cutoutBitmap.recycle()
        layer.copy(
          details = "BG Removed • ${result.usedNpuModel}",
          version = System.currentTimeMillis(),
        )
      } finally {
        sourceBmp.recycle()
      }
    }

  /**
   * Interactive Brush Eraser supporting both AI Generative Fill (MI-GAN 512 / Telea) and
   * Transparent Cutout on software ARGB_8888 layers.
   */
  suspend fun applyBrushErase(
    layer: LayerItem,
    strokePaths: List<List<PointF>>,
    brushRadiusPx: Float,
    eraseMode: EraseMode,
    potency: PotencyLevel,
    backend: ExecutionBackend,
    strictNoCpuFallback: Boolean,
  ): LayerItem =
    withContext(Dispatchers.Default) {
      val sourceBmp = loadMutableLayerBitmap(layer.filePath)
      try {
        val w = sourceBmp.width
        val h = sourceBmp.height
        val maskResult = rasterizeBrushMask(w, h, strokePaths, brushRadiusPx)
        if (maskResult.second.isEmpty) return@withContext layer

        val afterBmp =
          when (eraseMode) {
            EraseMode.AI_GENERATIVE_FILL ->
              inpaintingEngine
                .inpaint(
                  sourceBitmap = sourceBmp,
                  maskBytes = maskResult.first,
                  potency = potency,
                  backend = backend,
                  strictNoCpuFallback = strictNoCpuFallback,
                )
                .also { runtimeProvider.releaseActiveSession() }
            EraseMode.TRANSPARENT_CUTOUT -> applyTransparentCutout(sourceBmp, maskResult.first)
          }

        undoManager.recordPatch(
          layerId = layer.id,
          dirtyRect = maskResult.second,
          beforeBitmap = sourceBmp,
          afterBitmap = afterBmp,
          description = "Brush ${eraseMode.label}",
        )
        saveLayerBitmap(afterBmp, layer.filePath)
        afterBmp.recycle()
        onLog("EDIT", "Applied Brush ${eraseMode.label} to '${layer.name}'.", false)
        layer.copy(
          details = "Brush ${eraseMode.label}",
          version = System.currentTimeMillis(),
        )
      } finally {
        sourceBmp.recycle()
      }
    }

  /**
   * Interactive Lasso Erase supporting AI Generative Fill or Transparent Cutout inside polygon.
   */
  suspend fun applyLassoErase(
    layer: LayerItem,
    polygonPoints: List<PointF>,
    eraseMode: EraseMode,
    potency: PotencyLevel,
    backend: ExecutionBackend,
    strictNoCpuFallback: Boolean,
  ): LayerItem =
    withContext(Dispatchers.Default) {
      if (polygonPoints.size < 3) return@withContext layer
      val sourceBmp = loadMutableLayerBitmap(layer.filePath)
      try {
        val (maskBytes, bounds) = rasterizePolygonMask(sourceBmp.width, sourceBmp.height, polygonPoints)
        if (bounds.isEmpty) return@withContext layer

        val afterBmp =
          when (eraseMode) {
            EraseMode.AI_GENERATIVE_FILL ->
              inpaintingEngine
                .inpaint(
                  sourceBitmap = sourceBmp,
                  maskBytes = maskBytes,
                  potency = potency,
                  backend = backend,
                  strictNoCpuFallback = strictNoCpuFallback,
                )
                .also { runtimeProvider.releaseActiveSession() }
            EraseMode.TRANSPARENT_CUTOUT -> applyTransparentCutout(sourceBmp, maskBytes)
          }

        undoManager.recordPatch(
          layerId = layer.id,
          dirtyRect = bounds,
          beforeBitmap = sourceBmp,
          afterBitmap = afterBmp,
          description = "Lasso ${eraseMode.label}",
        )
        saveLayerBitmap(afterBmp, layer.filePath)
        afterBmp.recycle()
        onLog("EDIT", "Applied Lasso ${eraseMode.label} to '${layer.name}'.", false)
        layer.copy(
          details = "Lasso ${eraseMode.label}",
          version = System.currentTimeMillis(),
        )
      } finally {
        sourceBmp.recycle()
      }
    }

  /**
   * Interactive Lasso Isolate: lifts a polygon selection (optionally refined via MobileSAM Smart
   * Snap) onto a brand-new transparent layer, and optionally removes/inpaints from source layer.
   */
  suspend fun applyLassoIsolate(
    projectId: String,
    sourceLayer: LayerItem,
    polygonPoints: List<PointF>,
    smartSnapEnabled: Boolean,
    removeModeOnSource: EraseMode?, // null = keep source untouched; non-null = cutout or AI fill source
    potency: PotencyLevel,
    backend: ExecutionBackend,
    strictNoCpuFallback: Boolean,
  ): LassoIsolateResult? =
    withContext(Dispatchers.Default) {
      if (polygonPoints.size < 3) return@withContext null
      val sourceBmp = loadMutableLayerBitmap(sourceLayer.filePath)
      try {
        val w = sourceBmp.width
        val h = sourceBmp.height

        var usedSmartSnap = false
        val maskBytes: ByteArray =
          if (smartSnapEnabled && mobileSamEngine.isSmartSnapAvailable()) {
            val snapped =
              mobileSamEngine.snapLassoPolygon(
                imageKey = "${sourceLayer.id}_${sourceLayer.version}",
                bitmap = sourceBmp,
                polygonPoints = polygonPoints,
                backend = backend,
                strictNoCpuFallback = strictNoCpuFallback,
              )
            if (snapped != null) {
              usedSmartSnap = true
              snapped
            } else {
              rasterizePolygonMask(w, h, polygonPoints).first
            }
          } else {
            rasterizePolygonMask(w, h, polygonPoints).first
          }

        val bounds = computeMaskBounds(maskBytes, w, h)
        if (bounds.isEmpty) return@withContext null

        // Extract isolated pixels onto a brand-new transparent layer
        val srcPixels = IntArray(w * h)
        sourceBmp.getPixels(srcPixels, 0, w, 0, 0, w, h)
        val isoPixels = IntArray(w * h)
        for (i in isoPixels.indices) {
          if ((maskBytes[i].toInt() and 0xFF) > 127) {
            isoPixels[i] = srcPixels[i]
          }
        }
        val isolatedBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        isolatedBmp.setPixels(isoPixels, 0, w, 0, 0, w, h)

        val projectDir =
          File(context.cacheDir, "projects/$projectId").apply { if (!exists()) mkdirs() }
        val isoFile = File(projectDir, "lasso_${UUID.randomUUID().toString().take(8)}.png")
        saveLayerBitmap(isolatedBmp, isoFile.absolutePath)
        isolatedBmp.recycle()

        val isolatedLayer =
          LayerItem(
            id = "iso_${UUID.randomUUID()}",
            name = if (usedSmartSnap) "Smart Lasso Object" else "Lasso Cutout",
            role = LayerRole.ISOLATED_OBJECT,
            filePath = isoFile.absolutePath,
            width = w,
            height = h,
            details =
              "${bounds.width()}×${bounds.height()}" +
                if (usedSmartSnap) " • MobileSAM Snap" else " • Freehand",
          )

        val updatedSource =
          if (removeModeOnSource != null) {
            val afterSourceBmp =
              when (removeModeOnSource) {
                EraseMode.AI_GENERATIVE_FILL ->
                  inpaintingEngine
                    .inpaint(
                      sourceBitmap = sourceBmp,
                      maskBytes = maskBytes,
                      potency = potency,
                      backend = backend,
                      strictNoCpuFallback = strictNoCpuFallback,
                    )
                    .also { runtimeProvider.releaseActiveSession() }
                EraseMode.TRANSPARENT_CUTOUT -> applyTransparentCutout(sourceBmp, maskBytes)
              }
            undoManager.recordPatch(
              layerId = sourceLayer.id,
              dirtyRect = bounds,
              beforeBitmap = sourceBmp,
              afterBitmap = afterSourceBmp,
              description = "Lasso Isolate (${removeModeOnSource.label})",
            )
            saveLayerBitmap(afterSourceBmp, sourceLayer.filePath)
            afterSourceBmp.recycle()
            sourceLayer.copy(version = System.currentTimeMillis())
          } else {
            sourceLayer
          }

        onLog(
          "EDIT",
          "Isolated ${bounds.width()}×${bounds.height()} object" +
            if (usedSmartSnap) " using MobileSAM Smart Snap." else ".",
          false,
        )
        LassoIsolateResult(updatedSourceLayer = updatedSource, isolatedLayer = isolatedLayer)
      } finally {
        sourceBmp.recycle()
      }
    }

  /**
   * Resizes (percentage downscale or quality-enhancing upscale) the source comparison bitmap and
   * all project layers coherently into versioned PNGs so Split Compare, Undo/Redo, and .PSD export
   * stay pixel-aligned.
   */
  suspend fun resizeAndEnhanceProject(
    projectId: String,
    sourceImagePath: String?,
    layers: List<LayerItem>,
    params: ResizeUpscaleParams,
  ): ResizeProjectResult =
    withContext(Dispatchers.Default) {
      val dstW =
        params.targetWidth.coerceIn(
          ImageResizerUpscalerEngine.MIN_EDGE_PX,
          ImageResizerUpscalerEngine.MAX_EDGE_PX,
        )
      val dstH =
        params.targetHeight.coerceIn(
          ImageResizerUpscalerEngine.MIN_EDGE_PX,
          ImageResizerUpscalerEngine.MAX_EDGE_PX,
        )
      val clampedParams = params.copy(targetWidth = dstW, targetHeight = dstH)

      val projectDir =
        File(context.cacheDir, "projects/$projectId").apply { if (!exists()) mkdirs() }
      val tag = UUID.randomUUID().toString().take(8)
      val startMs = System.currentTimeMillis()

      val newSourcePath =
        if (!sourceImagePath.isNullOrBlank() && File(sourceImagePath).exists()) {
          val srcBmp = loadMutableLayerBitmap(sourceImagePath)
          val processedSrc =
            try {
              ImageResizerUpscalerEngine.processBitmap(srcBmp, clampedParams)
            } finally {
              srcBmp.recycle()
            }
          val outSrcFile = File(projectDir, "source_scaled_${tag}.png")
          saveLayerBitmap(processedSrc, outSrcFile.absolutePath)
          processedSrc.recycle()
          outSrcFile.absolutePath
        } else {
          sourceImagePath
        }

      val refW = layers.firstOrNull()?.width ?: dstW
      val refH = layers.firstOrNull()?.height ?: dstH
      val sharpPct = (clampedParams.sharpness.coerceIn(0f, 1f) * 100).toInt()
      val actionLabel =
        when {
          dstW < refW || dstH < refH -> "Downscale ${dstW}×${dstH}"
          dstW > refW || dstH > refH -> "Upscale ${dstW}×${dstH}"
          else -> "Enhance ${dstW}×${dstH}"
        }

      val nowVersion = System.currentTimeMillis()
      val updatedLayers =
        layers.mapIndexed { index, layer ->
          val layerBmp = loadMutableLayerBitmap(layer.filePath)
          val processed =
            try {
              ImageResizerUpscalerEngine.processBitmap(layerBmp, clampedParams)
            } finally {
              layerBmp.recycle()
            }
          val outLayerFile = File(projectDir, "layer_${index}_scaled_${tag}.png")
          saveLayerBitmap(processed, outLayerFile.absolutePath)
          processed.recycle()

          layer.copy(
            filePath = outLayerFile.absolutePath,
            width = dstW,
            height = dstH,
            details = "$actionLabel • Sharp ${sharpPct}%",
            version = nowVersion + index,
          )
        }

      val elapsedMs = System.currentTimeMillis() - startMs
      onLog(
        "RESIZE",
        "$actionLabel across ${updatedLayers.size} layer(s) in ${elapsedMs}ms (Sharp ${sharpPct}%, Clarity ${(clampedParams.detailClarity.coerceIn(0f, 1f) * 100).toInt()}%).",
        false,
      )

      ResizeProjectResult(
        layers = updatedLayers,
        sourceImagePath = newSourcePath,
        width = dstW,
        height = dstH,
        description = actionLabel,
      )
    }

  private fun applyTransparentCutout(sourceBitmap: Bitmap, maskBytes: ByteArray): Bitmap {
    val w = sourceBitmap.width
    val h = sourceBitmap.height
    val out = sourceBitmap.copy(Bitmap.Config.ARGB_8888, true)

    val maskBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val maskPixels = IntArray(w * h)
    for (i in maskPixels.indices) {
      val a = maskBytes[i].toInt() and 0xFF
      maskPixels[i] = if (a > 0) (a shl 24) else 0
    }
    maskBmp.setPixels(maskPixels, 0, w, 0, 0, w, h)

    val canvas = Canvas(out)
    val clearPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }
    canvas.drawBitmap(maskBmp, 0f, 0f, clearPaint)
    maskBmp.recycle()
    return out
  }

  private fun rasterizeBrushMask(
    width: Int,
    height: Int,
    strokePaths: List<List<PointF>>,
    radiusPx: Float,
  ): Pair<ByteArray, Rect> {
    val maskBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(maskBmp)
    val paint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = radiusPx * 2f
      }
    val dotPaint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
      }

    for (stroke in strokePaths) {
      if (stroke.isEmpty()) continue
      if (stroke.size == 1) {
        canvas.drawCircle(stroke[0].x, stroke[0].y, radiusPx, dotPaint)
      } else {
        val path = Path().apply { moveTo(stroke[0].x, stroke[0].y) }
        for (i in 1 until stroke.size) {
          path.lineTo(stroke[i].x, stroke[i].y)
        }
        canvas.drawPath(path, paint)
      }
    }

    val pixels = IntArray(width * height)
    maskBmp.getPixels(pixels, 0, width, 0, 0, width, height)
    maskBmp.recycle()

    val maskBytes = ByteArray(width * height)
    for (i in pixels.indices) {
      maskBytes[i] = Color.alpha(pixels[i]).toByte()
    }
    return maskBytes to computeMaskBounds(maskBytes, width, height)
  }

  private fun rasterizePolygonMask(
    width: Int,
    height: Int,
    polygonPoints: List<PointF>,
  ): Pair<ByteArray, Rect> {
    val maskBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(maskBmp)
    val path =
      Path().apply {
        moveTo(polygonPoints[0].x, polygonPoints[0].y)
        for (i in 1 until polygonPoints.size) {
          lineTo(polygonPoints[i].x, polygonPoints[i].y)
        }
        close()
      }
    val paint =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
      }
    canvas.drawPath(path, paint)

    val pixels = IntArray(width * height)
    maskBmp.getPixels(pixels, 0, width, 0, 0, width, height)
    maskBmp.recycle()

    val maskBytes = ByteArray(width * height)
    for (i in pixels.indices) {
      maskBytes[i] = Color.alpha(pixels[i]).toByte()
    }
    return maskBytes to computeMaskBounds(maskBytes, width, height)
  }

  private fun computeMaskBounds(maskBytes: ByteArray, width: Int, height: Int): Rect {
    var left = width
    var top = height
    var right = 0
    var bottom = 0
    for (y in 0 until height) {
      val row = y * width
      for (x in 0 until width) {
        if ((maskBytes[row + x].toInt() and 0xFF) > 127) {
          if (x < left) left = x
          if (x + 1 > right) right = x + 1
          if (y < top) top = y
          if (y + 1 > bottom) bottom = y + 1
        }
      }
    }
    return if (left < right && top < bottom) Rect(left, top, right, bottom) else Rect()
  }

  private fun loadMutableLayerBitmap(path: String): Bitmap {
    val opts =
      BitmapFactory.Options().apply {
        inPreferredConfig = Bitmap.Config.ARGB_8888
        inMutable = true
      }
    val bmp =
      BitmapFactory.decodeFile(path, opts)
        ?: throw IllegalStateException("Unable to load layer bitmap: $path")
    return if (bmp.isMutable && bmp.config == Bitmap.Config.ARGB_8888) {
      bmp
    } else {
      bmp.copy(Bitmap.Config.ARGB_8888, true).also { bmp.recycle() }
    }
  }

  private fun saveLayerBitmap(bitmap: Bitmap, path: String) {
    FileOutputStream(path).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
  }
}
