package com.example.ai.pipeline

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Point
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class OcrMaskResult(
  val maskBytes: ByteArray, // 0 or 255 per pixel (width * height)
  val maskOverlayBitmap: Bitmap, // ARGB_8888 visual text cutout layer
  val detectedStrings: List<String>,
  val regionCount: Int,
)

class OcrTextMaskEngine {

  private val recognizer by lazy {
    TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
  }

  /**
   * Detects text blocks/lines with Google ML Kit and applies local adaptive glyph segmentation +
   * 4px stroke dilation inside each quadrilateral so MI-GAN inpaints actual typography strokes
   * rather than giant bounding boxes.
   */
  suspend fun detectAndCreateGlyphMask(sourceBitmap: Bitmap): OcrMaskResult =
    withContext(Dispatchers.Default) {
      val width = sourceBitmap.width
      val height = sourceBitmap.height
      val inputImage = InputImage.fromBitmap(sourceBitmap, 0)

      val visionText =
        suspendCancellableCoroutine { cont ->
          recognizer
            .process(inputImage)
            .addOnSuccessListener { result -> cont.resume(result) }
            .addOnFailureListener { e -> cont.resumeWithException(e) }
        }

      val rawMask = ByteArray(width * height)
      val pixels = IntArray(width * height)
      sourceBitmap.getPixels(pixels, 0, width, 0, 0, width, height)

      val detectedStrings = mutableListOf<String>()
      var regionCount = 0

      for (block in visionText.textBlocks) {
        for (line in block.lines) {
          val text = line.text.trim()
          if (text.isEmpty()) continue
          detectedStrings.add(text)
          regionCount++

          val quad = line.cornerPoints
          val box = line.boundingBox ?: continue
          val safeRect =
            Rect(
              max(0, box.left - 3),
              max(0, box.top - 3),
              min(width, box.right + 3),
              min(height, box.bottom + 3),
            )
          if (safeRect.width() <= 1 || safeRect.height() <= 1) continue

          refineGlyphPixelsInRegion(
            pixels = pixels,
            width = width,
            height = height,
            rect = safeRect,
            quad = quad,
            outMask = rawMask,
          )
        }
      }

      // 4-pixel morphological dilation to cover anti-aliased glyph fringes
      val dilatedMask = dilateBinaryMask(rawMask, width, height, radius = 4)

      // Build ARGB_8888 text mask layer: extracts original glyph pixels where masked
      val overlayPixels = IntArray(width * height)
      for (i in overlayPixels.indices) {
        overlayPixels[i] =
          if (dilatedMask[i].toInt() and 0xFF > 127) {
            (pixels[i] and 0x00FFFFFF) or (0xFF shl 24)
          } else {
            0x00000000
          }
      }
      val overlayBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
      overlayBitmap.setPixels(overlayPixels, 0, width, 0, 0, width, height)

      OcrMaskResult(
        maskBytes = dilatedMask,
        maskOverlayBitmap = overlayBitmap,
        detectedStrings = detectedStrings,
        regionCount = regionCount,
      )
    }

