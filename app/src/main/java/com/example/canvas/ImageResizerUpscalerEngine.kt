package com.example.canvas

import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

data class ResizeUpscaleParams(
  val targetWidth: Int,
  val targetHeight: Int,
  val sharpness: Float = 0.65f,     // 0f..1f luminance unsharp & edge recovery
  val detailClarity: Float = 0.45f, // 0f..1f bilateral pre-denoise + local micro-contrast
)

/**
 * High-precision local image Resizer & Quality-Boosting Upscaler.
 *
 * - Downscaling (< 100%): progressive area-averaged pre-decimation (>2x reductions) followed by
 *   premultiplied 6-tap Lanczos-3 resampling and crisp edge polish.
 * - Upscaling (> 100%) / 100% Quality Boost: edge-preserving bilateral pre-denoise to suppress
 *   compression blocks, iterative progressive Lanczos-3 super-sampling in premultiplied RGBA,
 *   luminance-only multi-scale Unsharp Masking + micro-contrast clarity boost (hue-preserving),
 *   and alpha fringe tightening so transparent PNG cutouts stay razor sharp.
 */
object ImageResizerUpscalerEngine {

  const val MIN_EDGE_PX = 16
  const val MAX_EDGE_PX = 4096

  suspend fun processBitmap(
    source: Bitmap,
    params: ResizeUpscaleParams,
  ): Bitmap =
    withContext(Dispatchers.Default) {
      val dstW = params.targetWidth.coerceIn(MIN_EDGE_PX, MAX_EDGE_PX)
      val dstH = params.targetHeight.coerceIn(MIN_EDGE_PX, MAX_EDGE_PX)
      val srcW = source.width.coerceAtLeast(1)
      val srcH = source.height.coerceAtLeast(1)
      val sharpness = params.sharpness.coerceIn(0f, 1f)
      val clarity = params.detailClarity.coerceIn(0f, 1f)

      val working =
        if (source.config == Bitmap.Config.ARGB_8888) {
          source.copy(Bitmap.Config.ARGB_8888, false)
        } else {
          source.copy(Bitmap.Config.ARGB_8888, false)
        }

      var curW = srcW
      var curH = srcH
      var curPixels = IntArray(curW * curH)
      working.getPixels(curPixels, 0, curW, 0, 0, curW, curH)
      working.recycle()

      val isUpscaleOrSame = dstW >= srcW && dstH >= srcH
      val isDownscale = dstW < srcW || dstH < srcH

      // 1. Bilateral pre-denoise before upscaling/enhancement so noise/JPEG blocks aren't amplified
      if (isUpscaleOrSame && clarity > 0.05f) {
        curPixels = applyEdgePreservingDenoise(curPixels, curW, curH, strength = clarity * 0.65f)
      }

      // 2. Multi-step progressive resampling
      if (isDownscale) {
        // Pre-decimate by 2x steps when shrinking > 2x to prevent moire & aliasing
        while (curW / 2 >= dstW && curH / 2 >= dstH && (curW > dstW * 2 || curH > dstH * 2)) {
          val nextW = max(dstW, curW / 2)
          val nextH = max(dstH, curH / 2)
          curPixels = areaBoxDownsample(curPixels, curW, curH, nextW, nextH)
          curW = nextW
          curH = nextH
        }
        if (curW != dstW || curH != dstH) {
          curPixels = lanczos3ResamplePremultiplied(curPixels, curW, curH, dstW, dstH)
          curW = dstW
          curH = dstH
        }
        // Subtle post-downscale crispness
        if (sharpness > 0.05f) {
          curPixels =
            enhanceLuminanceQuality(
              pixels = curPixels,
              width = curW,
              height = curH,
              sharpness = sharpness * 0.42f,
              clarity = clarity * 0.25f,
              tightenAlpha = true,
            )
        }
      } else {
        // Progressive <= 2.0x super-sampling steps for sharp upscaling
        while (curW < dstW || curH < dstH) {
          val nextW = min(dstW, max(curW + 1, (curW * 1.85f).roundToInt()))
          val nextH = min(dstH, max(curH + 1, (curH * 1.85f).roundToInt()))
          curPixels = lanczos3ResamplePremultiplied(curPixels, curW, curH, nextW, nextH)
          curW = nextW
          curH = nextH

          val intermediateStep = curW < dstW || curH < dstH
          if (intermediateStep && (sharpness > 0.1f || clarity > 0.1f)) {
            curPixels =
              enhanceLuminanceQuality(
                pixels = curPixels,
                width = curW,
                height = curH,
                sharpness = sharpness * 0.45f,
                clarity = clarity * 0.30f,
                tightenAlpha = false,
              )
          }
        }

        // Final full quality, sharpness & micro-contrast pass
        if (sharpness > 0.02f || clarity > 0.02f) {
          curPixels =
            enhanceLuminanceQuality(
              pixels = curPixels,
              width = curW,
              height = curH,
              sharpness = sharpness * 0.95f,
              clarity = clarity * 0.70f,
              tightenAlpha = true,
            )
        }
      }

      val out = Bitmap.createBitmap(curW, curH, Bitmap.Config.ARGB_8888)
      out.setPixels(curPixels, 0, curW, 0, 0, curW, curH)
      out
    }

