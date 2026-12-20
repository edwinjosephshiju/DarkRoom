package com.example.ai.pipeline

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import android.graphics.Rect
import com.example.ai.model.AiModelId
import com.example.ai.model.ExecutionBackend
import com.example.ai.runtime.ModelManager
import com.example.ai.runtime.OnnxQnnRuntimeProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

data class SamCachedEmbedding(
  val imageKey: String,
  val origWidth: Int,
  val origHeight: Int,
  val scaledWidth: Int,
  val scaledHeight: Int,
  val data: FloatArray, // [1, 256, 64, 64]
)

data class IsolatedObjectCutout(
  val index: Int,
  val boundingBox: Rect,
  val bitmap: Bitmap,
  val confidence: Float,
)

class MobileSamEngine(
  private val runtimeProvider: OnnxQnnRuntimeProvider,
  private val modelManager: ModelManager,
  private val onLog: (tag: String, message: String, isError: Boolean) -> Unit,
) {

  companion object {
    private const val SAM_INPUT_SIZE = 1024
    private const val EMBED_FLOATS = 256 * 64 * 64
  }

  private var cachedEmbedding: SamCachedEmbedding? = null

  fun clearCache() {
    cachedEmbedding = null
  }

  fun isSmartSnapAvailable(): Boolean =
    modelManager.isModelReady(AiModelId.MOBILESAM_ENCODER) &&
      modelManager.isModelReady(AiModelId.MOBILESAM_DECODER)

  /**
   * Computes or returns cached [1, 256, 64, 64] image embeddings on Snapdragon HTP v73 NPU.
   */
  suspend fun ensureImageEmbedding(
    imageKey: String,
    bitmap: Bitmap,
    backend: ExecutionBackend,
    strictNoCpuFallback: Boolean,
  ): SamCachedEmbedding? =
    withContext(Dispatchers.Default) {
      val existing = cachedEmbedding
      if (existing != null && existing.imageKey == imageKey) {
        return@withContext existing
      }
      if (!isSmartSnapAvailable()) return@withContext null

      val startMs = System.currentTimeMillis()
      val encoderFile = modelManager.getModelFile(AiModelId.MOBILESAM_ENCODER)
      val origW = bitmap.width
      val origH = bitmap.height
      val scale = SAM_INPUT_SIZE.toFloat() / max(origW, origH).toFloat()
      val scaledW = max(1, (origW * scale).toInt())
      val scaledH = max(1, (origH * scale).toInt())

      val scaledBmp = Bitmap.createScaledBitmap(bitmap, scaledW, scaledH, true)
      val scaledPixels = IntArray(scaledW * scaledH)
      scaledBmp.getPixels(scaledPixels, 0, scaledW, 0, 0, scaledW, scaledH)
      if (scaledBmp !== bitmap) scaledBmp.recycle()

      val plane = SAM_INPUT_SIZE * SAM_INPUT_SIZE
      val inputBuf =
        ByteBuffer.allocateDirect(4 * 3 * plane).order(ByteOrder.nativeOrder()).asFloatBuffer()
      // ImageNet mean/std normalization, bottom-right padded to 1024x1024
      for (y in 0 until scaledH) {
        val srcRow = y * scaledW
        val dstRow = y * SAM_INPUT_SIZE
        for (x in 0 until scaledW) {
          val px = scaledPixels[srcRow + x]
          val dstIdx = dstRow + x
          inputBuf.put(dstIdx, ((Color.red(px) / 255f) - 0.485f) / 0.229f)
          inputBuf.put(plane + dstIdx, ((Color.green(px) / 255f) - 0.456f) / 0.224f)
          inputBuf.put(2 * plane + dstIdx, ((Color.blue(px) / 255f) - 0.406f) / 0.225f)
        }
      }
      inputBuf.rewind()

      val resolved = runtimeProvider.resolveEffectiveBackend(backend, strictNoCpuFallback)
      val backendsToTry = listOf(resolved, ExecutionBackend.CPU_LOW_RAM).distinct()

      var embedding: FloatArray? = null
      for (tryBackend in backendsToTry) {
        val attempt =
          runCatching {
            runtimeProvider.withModelSession(
              modelId = AiModelId.MOBILESAM_ENCODER,
              modelFile = encoderFile,
              backend = tryBackend,
              enableFp16Precision = true,
              sustainedPass = false,
              strictNoCpuFallback = strictNoCpuFallback,
            ) { env, session ->
              val inputEntry = session.inputInfo.entries.first()
              val tensorInfo = inputEntry.value.info as? ai.onnxruntime.TensorInfo
              val floatArr = FloatArray(3 * plane)
              inputBuf.rewind()
              inputBuf.get(floatArr)
              val tensor =
                com.example.ai.runtime.OnnxTensorHelper.createFloatOrFp16Tensor(
                  env = env,
                  data = floatArr,
                  shape = longArrayOf(1L, 3L, SAM_INPUT_SIZE.toLong(), SAM_INPUT_SIZE.toLong()),
                  expectedType = tensorInfo?.type,
                )
              try {
                session.run(mapOf(inputEntry.key to tensor)).use { outputs ->
                  val outTensor = outputs[0] as OnnxTensor
                  com.example.ai.runtime.OnnxTensorHelper.readTensorAsFloatArray(
                    outTensor,
                    maxElements = EMBED_FLOATS,
                  )
                }
              } finally {
                runCatching { tensor.close() }
              }
            }
          }
        if (attempt.isSuccess) {
          embedding = attempt.getOrThrow()
          val elapsed = System.currentTimeMillis() - startMs
          onLog("SAM", "MobileSAM encoder (${tryBackend.shortBadge}) cached in ${elapsed}ms.", false)
          break
        } else {
          onLog(
            "SAM",
            "MobileSAM encoder on ${tryBackend.shortBadge} failed (${attempt.exceptionOrNull()?.localizedMessage}).",
            false,
          )
        }
      }
      if (embedding == null) return@withContext null

      SamCachedEmbedding(
          imageKey = imageKey,
          origWidth = origW,
          origHeight = origH,
          scaledWidth = scaledW,
          scaledHeight = scaledH,
          data = embedding,
        )
        .also { cachedEmbedding = it }
    }

  /**
   * Refines a user's freehand lasso polygon using the cached MobileSAM embedding + standalone
   * 4-thread CPU decoder (<25ms). Returns a full-res binary mask (0 or 255).
   */
  suspend fun snapLassoPolygon(
    imageKey: String,
    bitmap: Bitmap,
    polygonPoints: List<PointF>,
    backend: ExecutionBackend,
    strictNoCpuFallback: Boolean,
  ): ByteArray? =
    withContext(Dispatchers.Default) {
      if (polygonPoints.size < 3 || !isSmartSnapAvailable()) return@withContext null
      val embedding =
        ensureImageEmbedding(imageKey, bitmap, backend, strictNoCpuFallback) ?: return@withContext null

      var minX = Float.MAX_VALUE
      var minY = Float.MAX_VALUE
      var maxX = -Float.MAX_VALUE
      var maxY = -Float.MAX_VALUE
      var sumX = 0f
      var sumY = 0f
      for (pt in polygonPoints) {
        minX = min(minX, pt.x)
        minY = min(minY, pt.y)
        maxX = max(maxX, pt.x)
        maxY = max(maxY, pt.y)
        sumX += pt.x
        sumY += pt.y
      }
      val cx = sumX / polygonPoints.size
      val cy = sumY / polygonPoints.size

      val scale = SAM_INPUT_SIZE.toFloat() / max(embedding.origWidth, embedding.origHeight).toFloat()
      // Prompt: [box_top_left (label 2), box_bottom_right (label 3), centroid (label 1)]
      val coords =
        floatArrayOf(
          minX * scale,
          minY * scale,
          maxX * scale,
          maxY * scale,
          cx * scale,
          cy * scale,
        )
      val labels = floatArrayOf(2f, 3f, 1f)

      decodePromptToMask(embedding, coords, labels)?.first
    }

  /**
   * Hybrid Stage 4 Sub-Object Isolation: runs a 4x4 grid of point prompts on cached MobileSAM
   * embedding, filters by IoU confidence + mask IoU NMS, and extracts clean RGBA object layers.
   */
  suspend fun isolateGridObjects(
    imageKey: String,
    cleanBitmap: Bitmap,
    backend: ExecutionBackend,
    strictNoCpuFallback: Boolean,
    maxObjects: Int = 5,
  ): List<IsolatedObjectCutout> =
    withContext(Dispatchers.Default) {
      if (!isSmartSnapAvailable()) return@withContext emptyList()
      val embedding =
        ensureImageEmbedding(imageKey, cleanBitmap, backend, strictNoCpuFallback)
          ?: return@withContext emptyList()

      val width = cleanBitmap.width
      val height = cleanBitmap.height
      val totalArea = (width * height).toFloat()
      val scale = SAM_INPUT_SIZE.toFloat() / max(width, height).toFloat()

      val candidates = mutableListOf<Pair<ByteArray, Float>>()
      val gridSteps = 4
      for (gy in 1..gridSteps) {
        val py = (height * gy) / (gridSteps + 1).toFloat()
        for (gx in 1..gridSteps) {
          val px = (width * gx) / (gridSteps + 1).toFloat()
          val res =
            decodePromptToMask(
              embedding = embedding,
              pointCoords = floatArrayOf(px * scale, py * scale),
              pointLabels = floatArrayOf(1f),
            ) ?: continue
          val (mask, iou) = res
          if (iou < 0.78f) continue
          val area = countMaskArea(mask)
          val ratio = area / totalArea
          // Skip tiny noise (<1.5%) and full-canvas background (>65%)
          if (ratio in 0.015f..0.65f) {
            candidates.add(mask to iou)
          }
        }
      }

      // Deduplicate with IoU NMS (>0.60)
      val sorted = candidates.sortedByDescending { it.second }
      val accepted = mutableListOf<Pair<ByteArray, Float>>()
      for (cand in sorted) {
        val overlaps = accepted.any { existing -> maskIoU(cand.first, existing.first) > 0.60f }
        if (!overlaps) {
          accepted.add(cand)
          if (accepted.size >= maxObjects) break
        }
      }

      val srcPixels = IntArray(width * height)
      cleanBitmap.getPixels(srcPixels, 0, width, 0, 0, width, height)

      accepted.mapIndexed { idx, (mask, iou) ->
        var left = width
        var top = height
        var right = 0
        var bottom = 0
        val outPixels = IntArray(width * height)
        for (y in 0 until height) {
          val row = y * width
          for (x in 0 until width) {
            val i = row + x
            if ((mask[i].toInt() and 0xFF) > 127) {
              outPixels[i] = srcPixels[i]
              if (x < left) left = x
              if (x + 1 > right) right = x + 1
              if (y < top) top = y
              if (y + 1 > bottom) bottom = y + 1
            }
          }
        }
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.setPixels(outPixels, 0, width, 0, 0, width, height)
        IsolatedObjectCutout(
          index = idx + 1,
          boundingBox = Rect(left, top, right, bottom),
          bitmap = bmp,
          confidence = iou,
        )
      }
    }

  private suspend fun decodePromptToMask(
    embedding: SamCachedEmbedding,
    pointCoords: FloatArray,
    pointLabels: FloatArray,
  ): Pair<ByteArray, Float>? {
    val decoderFile = modelManager.getModelFile(AiModelId.MOBILESAM_DECODER)
    val numPts = pointLabels.size
    return try {
      runtimeProvider.withMobileSamDecoderSession(decoderFile) { env, session ->
        val tensors = mutableListOf<OnnxTensor>()
        val inputs = mutableMapOf<String, OnnxTensor>()
        try {
          for ((name, nodeInfo) in session.inputInfo) {
            val expectedType = (nodeInfo.info as? ai.onnxruntime.TensorInfo)?.type
            val t =
              when {
                name.contains("embed", ignoreCase = true) ->
                  com.example.ai.runtime.OnnxTensorHelper.createFloatOrFp16Tensor(
                    env = env,
                    data = embedding.data,
                    shape = longArrayOf(1L, 256L, 64L, 64L),
                    expectedType = expectedType,
                  )
                name.contains("coord", ignoreCase = true) ->
                  com.example.ai.runtime.OnnxTensorHelper.createFloatOrFp16Tensor(
                    env = env,
                    data = pointCoords,
                    shape = longArrayOf(1L, numPts.toLong(), 2L),
                    expectedType = expectedType,
                  )
                name.contains("label", ignoreCase = true) ->
                  com.example.ai.runtime.OnnxTensorHelper.createFloatOrFp16Tensor(
                    env = env,
                    data = pointLabels,
                    shape = longArrayOf(1L, numPts.toLong()),
                    expectedType = expectedType,
                  )
                name.contains("has_mask", ignoreCase = true) ->
                  com.example.ai.runtime.OnnxTensorHelper.createFloatOrFp16Tensor(
                    env = env,
                    data = floatArrayOf(0f),
                    shape = longArrayOf(1L),
                    expectedType = expectedType,
                  )
                name.contains("mask_input", ignoreCase = true) ->
                  com.example.ai.runtime.OnnxTensorHelper.createFloatOrFp16Tensor(
                    env = env,
                    data = FloatArray(256 * 256),
                    shape = longArrayOf(1L, 1L, 256L, 256L),
                    expectedType = expectedType,
                  )
                name.contains("orig", ignoreCase = true) ->
                  com.example.ai.runtime.OnnxTensorHelper.createFloatOrFp16Tensor(
                    env = env,
                    data = floatArrayOf(embedding.origHeight.toFloat(), embedding.origWidth.toFloat()),
                    shape = longArrayOf(2L),
                    expectedType = expectedType,
                  )
                else -> null
              }
            if (t != null) {
              tensors.add(t)
              inputs[name] = t
            }
          }

          session.run(inputs).use { outputs ->
            val masksTensor = outputs[0] as OnnxTensor
            val iouTensor = if (outputs.size() > 1) outputs[1] as? OnnxTensor else null
            val iou =
              if (iouTensor != null) {
                com.example.ai.runtime.OnnxTensorHelper.readTensorAsFloatArray(iouTensor, maxElements = 1)
                  .firstOrNull() ?: 0.85f
              } else {
                0.85f
              }
            val maskShape = masksTensor.info.shape
            val mH = maskShape.getOrNull(maskShape.size - 2)?.toInt() ?: embedding.origHeight
            val mW = maskShape.getOrNull(maskShape.size - 1)?.toInt() ?: embedding.origWidth
            val maskFloats =
              com.example.ai.runtime.OnnxTensorHelper.readTensorAsFloatArray(
                masksTensor,
                maxElements = mW * mH,
              )
            if (maskFloats.isEmpty()) return@withMobileSamDecoderSession null
            val maskBytes = ByteArray(embedding.origWidth * embedding.origHeight)
            val scaleX = mW.toFloat() / max(1, embedding.origWidth)
            val scaleY = mH.toFloat() / max(1, embedding.origHeight)
            for (y in 0 until embedding.origHeight) {
              val sy = (y * scaleY).toInt().coerceIn(0, mH - 1)
              for (x in 0 until embedding.origWidth) {
                val sx = (x * scaleX).toInt().coerceIn(0, mW - 1)
                val mIdx = sy * mW + sx
                maskBytes[y * embedding.origWidth + x] =
                  if (mIdx < maskFloats.size && maskFloats[mIdx] > 0f) 0xFF.toByte() else 0.toByte()
              }
            }
            maskBytes to iou
          }
        } finally {
          tensors.forEach { runCatching { it.close() } }
        }
      }
    } catch (e: Throwable) {
      onLog("SAM", "Decoder error: ${e.localizedMessage}", false)
      null
    }
  }

  private fun countMaskArea(mask: ByteArray): Int {
    var count = 0
    for (b in mask) {
      if ((b.toInt() and 0xFF) > 127) count++
    }
    return count
  }

  private fun maskIoU(a: ByteArray, b: ByteArray): Float {
    var inter = 0
    var union = 0
    for (i in a.indices) {
      val va = (a[i].toInt() and 0xFF) > 127
      val vb = (b[i].toInt() and 0xFF) > 127
      if (va && vb) inter++
      if (va || vb) union++
    }
    return if (union == 0) 0f else inter.toFloat() / union.toFloat()
  }
}