  private fun refineGlyphPixelsInRegion(
    pixels: IntArray,
    width: Int,
    height: Int,
    rect: Rect,
    quad: Array<Point>?,
    outMask: ByteArray,
  ) {
    // Estimate perimeter background color (average of outer border pixels of the line box)
    var borderR = 0L
    var borderG = 0L
    var borderB = 0L
    var borderCount = 0

    for (x in rect.left until rect.right) {
      val topPx = pixels[rect.top * width + x]
      val botPx = pixels[(rect.bottom - 1) * width + x]
      borderR += Color.red(topPx) + Color.red(botPx)
      borderG += Color.green(topPx) + Color.green(botPx)
      borderB += Color.blue(topPx) + Color.blue(botPx)
      borderCount += 2
    }
    for (y in rect.top until rect.bottom) {
      val leftPx = pixels[y * width + rect.left]
      val rightPx = pixels[y * width + (rect.right - 1)]
      borderR += Color.red(leftPx) + Color.red(rightPx)
      borderG += Color.green(leftPx) + Color.green(rightPx)
      borderB += Color.blue(leftPx) + Color.blue(rightPx)
      borderCount += 2
    }

    if (borderCount == 0) return
    val bgR = (borderR / borderCount).toInt()
    val bgG = (borderG / borderCount).toInt()
    val bgB = (borderB / borderCount).toInt()

    // Compute max color distance inside box to derive adaptive glyph threshold
    var maxDist = 0
    for (y in rect.top until rect.bottom) {
      val rowOffset = y * width
      for (x in rect.left until rect.right) {
        val px = pixels[rowOffset + x]
        val dist =
          abs(Color.red(px) - bgR) + abs(Color.green(px) - bgG) + abs(Color.blue(px) - bgB)
        if (dist > maxDist) maxDist = dist
      }
    }

    // If background is textured/low contrast, still mark core glyph or inner quad safely
    val adaptiveThreshold = max(42, (maxDist * 0.28f).toInt())
    var marked = 0
    val totalArea = rect.width() * rect.height()

    for (y in rect.top until rect.bottom) {
      val rowOffset = y * width
      for (x in rect.left until rect.right) {
        if (quad != null && quad.size == 4 && !isPointInQuad(x, y, quad)) continue
        val px = pixels[rowOffset + x]
        val dist =
          abs(Color.red(px) - bgR) + abs(Color.green(px) - bgG) + abs(Color.blue(px) - bgB)
        if (dist >= adaptiveThreshold) {
          outMask[rowOffset + x] = 0xFF.toByte()
          marked++
        }
      }
    }

    // Fallback: if adaptive glyph separation captured too little (<4%) or >90% (busy gradient),
    // fill the inner 85% of the detected text quad cleanly
    val ratio = marked.toFloat() / max(1, totalArea)
    if (ratio < 0.04f || ratio > 0.90f) {
      val padX = max(1, rect.width() / 10)
      val padY = max(1, rect.height() / 10)
      for (y in (rect.top + padY) until max(rect.top + padY, rect.bottom - padY)) {
        val rowOffset = y * width
        for (x in (rect.left + padX) until max(rect.left + padX, rect.right - padX)) {
          if (quad == null || quad.size != 4 || isPointInQuad(x, y, quad)) {
            outMask[rowOffset + x] = 0xFF.toByte()
          }
        }
      }
    }
  }

  private fun isPointInQuad(px: Int, py: Int, quad: Array<Point>): Boolean {
    var inside = false
    var j = quad.size - 1
    for (i in quad.indices) {
      val xi = quad[i].x
      val yi = quad[i].y
      val xj = quad[j].x
      val yj = quad[j].y
      val intersect =
        ((yi > py) != (yj > py)) &&
          (px < (xj - xi).toFloat() * (py - yi) / ((yj - yi).takeIf { it != 0 } ?: 1) + xi)
      if (intersect) inside = !inside
      j = i
    }
    return inside
  }

  private fun dilateBinaryMask(
    mask: ByteArray,
    width: Int,
    height: Int,
    radius: Int,
  ): ByteArray {
    // Fast separable 2-pass dilation (horizontal then vertical)
    val temp = ByteArray(width * height)
    val out = ByteArray(width * height)

    for (y in 0 until height) {
      val row = y * width
      var count = 0
      for (x in 0 until min(width, radius + 1)) {
        if ((mask[row + x].toInt() and 0xFF) > 127) count++
      }
      for (x in 0 until width) {
        if (count > 0) temp[row + x] = 0xFF.toByte()
        val leftOut = x - radius
        if (leftOut >= 0 && (mask[row + leftOut].toInt() and 0xFF) > 127) count--
        val rightIn = x + radius + 1
        if (rightIn < width && (mask[row + rightIn].toInt() and 0xFF) > 127) count++
      }
    }

    for (x in 0 until width) {
      var count = 0
      for (y in 0 until min(height, radius + 1)) {
        if ((temp[y * width + x].toInt() and 0xFF) > 127) count++
      }
      for (y in 0 until height) {
        if (count > 0) out[y * width + x] = 0xFF.toByte()
        val topOut = y - radius
        if (topOut >= 0 && (temp[topOut * width + x].toInt() and 0xFF) > 127) count--
        val botIn = y + radius + 1
        if (botIn < height && (temp[botIn * width + x].toInt() and 0xFF) > 127) count++
      }
    }
    return out
  }
}