  private fun lanczosKernel(x: Double): Double {
    val ax = abs(x)
    if (ax < 1e-6) return 1.0
    if (ax >= 3.0) return 0.0
    val px = PI * ax
    return (3.0 * sin(px) * sin(px / 3.0)) / (px * px)
  }

  /**
   * Separable 6-tap Lanczos-3 resampling operating on premultiplied RGBA values so transparent
   * edges never bleed dark or bright background fringes.
   */
  private fun lanczos3ResamplePremultiplied(
    src: IntArray,
    srcW: Int,
    srcH: Int,
    dstW: Int,
    dstH: Int,
  ): IntArray {
    if (srcW == dstW && srcH == dstH) return src.copyOf()

    // Horizontal pass -> Float buffers [dstW * srcH] (premultiplied R, G, B, A)
    val tempR = FloatArray(dstW * srcH)
    val tempG = FloatArray(dstW * srcH)
    val tempB = FloatArray(dstW * srcH)
    val tempA = FloatArray(dstW * srcH)

    val scaleX = srcW.toDouble() / dstW.toDouble()
    val supportX = if (scaleX > 1.0) 3.0 * scaleX else 3.0
    val invScaleX = if (scaleX > 1.0) 1.0 / scaleX else 1.0

    for (x in 0 until dstW) {
      val center = (x + 0.5) * scaleX - 0.5
      val start = max(0, floor(center - supportX).toInt())
      val end = min(srcW - 1, ceil(center + supportX).toInt())
      val taps = end - start + 1
      val weights = FloatArray(taps)
      var sumW = 0.0
      for (k in 0 until taps) {
        val w = lanczosKernel(((start + k) - center) * invScaleX)
        weights[k] = w.toFloat()
        sumW += w
      }
      val norm = if (sumW > 1e-6) (1.0 / sumW).toFloat() else 1f
      for (k in 0 until taps) weights[k] *= norm

      for (y in 0 until srcH) {
        val srcRow = y * srcW
        var rAcc = 0f
        var gAcc = 0f
        var bAcc = 0f
        var aAcc = 0f
        for (k in 0 until taps) {
          val w = weights[k]
          val px = src[srcRow + start + k]
          val a = ((px ushr 24) and 0xFF) / 255f
          val r = ((px ushr 16) and 0xFF) * a
          val g = ((px ushr 8) and 0xFF) * a
          val b = (px and 0xFF) * a
          rAcc += r * w
          gAcc += g * w
          bAcc += b * w
          aAcc += a * w
        }
        val dstIdx = y * dstW + x
        tempR[dstIdx] = rAcc
        tempG[dstIdx] = gAcc
        tempB[dstIdx] = bAcc
        tempA[dstIdx] = aAcc
      }
    }

    // Vertical pass -> packed ARGB IntArray [dstW * dstH]
    val out = IntArray(dstW * dstH)
    val scaleY = srcH.toDouble() / dstH.toDouble()
    val supportY = if (scaleY > 1.0) 3.0 * scaleY else 3.0
    val invScaleY = if (scaleY > 1.0) 1.0 / scaleY else 1.0

    for (y in 0 until dstH) {
      val center = (y + 0.5) * scaleY - 0.5
      val start = max(0, floor(center - supportY).toInt())
      val end = min(srcH - 1, ceil(center + supportY).toInt())
      val taps = end - start + 1
      val weights = FloatArray(taps)
      var sumW = 0.0
      for (k in 0 until taps) {
        val w = lanczosKernel(((start + k) - center) * invScaleY)
        weights[k] = w.toFloat()
        sumW += w
      }
      val norm = if (sumW > 1e-6) (1.0 / sumW).toFloat() else 1f
      for (k in 0 until taps) weights[k] *= norm

      val dstRow = y * dstW
      for (x in 0 until dstW) {
        var rAcc = 0f
        var gAcc = 0f
        var bAcc = 0f
        var aAcc = 0f
        for (k in 0 until taps) {
          val w = weights[k]
          val tIdx = (start + k) * dstW + x
          rAcc += tempR[tIdx] * w
          gAcc += tempG[tIdx] * w
          bAcc += tempB[tIdx] * w
          aAcc += tempA[tIdx] * w
        }
        val aClamped = aAcc.coerceIn(0f, 1f)
        val aInt = (aClamped * 255f + 0.5f).toInt().coerceIn(0, 255)
        if (aInt == 0 || aClamped < 1e-4f) {
          out[dstRow + x] = 0x00000000
        } else {
          val invA = 1f / aClamped
          val rInt = (rAcc * invA + 0.5f).toInt().coerceIn(0, 255)
          val gInt = (gAcc * invA + 0.5f).toInt().coerceIn(0, 255)
          val bInt = (bAcc * invA + 0.5f).toInt().coerceIn(0, 255)
          out[dstRow + x] = (aInt shl 24) or (rInt shl 16) or (gInt shl 8) or bInt
        }
      }
    }

    return out
  }

