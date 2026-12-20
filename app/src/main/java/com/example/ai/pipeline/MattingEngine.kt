package com.example.ai.pipeline

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.graphics.Bitmap
import android.graphics.Color
import com.example.ai.model.AiModelId
import com.example.ai.model.ExecutionBackend
import com.example.ai.model.PotencyLevel
import com.example.ai.runtime.ModelManager
import com.example.ai.runtime.OnnxQnnRuntimeProvider
import com.example.ai.runtime.OnnxTensorHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class MattingResult(
  val cutoutBitmap: Bitmap,
  val alphaMask: ByteArray,
  val usedNpuModel: String,
)

class MattingEngine(
  private val runtimeProvider: OnnxQnnRuntimeProvider,
  private val modelManager: ModelManager,
  private val onLog: (tag: String, message: String, isError: Boolean) -> Unit,
) {

  suspend fun extractForegroundSubject(
    sourceBitmap: Bitmap,
    preferredModel: AiModelId,
    potency: PotencyLevel,
    backend: ExecutionBackend,
    strictNoCpuFallback: Boolean,
  ): MattingResult =
    withContext(Dispatchers.Default) {
      val width = sourceBitmap.width
      val height = sourceBitmap.height

      val modelToRun =
        when {
          modelManager.isModelReady(preferredModel) -> preferredModel
          modelManager.isModelReady(AiModelId.RMBG_1_4) -> AiModelId.RMBG_1_4
          modelManager.isModelReady(AiModelId.U2NETP) -> AiModelId.U2NETP
          else -> null
        }

      var alphaMask: ByteArray? = null
      var modelUsedLabel = "Fast Saliency Fallback"

      if (modelToRun != null) {
        val file = modelManager.getModelFile(modelToRun)
        val resolved = runtimeProvider.resolveEffectiveBackend(backend, strictNoCpuFallback)
        val backendsToTry = listOf(resolved, ExecutionBackend.CPU_LOW_RAM).distinct()

        for (tryBackend in backendsToTry) {
          val startMs = System.currentTimeMillis()
          val attempt =
            runCatching {
              runtimeProvider.withModelSession(
                modelId = modelToRun,
                modelFile = file,
                backend = tryBackend,
                enableFp16Precision = true,
                sustainedPass = potency.multiplier >= 4,
                strictNoCpuFallback = strictNoCpuFallback,
              ) { env, session ->
                runMattingInference(env, session, sourceBitmap, modelToRun)
              }
            }
          if (attempt.isSuccess) {
            alphaMask = attempt.getOrThrow()
            modelUsedLabel = modelToRun.displayName
            val elapsed = System.currentTimeMillis() - startMs
            onLog(
              "NPU",
              "${modelToRun.displayName} (${tryBackend.shortBadge}) finished in ${elapsed}ms.",
              false,
            )
            break
          } else {
            onLog(
              "MATTE",
              "${modelToRun.displayName} on ${tryBackend.shortBadge} failed (${attempt.exceptionOrNull()?.localizedMessage}).",
              false,
            )
          }
        }
      } else {
        onLog(
          "MATTE",
          "No matting ONNX installed; using border saliency estimator (download RMBG-1.4 in Engine).",
          false,
        )
      }

      val finalRawAlpha = alphaMask ?: estimateBorderSaliencyMask(sourceBitmap)
      val refinedAlpha =
        if (potency.multiplier >= 2) refineAlphaEdges(finalRawAlpha, width, height) else finalRawAlpha

      val srcPixels = IntArray(width * height)
      sourceBitmap.getPixels(srcPixels, 0, width, 0, 0, width, height)

      val outPixels = IntArray(width * height)
      for (i in outPixels.indices) {
        val a = refinedAlpha[i].toInt() and 0xFF
        outPixels[i] =
          if (a <= 4) {
            0x00000000
          } else {
            val px = srcPixels[i]
            val origA = Color.alpha(px)
            val finalA = (a * origA) / 255
            (finalA shl 24) or (px and 0x00FFFFFF)
          }
      }

      val cutoutBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
      cutoutBitmap.setPixels(outPixels, 0, width, 0, 0, width, height)

      MattingResult(
        cutoutBitmap = cutoutBitmap,
        alphaMask = refinedAlpha,
        usedNpuModel = modelUsedLabel,
      )
    }

  private fun runMattingInference(
    env: OrtEnvironment,
    session: OrtSession,
    sourceBitmap: Bitmap,
    modelId: AiModelId,
  ): ByteArray {
    val inputEntry = session.inputInfo.entries.first()
    val tensorInfo = inputEntry.value.info as? TensorInfo
    val shape = tensorInfo?.shape ?: longArrayOf(1L, 3L, 1024L, 1024L)
    val targetH =
      (shape.getOrNull(2)?.toInt()?.takeIf { it > 0 })
        ?: if (modelId == AiModelId.U2NETP) 320 else 1024
    val targetW =
      (shape.getOrNull(3)?.toInt()?.takeIf { it > 0 })
        ?: if (modelId == AiModelId.U2NETP) 320 else 1024

    val resized = Bitmap.createScaledBitmap(sourceBitmap, targetW, targetH, true)
    val planeSize = targetW * targetH
    val resizedPixels = IntArray(planeSize)
    resized.getPixels(resizedPixels, 0, targetW, 0, 0, targetW, targetH)
    if (resized !== sourceBitmap) resized.recycle()

    val floatArray = FloatArray(3 * planeSize)
    if (modelId == AiModelId.RMBG_1_4) {
      for (i in 0 until planeSize) {
        val px = resizedPixels[i]
        floatArray[i] = (Color.red(px) / 255f) - 0.5f
        floatArray[planeSize + i] = (Color.green(px) / 255f) - 0.5f
        floatArray[2 * planeSize + i] = (Color.blue(px) / 255f) - 0.5f
      }
    } else {
      for (i in 0 until planeSize) {
        val px = resizedPixels[i]
        floatArray[i] = ((Color.red(px) / 255f) - 0.485f) / 0.229f
        floatArray[planeSize + i] = ((Color.green(px) / 255f) - 0.456f) / 0.224f
        floatArray[2 * planeSize + i] = ((Color.blue(px) / 255f) - 0.406f) / 0.225f
      }
    }

    val inputTensor =
      OnnxTensorHelper.createFloatOrFp16Tensor(
        env = env,
        data = floatArray,
        shape = longArrayOf(1L, 3L, targetH.toLong(), targetW.toLong()),
        expectedType = tensorInfo?.type,
      )

    try {
      session.run(mapOf(inputEntry.key to inputTensor)).use { outputs ->
        val outTensor = outputs[0] as OnnxTensor
        val outFloats = OnnxTensorHelper.readTensorAsFloatArray(outTensor, maxElements = planeSize)
        if (outFloats.isEmpty()) {
          throw IllegalStateException("Matting model returned an empty output tensor.")
        }
        var minVal = Float.MAX_VALUE
        var maxVal = -Float.MAX_VALUE
        for (v in outFloats) {
          if (v < minVal) minVal = v
          if (v > maxVal) maxVal = v
        }
        val denom = (maxVal - minVal).takeIf { it > 1e-5f } ?: 1f

        val smallMask = ByteArray(planeSize)
        for (i in 0 until min(planeSize, outFloats.size)) {
          val norm = ((outFloats[i] - minVal) / denom).coerceIn(0f, 1f)
          smallMask[i] = (norm * 255f).toInt().toByte()
        }
        return resizeMaskBilinear(
          smallMask,
          targetW,
          targetH,
          sourceBitmap.width,
          sourceBitmap.height,
        )
      }
    } finally {
      runCatching { inputTensor.close() }
    }
  }

  private fun resizeMaskBilinear(
    src: ByteArray,
    srcW: Int,
    srcH: Int,
    dstW: Int,
    dstH: Int,
  ): ByteArray {
    if (srcW == dstW && srcH == dstH) return src
    val out = ByteArray(dstW * dstH)
    val scaleX = (srcW - 1).toFloat() / max(1, dstW - 1)
    val scaleY = (srcH - 1).toFloat() / max(1, dstH - 1)
    for (y in 0 until dstH) {
      val fy = y * scaleY
      val y0 = fy.toInt().coerceIn(0, srcH - 1)
      val y1 = min(srcH - 1, y0 + 1)
      val dy = fy - y0
      for (x in 0 until dstW) {
        val fx = x * scaleX
        val x0 = fx.toInt().coerceIn(0, srcW - 1)
        val x1 = min(srcW - 1, x0 + 1)
        val dx = fx - x0
        val v00 = src[y0 * srcW + x0].toInt() and 0xFF
        val v10 = src[y0 * srcW + x1].toInt() and 0xFF
        val v01 = src[y1 * srcW + x0].toInt() and 0xFF
        val v11 = src[y1 * srcW + x1].toInt() and 0xFF
        val top = v00 + (v10 - v00) * dx
        val bot = v01 + (v11 - v01) * dx
        out[y * dstW + x] = (top + (bot - top) * dy).toInt().coerceIn(0, 255).toByte()
      }
    }
    return out
  }

  private fun refineAlphaEdges(alpha: ByteArray, width: Int, height: Int): ByteArray {
    val out = ByteArray(width * height)
    for (y in 0 until height) {
      val row = y * width
      for (x in 0 until width) {
        val center = alpha[row + x].toInt() and 0xFF
        if (center > 245 || center < 10) {
          out[row + x] = center.toByte()
          continue
        }
        var sum = 0
        var cnt = 0
        for (dy in -1..1) {
          val ny = (y + dy).coerceIn(0, height - 1)
          for (dx in -1..1) {
            val nx = (x + dx).coerceIn(0, width - 1)
            sum += alpha[ny * width + nx].toInt() and 0xFF
            cnt++
          }
        }
        val avg = sum / cnt
        val sharpened = (((avg - 128) * 1.18f) + 128f).toInt().coerceIn(0, 255)
        out[row + x] = sharpened.toByte()
      }
    }
    return out
  }

  private fun estimateBorderSaliencyMask(bitmap: Bitmap): ByteArray {
    val w = bitmap.width
    val h = bitmap.height
    val pixels = IntArray(w * h)
    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

    var rSum = 0L
    var gSum = 0L
    var bSum = 0L
    var cnt = 0
    for (x in 0 until w) {
      val pTop = pixels[x]
      val pBot = pixels[(h - 1) * w + x]
      rSum += Color.red(pTop) + Color.red(pBot)
      gSum += Color.green(pTop) + Color.green(pBot)
      bSum += Color.blue(pTop) + Color.blue(pBot)
      cnt += 2
    }
    val bgR = (rSum / max(1, cnt)).toInt()
    val bgG = (gSum / max(1, cnt)).toInt()
    val bgB = (bSum / max(1, cnt)).toInt()

    val mask = ByteArray(w * h)
    for (i in pixels.indices) {
      val px = pixels[i]
      val dist = abs(Color.red(px) - bgR) + abs(Color.green(px) - bgG) + abs(Color.blue(px) - bgB)
      val alpha = (((dist - 36f) / 64f) * 255f).toInt().coerceIn(0, 255)
      mask[i] = alpha.toByte()
    }
    return mask
  }
}
