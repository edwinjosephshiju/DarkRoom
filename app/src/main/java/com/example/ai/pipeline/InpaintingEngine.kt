package com.example.ai.pipeline

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import com.example.ai.model.AiModelId
import com.example.ai.model.ExecutionBackend
import com.example.ai.model.PotencyLevel
import com.example.ai.runtime.ModelManager
import com.example.ai.runtime.OnnxQnnRuntimeProvider
import com.example.ai.runtime.OnnxTensorHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

class InpaintingEngine(
  private val runtimeProvider: OnnxQnnRuntimeProvider,
  private val modelManager: ModelManager,
  private val onLog: (tag: String, message: String, isError: Boolean) -> Unit,
) {

  companion object {
    private const val MIGAN_SIZE = 512
  }

  /**
   * Reconstructs masked regions using MI-GAN 512 on Snapdragon NPU/GPU (via padded 512x512 local
   * crop patching) plus progressive multi-pass structural continuation (1X..6X potency). Falls back
   * cleanly to multi-pass Fast-Marching continuation when MI-GAN isn't downloaded yet.
   */
  suspend fun inpaint(
    sourceBitmap: Bitmap,
    maskBytes: ByteArray,
    potency: PotencyLevel,
    backend: ExecutionBackend,
    strictNoCpuFallback: Boolean,
  ): Bitmap =
    withContext(Dispatchers.Default) {
      val width = sourceBitmap.width
      val height = sourceBitmap.height
      val maskBounds = computeMaskBounds(maskBytes, width, height)
      if (maskBounds.isEmpty) {
        return@withContext sourceBitmap.copy(Bitmap.Config.ARGB_8888, true)
      }

      val resultBitmap = sourceBitmap.copy(Bitmap.Config.ARGB_8888, true)
      val pixels = IntArray(width * height)
      resultBitmap.getPixels(pixels, 0, width, 0, 0, width, height)

      val miganReady = modelManager.isModelReady(AiModelId.MIGAN_512)
      var miganSucceeded = false
      if (miganReady) {
        val resolved = runtimeProvider.resolveEffectiveBackend(backend, strictNoCpuFallback)
        val backendsToTry = listOf(resolved, ExecutionBackend.CPU_LOW_RAM).distinct()
        for (tryBackend in backendsToTry) {
          val attempt =
            runCatching {
              runMiganPatchedInpaint(
                pixels = pixels,
                width = width,
                height = height,
                maskBytes = maskBytes,
                maskBounds = maskBounds,
                potency = potency,
                backend = tryBackend,
                strictNoCpuFallback = strictNoCpuFallback,
              )
            }
          if (attempt.isSuccess) {
            miganSucceeded = true
            break
          } else {
            onLog(
              "INPAINT",
              "MI-GAN on ${tryBackend.shortBadge} failed (${attempt.exceptionOrNull()?.localizedMessage}).",
              false,
            )
          }
        }
      }
      if (!miganSucceeded) {
        onLog(
          "INPAINT",
          "Using ${potency.multiplier}X progressive Telea continuation.",
          false,
        )
        runMultiPassTeleaContinuation(pixels, maskBytes, width, height, passes = potency.multiplier)
      }

      resultBitmap.setPixels(pixels, 0, width, 0, 0, width, height)
      resultBitmap
    }

  private suspend fun runMiganPatchedInpaint(
    pixels: IntArray,
    width: Int,
    height: Int,
    maskBytes: ByteArray,
    maskBounds: Rect,
    potency: PotencyLevel,
    backend: ExecutionBackend,
    strictNoCpuFallback: Boolean,
  ) {
    val modelFile = modelManager.getModelFile(AiModelId.MIGAN_512)
    val startMs = System.currentTimeMillis()

    // Determine square context window(s) centered on the masked region
    val span = max(maskBounds.width(), maskBounds.height())
    val cropSize = min(max(width, height), max(MIGAN_SIZE, (span * 1.45f).toInt()))
    val centerX = maskBounds.centerX()
    val centerY = maskBounds.centerY()
    val cropLeft = (centerX - cropSize / 2).coerceIn(0, max(0, width - cropSize))
    val cropTop = (centerY - cropSize / 2).coerceIn(0, max(0, height - cropSize))
    val cropW = min(cropSize, width - cropLeft)
    val cropH = min(cropSize, height - cropTop)

    // Extract crop RGB + mask into a 512x512 patch
    val patchPixels = IntArray(MIGAN_SIZE * MIGAN_SIZE)
    val patchMask = ByteArray(MIGAN_SIZE * MIGAN_SIZE)
    for (py in 0 until MIGAN_SIZE) {
      val sy = (cropTop + (py * cropH) / MIGAN_SIZE).coerceIn(0, height - 1)
      for (px in 0 until MIGAN_SIZE) {
        val sx = (cropLeft + (px * cropW) / MIGAN_SIZE).coerceIn(0, width - 1)
        val idx = sy * width + sx
        patchPixels[py * MIGAN_SIZE + px] = pixels[idx]
        patchMask[py * MIGAN_SIZE + px] = maskBytes[idx]
      }
    }

    val inpaintedPatch =
      runtimeProvider.withModelSession(
        modelId = AiModelId.MIGAN_512,
        modelFile = modelFile,
        backend = backend,
        enableFp16Precision = true,
        sustainedPass = potency.multiplier >= 4,
        strictNoCpuFallback = strictNoCpuFallback,
      ) { env, session ->
        executeMiganSession(env, session, patchPixels, patchMask)
      }

    // Feather-blend the inpainted 512x512 patch back onto masked pixels in full-res space
    val featherMap = computeSoftEdgeAlpha(maskBytes, width, height, maskBounds, featherPx = 4)
    for (y in maskBounds.top until maskBounds.bottom) {
      val py = (((y - cropTop).toFloat() / max(1, cropH)) * MIGAN_SIZE).toInt().coerceIn(0, MIGAN_SIZE - 1)
      for (x in maskBounds.left until maskBounds.right) {
        val fullIdx = y * width + x
        val alpha = featherMap[fullIdx]
        if (alpha <= 0f) continue
        val px =
          (((x - cropLeft).toFloat() / max(1, cropW)) * MIGAN_SIZE).toInt().coerceIn(0, MIGAN_SIZE - 1)
        val srcPx = pixels[fullIdx]
        val fillPx = inpaintedPatch[py * MIGAN_SIZE + px]
        pixels[fullIdx] = blendArgb(srcPx, fillPx, alpha)
      }
    }

    // Additional progressive boundary polish for 2X..6X potency
    if (potency.multiplier > 1) {
      val boundaryMask = extractBoundaryRing(maskBytes, width, height, maskBounds, ringPx = 3)
      runMultiPassTeleaContinuation(
        pixels = pixels,
        maskBytes = boundaryMask,
        width = width,
        height = height,
        passes = min(3, potency.multiplier / 2),
      )
    }

    val elapsed = System.currentTimeMillis() - startMs
    onLog("NPU", "MI-GAN 512 (${backend.shortBadge}, ${potency.multiplier}X) finished in ${elapsed}ms.", false)
  }

  private fun executeMiganSession(
    env: OrtEnvironment,
    session: OrtSession,
    patchPixels: IntArray,
    patchMask: ByteArray,
  ): IntArray {
    val inputInfos = session.inputInfo
    val tensorsToClose = mutableListOf<OnnxTensor>()
    val inputs = mutableMapOf<String, OnnxTensor>()

    try {
      val planeSize = MIGAN_SIZE * MIGAN_SIZE
      if (inputInfos.size == 1) {
        // Single 4-channel input: [1, 4, 512, 512]
        val entry = inputInfos.entries.first()
        val tensorInfo = entry.value.info as? TensorInfo
        val floatData = FloatArray(4 * planeSize)
        for (i in 0 until planeSize) {
          val m = if ((patchMask[i].toInt() and 0xFF) > 127) 0f else 1f
          val px = patchPixels[i]
          floatData[i] = ((Color.red(px) / 127.5f) - 1f) * m
          floatData[planeSize + i] = ((Color.green(px) / 127.5f) - 1f) * m
          floatData[2 * planeSize + i] = ((Color.blue(px) / 127.5f) - 1f) * m
          floatData[3 * planeSize + i] = m - 0.5f
        }
        val tensor =
          OnnxTensorHelper.createFloatOrFp16Tensor(
            env = env,
            data = floatData,
            shape = longArrayOf(1L, 4L, MIGAN_SIZE.toLong(), MIGAN_SIZE.toLong()),
            expectedType = tensorInfo?.type,
          )
        tensorsToClose.add(tensor)
        inputs[entry.key] = tensor
      } else {
        // Standard 2-input MI-GAN: image + mask
        for ((name, nodeInfo) in inputInfos) {
          val tensorInfo = nodeInfo.info as? TensorInfo
          val shape = tensorInfo?.shape ?: longArrayOf(1L, 3L, 512L, 512L)
          val isMask = name.contains("mask", ignoreCase = true) || (shape.size >= 2 && shape[1] == 1L)
          val isUint8 = tensorInfo?.type == OnnxJavaType.UINT8

          if (isMask) {
            if (isUint8) {
              val byteBuf = ByteBuffer.allocateDirect(planeSize).order(ByteOrder.nativeOrder())
              for (i in 0 until planeSize) {
                byteBuf.put(i, if ((patchMask[i].toInt() and 0xFF) > 127) 0.toByte() else 255.toByte())
              }
              byteBuf.rewind()
              val tensor =
                OnnxTensor.createTensor(
                  env,
                  byteBuf,
                  longArrayOf(1L, 1L, MIGAN_SIZE.toLong(), MIGAN_SIZE.toLong()),
                  OnnxJavaType.UINT8,
                )
              tensorsToClose.add(tensor)
              inputs[name] = tensor
            } else {
              val floatData = FloatArray(planeSize) { i ->
                if ((patchMask[i].toInt() and 0xFF) > 127) 0f else 1f
              }
              val tensor =
                OnnxTensorHelper.createFloatOrFp16Tensor(
                  env = env,
                  data = floatData,
                  shape = longArrayOf(1L, 1L, MIGAN_SIZE.toLong(), MIGAN_SIZE.toLong()),
                  expectedType = tensorInfo?.type,
                )
              tensorsToClose.add(tensor)
              inputs[name] = tensor
            }
          } else {
            if (isUint8) {
              val byteBuf =
                ByteBuffer.allocateDirect(3 * planeSize).order(ByteOrder.nativeOrder())
              for (i in 0 until planeSize) {
                val px = patchPixels[i]
                byteBuf.put(i, Color.red(px).toByte())
                byteBuf.put(planeSize + i, Color.green(px).toByte())
                byteBuf.put(2 * planeSize + i, Color.blue(px).toByte())
              }
              byteBuf.rewind()
              val tensor =
                OnnxTensor.createTensor(
                  env,
                  byteBuf,
                  longArrayOf(1L, 3L, MIGAN_SIZE.toLong(), MIGAN_SIZE.toLong()),
                  OnnxJavaType.UINT8,
                )
              tensorsToClose.add(tensor)
              inputs[name] = tensor
            } else {
              val floatData = FloatArray(3 * planeSize)
              for (i in 0 until planeSize) {
                val px = patchPixels[i]
                floatData[i] = (Color.red(px) / 127.5f) - 1f
                floatData[planeSize + i] = (Color.green(px) / 127.5f) - 1f
                floatData[2 * planeSize + i] = (Color.blue(px) / 127.5f) - 1f
              }
              val tensor =
                OnnxTensorHelper.createFloatOrFp16Tensor(
                  env = env,
                  data = floatData,
                  shape = longArrayOf(1L, 3L, MIGAN_SIZE.toLong(), MIGAN_SIZE.toLong()),
                  expectedType = tensorInfo?.type,
                )
              tensorsToClose.add(tensor)
              inputs[name] = tensor
            }
          }
        }
      }

      session.run(inputs).use { outputs ->
        val outTensor = outputs[0] as OnnxTensor
        val outPixels = IntArray(planeSize)
        val info = outTensor.info
        if (info.type == OnnxJavaType.UINT8) {
          val buf = outTensor.byteBuffer
          for (i in 0 until planeSize) {
            val r = buf.get(i).toInt() and 0xFF
            val g = buf.get(planeSize + i).toInt() and 0xFF
            val b = buf.get(2 * planeSize + i).toInt() and 0xFF
            outPixels[i] = Color.rgb(r, g, b)
          }
        } else {
          val floats = OnnxTensorHelper.readTensorAsFloatArray(outTensor, maxElements = 3 * planeSize)
          if (floats.size < 3 * planeSize) {
            throw IllegalStateException(
              "Unexpected MI-GAN output length ${floats.size} (expected ${3 * planeSize})."
            )
          }
          // Detect whether output is [-1, 1] or [0, 1]
          var hasNegative = false
          for (sample in 0 until min(1000, floats.size)) {
            if (floats[sample] < -0.05f) {
              hasNegative = true
              break
            }
          }
          for (i in 0 until planeSize) {
            val rRaw = floats[i]
            val gRaw = floats[planeSize + i]
            val bRaw = floats[2 * planeSize + i]
            val r =
              (if (hasNegative) ((rRaw + 1f) * 127.5f) else (rRaw * 255f)).toInt().coerceIn(0, 255)
            val g =
              (if (hasNegative) ((gRaw + 1f) * 127.5f) else (gRaw * 255f)).toInt().coerceIn(0, 255)
            val b =
              (if (hasNegative) ((bRaw + 1f) * 127.5f) else (bRaw * 255f)).toInt().coerceIn(0, 255)
            outPixels[i] = Color.rgb(r, g, b)
          }
        }
        return outPixels
      }
    } finally {
      tensorsToClose.forEach { runCatching { it.close() } }
    }
  }

  /**
   * Onion-peel inward Telea-style structural continuation + multi-pass diffusion for crisp
   * background reconstruction when MI-GAN is absent or for 2X..6X progressive boundary refinement.
   */
  private fun runMultiPassTeleaContinuation(
    pixels: IntArray,
    maskBytes: ByteArray,
    width: Int,
    height: Int,
    passes: Int,
  ) {
    val state = ByteArray(width * height)
    val queue = IntArray(width * height)
    var qHead = 0
    var qTail = 0

    val dx = intArrayOf(-1, 1, 0, 0, -1, 1, -1, 1)
    val dy = intArrayOf(0, 0, -1, 1, -1, -1, 1, 1)
    val wts = floatArrayOf(1f, 1f, 1f, 1f, 0.707f, 0.707f, 0.707f, 0.707f)

    // 0 = known pixel, 1 = unknown masked pixel, 2 = queued boundary pixel
    for (y in 0 until height) {
      val row = y * width
      for (x in 0 until width) {
        val idx = row + x
        if ((maskBytes[idx].toInt() and 0xFF) > 127) {
          state[idx] = 1
        }
      }
    }

    for (y in 0 until height) {
      val row = y * width
      for (x in 0 until width) {
        val idx = row + x
        if (state[idx].toInt() != 1) continue
        for (k in 0 until 4) {
          val nx = x + dx[k]
          val ny = y + dy[k]
          if (nx in 0 until width && ny in 0 until height && state[ny * width + nx].toInt() == 0) {
            state[idx] = 2
            queue[qTail++] = idx
            break
          }
        }
      }
    }

    // Inward wavefront propagation
    while (qHead < qTail) {
      val idx = queue[qHead++]
      val x = idx % width
      val y = idx / width

      var sumR = 0f
      var sumG = 0f
      var sumB = 0f
      var sumW = 0f

      for (k in 0 until 8) {
        val nx = x + dx[k]
        val ny = y + dy[k]
        if (nx in 0 until width && ny in 0 until height) {
          val nIdx = ny * width + nx
          if (state[nIdx].toInt() == 0) {
            val px = pixels[nIdx]
            val wt = wts[k]
            sumR += Color.red(px) * wt
            sumG += Color.green(px) * wt
            sumB += Color.blue(px) * wt
            sumW += wt
          } else if (state[nIdx].toInt() == 1) {
            state[nIdx] = 2
            queue[qTail++] = nIdx
          }
        }
      }

      if (sumW > 0f) {
        pixels[idx] =
          Color.rgb(
            (sumR / sumW).toInt().coerceIn(0, 255),
            (sumG / sumW).toInt().coerceIn(0, 255),
            (sumB / sumW).toInt().coerceIn(0, 255),
          )
      }
      state[idx] = 0
    }

    // Progressive multi-pass Laplacian smoothing inside the filled region only
    val extraPasses = max(1, passes) * 3
    val tempPixels = IntArray(qTail)
    repeat(extraPasses) {
      for (qi in 0 until qTail) {
        val idx = queue[qi]
        val x = idx % width
        val y = idx / width
        var r = 0
        var g = 0
        var b = 0
        var cnt = 0
        for (k in 0 until 8) {
          val nx = x + dx[k]
          val ny = y + dy[k]
          if (nx in 0 until width && ny in 0 until height) {
            val px = pixels[ny * width + nx]
            r += Color.red(px)
            g += Color.green(px)
            b += Color.blue(px)
            cnt++
          }
        }
        tempPixels[qi] =
          if (cnt > 0) Color.rgb(r / cnt, g / cnt, b / cnt) else pixels[idx]
      }
      for (qi in 0 until qTail) {
        pixels[queue[qi]] = tempPixels[qi]
      }
    }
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

  private fun computeSoftEdgeAlpha(
    maskBytes: ByteArray,
    width: Int,
    height: Int,
    bounds: Rect,
    featherPx: Int,
  ): FloatArray {
    val alpha = FloatArray(width * height)
    for (y in bounds.top until bounds.bottom) {
      val row = y * width
      for (x in bounds.left until bounds.right) {
        if ((maskBytes[row + x].toInt() and 0xFF) > 127) {
          var isEdge = false
          for (dy in -featherPx..featherPx) {
            val ny = (y + dy).coerceIn(0, height - 1)
            for (dx in -featherPx..featherPx) {
              val nx = (x + dx).coerceIn(0, width - 1)
              if ((maskBytes[ny * width + nx].toInt() and 0xFF) <= 127) {
                isEdge = true
                break
              }
            }
            if (isEdge) break
          }
          alpha[row + x] = if (isEdge) 0.72f else 1.0f
        }
      }
    }
    return alpha
  }

  private fun extractBoundaryRing(
    maskBytes: ByteArray,
    width: Int,
    height: Int,
    bounds: Rect,
    ringPx: Int,
  ): ByteArray {
    val ring = ByteArray(width * height)
    for (y in bounds.top until bounds.bottom) {
      val row = y * width
      for (x in bounds.left until bounds.right) {
        if ((maskBytes[row + x].toInt() and 0xFF) <= 127) continue
        var nearOutside = false
        for (dy in -ringPx..ringPx) {
          val ny = (y + dy).coerceIn(0, height - 1)
          for (dx in -ringPx..ringPx) {
            val nx = (x + dx).coerceIn(0, width - 1)
            if ((maskBytes[ny * width + nx].toInt() and 0xFF) <= 127) {
              nearOutside = true
              break
            }
          }
          if (nearOutside) break
        }
        if (nearOutside) ring[row + x] = 0xFF.toByte()
      }
    }
    return ring
  }

  private fun blendArgb(bg: Int, fg: Int, alpha: Float): Int {
    val inv = 1f - alpha
    val r = (Color.red(bg) * inv + Color.red(fg) * alpha).toInt().coerceIn(0, 255)
    val g = (Color.green(bg) * inv + Color.green(fg) * alpha).toInt().coerceIn(0, 255)
    val b = (Color.blue(bg) * inv + Color.blue(fg) * alpha).toInt().coerceIn(0, 255)
    return Color.argb(Color.alpha(bg), r, g, b)
  }
}