  private fun areaBoxDownsample(
    src: IntArray,
    srcW: Int,
    srcH: Int,
    dstW: Int,
    dstH: Int,
  ): IntArray {
    val out = IntArray(dstW * dstH)
    val scaleX = srcW.toFloat() / dstW.toFloat()
    val scaleY = srcH.toFloat() / dstH.toFloat()

    for (y in 0 until dstH) {
      val y0 = (y * scaleY).toInt().coerceIn(0, srcH - 1)
      val y1 = max(y0 + 1, ceil(((y + 1) * scaleY).toDouble()).toInt()).coerceIn(1, srcH)
      val dstRow = y * dstW
      for (x in 0 until dstW) {
        val x0 = (x * scaleX).toInt().coerceIn(0, srcW - 1)
        val x1 = max(x0 + 1, ceil(((x + 1) * scaleX).toDouble()).toInt()).coerceIn(1, srcW)

        var rSum = 0f
        var gSum = 0f
        var bSum = 0f
        var aSum = 0f
        var cnt = 0
        for (sy in y0 until y1) {
          val srcRow = sy * srcW
          for (sx in x0 until x1) {
            val px = src[srcRow + sx]
            val a = ((px ushr 24) and 0xFF) / 255f
            rSum += ((px ushr 16) and 0xFF) * a
            gSum += ((px ushr 8) and 0xFF) * a
            bSum += (px and 0xFF) * a
            aSum += a
            cnt++
          }
        }
        val invCnt = 1f / max(1, cnt)
        val avgA = (aSum * invCnt).coerceIn(0f, 1f)
        val aInt = (avgA * 255f + 0.5f).toInt().coerceIn(0, 255)
        if (aInt == 0 || avgA < 1e-4f) {
          out[dstRow + x] = 0x00000000
        } else {
          val invA = 1f / avgA
          val rInt = ((rSum * invCnt) * invA + 0.5f).toInt().coerceIn(0, 255)
          val gInt = ((gSum * invCnt) * invA + 0.5f).toInt().coerceIn(0, 255)
          val bInt = ((bSum * invCnt) * invA + 0.5f).toInt().coerceIn(0, 255)
          out[dstRow + x] = (aInt shl 24) or (rInt shl 16) or (gInt shl 8) or bInt
        }
      }
    }
    return out
  }

  /**
   * 3x3 edge-preserving bilateral denoise to suppress blockiness before upscaling without smearing
   * crisp typography or edges.
   */
  private fun applyEdgePreservingDenoise(
    pixels: IntArray,
    width: Int,
    height: Int,
    strength: Float,
  ): IntArray {
    if (width < 3 || height < 3 || strength <= 0.02f) return pixels
    val out = pixels.copyOf()
    val sigmaColor = 14f + strength * 26f
    val invTwoSigma2 = -1f / (2f * sigmaColor * sigmaColor)

    for (y in 1 until height - 1) {
      val row = y * width
      for (x in 1 until width - 1) {
        val cPx = pixels[row + x]
        val cA = (cPx ushr 24) and 0xFF
        if (cA < 8) continue
        val cR = (cPx ushr 16) and 0xFF
        val cG = (cPx ushr 8) and 0xFF
        val cB = cPx and 0xFF
        val cLuma = 0.299f * cR + 0.587f * cG + 0.114f * cB

        var rAcc = 0f
        var gAcc = 0f
        var bAcc = 0f
        var wAcc = 0f

        for (dy in -1..1) {
          val nRow = (y + dy) * width
          for (dx in -1..1) {
            val nPx = pixels[nRow + x + dx]
            val nA = (nPx ushr 24) and 0xFF
            if (nA < 8) continue
            val nR = (nPx ushr 16) and 0xFF
            val nG = (nPx ushr 8) and 0xFF
            val nB = nPx and 0xFF
            val nLuma = 0.299f * nR + 0.587f * nG + 0.114f * nB
            val diff = nLuma - cLuma
            val spatialW = if (dx == 0 && dy == 0) 1.5f else if (dx == 0 || dy == 0) 1.0f else 0.7f
            val rangeW = exp((diff * diff * invTwoSigma2).toDouble()).toFloat()
            val w = spatialW * rangeW
            rAcc += nR * w
            gAcc += nG * w
            bAcc += nB * w
            wAcc += w
          }
        }

        if (wAcc > 1e-4f) {
          val blend = strength.coerceIn(0f, 0.75f)
          val fR = (cR * (1f - blend) + (rAcc / wAcc) * blend).roundToInt().coerceIn(0, 255)
          val fG = (cG * (1f - blend) + (gAcc / wAcc) * blend).roundToInt().coerceIn(0, 255)
          val fB = (cB * (1f - blend) + (bAcc / wAcc) * blend).roundToInt().coerceIn(0, 255)
          out[row + x] = (cA shl 24) or (fR shl 16) or (fG shl 8) or fB
        }
      }
    }
    return out
  }

  /**
   * Luminance-only multi-scale Unsharp Mask + Local Clarity micro-contrast enhancement.
   * Enhances sharpness and texture definition without shifting hues or creating halos.
   */
  private fun enhanceLuminanceQuality(
    pixels: IntArray,
    width: Int,
    height: Int,
    sharpness: Float,
    clarity: Float,
    tightenAlpha: Boolean,
  ): IntArray {
    val n = width * height
    if (n == 0 || width < 3 || height < 3) return pixels

    val luma = FloatArray(n)
    for (i in 0 until n) {
      val px = pixels[i]
      val r = (px ushr 16) and 0xFF
      val g = (px ushr 8) and 0xFF
      val b = px and 0xFF
      luma[i] = 0.299f * r + 0.587f * g + 0.114f * b
    }

    // Fine Gaussian 3-tap blur (1, 2, 1)/4 for crisp detail sharpening
    val fineBlur = separableBlur1D(luma, width, height, radius = 1)
    // Broad blur for local micro-contrast / clarity
    val broadBlur =
      if (clarity > 0.02f) separableBlur1D(fineBlur, width, height, radius = 2) else fineBlur

    val out = IntArray(n)
    val sharpAmount = sharpness * 1.45f
    val clarityAmount = clarity * 0.42f
    val noiseFloor = 2.5f

    for (i in 0 until n) {
      val px = pixels[i]
      val rawA = (px ushr 24) and 0xFF
      if (rawA == 0) {
        out[i] = 0
        continue
      }

      val yVal = luma[i]
      val highFreq = yVal - fineBlur[i]
      val midFreq = fineBlur[i] - broadBlur[i]

      // Thresholded sharpening prevents amplifying flat-area grain
      val edgeSign = if (highFreq >= 0f) 1f else -1f
      val gatedHigh = max(0f, abs(highFreq) - noiseFloor) * edgeSign
      // Softly clamp overshoot to eliminate ringing halos on high-contrast typography
      val deltaSharp = (gatedHigh * sharpAmount).coerceIn(-36f, 36f)
      val deltaClarity = (midFreq * clarityAmount).coerceIn(-22f, 22f)
      val deltaY = deltaSharp + deltaClarity

      val r = ((px ushr 16) and 0xFF) + deltaY
      val g = ((px ushr 8) and 0xFF) + deltaY
      val b = (px and 0xFF) + deltaY

      val finalA =
        if (tightenAlpha && rawA in 6..249) {
          (((rawA - 128f) * (1f + sharpness * 0.22f)) + 128f).roundToInt().coerceIn(0, 255)
        } else {
          rawA
        }

      out[i] =
        (finalA shl 24) or
          (r.roundToInt().coerceIn(0, 255) shl 16) or
          (g.roundToInt().coerceIn(0, 255) shl 8) or
          b.roundToInt().coerceIn(0, 255)
    }
    return out
  }

  private fun separableBlur1D(
    src: FloatArray,
    width: Int,
    height: Int,
    radius: Int,
  ): FloatArray {
    val tmp = FloatArray(width * height)
    val dst = FloatArray(width * height)

    if (radius == 1) {
      // [1, 2, 1] / 4
      for (y in 0 until height) {
        val row = y * width
        for (x in 0 until width) {
          val xm = max(0, x - 1)
          val xp = min(width - 1, x + 1)
          tmp[row + x] = (src[row + xm] + 2f * src[row + x] + src[row + xp]) * 0.25f
        }
      }
      for (y in 0 until height) {
        val ym = max(0, y - 1) * width
        val y0 = y * width
        val yp = min(height - 1, y + 1) * width
        for (x in 0 until width) {
          dst[y0 + x] = (tmp[ym + x] + 2f * tmp[y0 + x] + tmp[yp + x]) * 0.25f
        }
      }
    } else {
      // [1, 4, 6, 4, 1] / 16
      for (y in 0 until height) {
        val row = y * width
        for (x in 0 until width) {
          val x2m = max(0, x - 2)
          val xm = max(0, x - 1)
          val xp = min(width - 1, x + 1)
          val x2p = min(width - 1, x + 2)
          tmp[row + x] =
            (src[row + x2m] + 4f * src[row + xm] + 6f * src[row + x] + 4f * src[row + xp] + src[row + x2p]) /
              16f
        }
      }
      for (y in 0 until height) {
        val y2m = max(0, y - 2) * width
        val ym = max(0, y - 1) * width
        val y0 = y * width
        val yp = min(height - 1, y + 1) * width
        val y2p = min(height - 1, y + 2) * width
        for (x in 0 until width) {
          dst[y0 + x] =
            (tmp[y2m + x] + 4f * tmp[ym + x] + 6f * tmp[y0 + x] + 4f * tmp[yp + x] + tmp[y2p + x]) /
              16f
        }
      }
    }
    return dst
  }
}
