package com.example.export

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.example.ai.model.LayerItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream

class PsdExporter(private val context: Context) {

  /**
   * Pure Kotlin binary Adobe Photoshop (.psd) writer implementing Version 1, 8-bit RGBA, PackBits
   * RLE compression, Layer & Mask Information records, and merged composite preview. Compatible
   * with Adobe Photoshop, Photopea, GIMP, and Affinity Photo.
   */
  suspend fun exportPsdFromLayerItems(layers: List<LayerItem>, outFile: File): File =
    withContext(Dispatchers.IO) {
      if (layers.isEmpty()) throw IllegalArgumentException("No layers to export.")

      val width = layers.maxOf { it.width }.coerceAtLeast(1)
      val height = layers.maxOf { it.height }.coerceAtLeast(1)

      val loadedLayers =
        layers.mapNotNull { item ->
          val opts =
            BitmapFactory.Options().apply {
              inPreferredConfig = Bitmap.Config.ARGB_8888
              inMutable = false
            }
          val raw = BitmapFactory.decodeFile(item.filePath, opts) ?: return@mapNotNull null
          val normalized =
            if (raw.width == width && raw.height == height) {
              raw
            } else {
              Bitmap.createScaledBitmap(raw, width, height, true).also { raw.recycle() }
            }
          item to normalized
        }

      if (loadedLayers.isEmpty()) {
        throw IllegalStateException("Unable to decode layer bitmaps for PSD export.")
      }

      try {
        DataOutputStream(BufferedOutputStream(FileOutputStream(outFile), 65536)).use { dos ->
          // 1. File Header Section (26 bytes)
          dos.writeBytes("8BPS")
          dos.writeShort(1) // Version 1
          dos.write(ByteArray(6)) // Reserved 6 zero bytes
          dos.writeShort(4) // 4 channels: R, G, B, A
          dos.writeInt(height)
          dos.writeInt(width)
          dos.writeShort(8) // 8 bits per channel
          dos.writeShort(3) // Color Mode: RGB

          // 2. Color Mode Data Section (empty for RGB)
          dos.writeInt(0)

          // 3. Image Resources Section (empty)
          dos.writeInt(0)

          // 4. Layer and Mask Information Section
          val layerInfoBytes = buildLayerInfoBytes(loadedLayers, width, height)
          // Total section length = 4 bytes (layerInfo length field) + layerInfoBytes + 4 bytes (global mask length = 0)
          dos.writeInt(4 + layerInfoBytes.size + 4)
          dos.writeInt(layerInfoBytes.size)
          dos.write(layerInfoBytes)
          dos.writeInt(0) // Global layer mask info length = 0

          // 5. Merged Composite Image Data (PackBits RLE)
          val composite = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
          val compCanvas = Canvas(composite)
          val paint = Paint(Paint.ANTI_ALIAS_FLAG)
          for ((item, bmp) in loadedLayers) {
            if (!item.visible || item.opacity <= 0.01f) continue
            paint.alpha = (item.opacity * 255f).toInt().coerceIn(0, 255)
            compCanvas.drawBitmap(bmp, 0f, 0f, paint)
          }

          val compPixels = IntArray(width * height)
          composite.getPixels(compPixels, 0, width, 0, 0, width, height)
          composite.recycle()

          // Compression method 1 = RLE
          dos.writeShort(1)
          // Write RLE byte counts for all 4 channels * height rows first
          val rleChannels = encodeRgbaChannelsRle(compPixels, width, height, channels = intArrayOf(0, 1, 2, -1))
          for (ch in rleChannels) {
            for (rowLen in ch.rowByteCounts) {
              dos.writeShort(rowLen)
            }
          }
          for (ch in rleChannels) {
            dos.write(ch.compressedData)
          }
          dos.flush()
        }
      } finally {
        loadedLayers.forEach { (_, bmp) -> runCatching { bmp.recycle() } }
      }

      outFile
    }

  fun savePsdToDownloads(psdFile: File, displayName: String = "DarkRoom_${System.currentTimeMillis()}.psd"): Uri? {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val values =
        ContentValues().apply {
          put(MediaStore.Downloads.DISPLAY_NAME, displayName)
          put(MediaStore.Downloads.MIME_TYPE, "image/vnd.adobe.photoshop")
          put(
            MediaStore.Downloads.RELATIVE_PATH,
            "${Environment.DIRECTORY_DOWNLOADS}/DarkRoom Outputs",
          )
        }
      val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
      if (uri != null) {
        context.contentResolver.openOutputStream(uri)?.use { out ->
          psdFile.inputStream().use { input -> input.copyTo(out) }
        }
      }
      uri
    } else {
      getShareUri(psdFile)
    }
  }

  fun savePngToPictures(pngFile: File, displayName: String): Uri? {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val values =
        ContentValues().apply {
          put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
          put(MediaStore.Images.Media.MIME_TYPE, "image/png")
          put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/DarkRoom")
        }
      val uri =
        context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
      if (uri != null) {
        context.contentResolver.openOutputStream(uri)?.use { out ->
          pngFile.inputStream().use { input -> input.copyTo(out) }
        }
      }
      uri
    } else {
      getShareUri(pngFile)
    }
  }

  fun getShareUri(file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

  private data class RleChannelData(
    val channelId: Int,
    val rowByteCounts: IntArray,
    val compressedData: ByteArray,
  )

  private fun buildLayerInfoBytes(
    layers: List<Pair<LayerItem, Bitmap>>,
    width: Int,
    height: Int,
  ): ByteArray {
    val baos = ByteArrayOutputStream(16384)
    val dos = DataOutputStream(baos)

    // Negative count tells Photoshop the first alpha channel is composite transparency
    dos.writeShort(-layers.size)

    val allLayerChannels = ArrayList<List<RleChannelData>>(layers.size)
    val pixels = IntArray(width * height)

    // 1. Layer Records
    for ((item, bmp) in layers) {
      bmp.getPixels(pixels, 0, width, 0, 0, width, height)
      // Layer channel order: -1 (Alpha), 0 (R), 1 (G), 2 (B)
      val rleList = encodeRgbaChannelsRle(pixels, width, height, channels = intArrayOf(-1, 0, 1, 2))
      allLayerChannels.add(rleList)

      // Bounding rect (top, left, bottom, right)
      dos.writeInt(0)
      dos.writeInt(0)
      dos.writeInt(height)
      dos.writeInt(width)

      // Number of channels
      dos.writeShort(4)
      for (ch in rleList) {
        dos.writeShort(ch.channelId)
        // Length = 2 (compression flag) + 2 * height (row byte counts) + compressed bytes
        val totalChannelBytes = 2 + (height * 2) + ch.compressedData.size
        dos.writeInt(totalChannelBytes)
      }

      // Blend mode signature & key
      dos.writeBytes("8BIM")
      dos.writeBytes("norm")
      dos.writeByte((item.opacity * 255f).toInt().coerceIn(0, 255))
      dos.writeByte(0) // Clipping: base
      dos.writeByte(if (item.visible) 0 else 2) // Flags: bit 1 = invisible
      dos.writeByte(0) // Filler

      // Extra Data Field
      val pascalName = buildPaddedPascalString(item.name.take(64))
      val extraLen = 4 + 4 + pascalName.size // mask len (4) + blending ranges len (4) + name
      dos.writeInt(extraLen)
      dos.writeInt(0) // Layer mask data length = 0
      dos.writeInt(0) // Layer blending ranges length = 0
      dos.write(pascalName)
    }

    // 2. Channel Image Data for every layer
    for (rleList in allLayerChannels) {
      for (ch in rleList) {
        dos.writeShort(1) // Compression: PackBits RLE
        for (rowLen in ch.rowByteCounts) {
          dos.writeShort(rowLen)
        }
        dos.write(ch.compressedData)
      }
    }

    dos.flush()
    // Layer Info section must be padded to even length
    val raw = baos.toByteArray()
    return if (raw.size % 2 != 0) raw + byteArrayOf(0) else raw
  }

  private fun buildPaddedPascalString(text: String): ByteArray {
    val ascii = text.toByteArray(Charsets.US_ASCII).take(255).toByteArray()
    val totalRaw = 1 + ascii.size
    val paddedLen = ((totalRaw + 3) / 4) * 4
    val out = ByteArray(paddedLen)
    out[0] = ascii.size.toByte()
    System.arraycopy(ascii, 0, out, 1, ascii.size)
    return out
  }

  private fun encodeRgbaChannelsRle(
    pixels: IntArray,
    width: Int,
    height: Int,
    channels: IntArray,
  ): List<RleChannelData> {
    val rowBuf = ByteArray(width)
    return channels.map { chId ->
      val rowCounts = IntArray(height)
      val out = ByteArrayOutputStream(width * height / 2)
      for (y in 0 until height) {
        val rowOffset = y * width
        for (x in 0 until width) {
          val px = pixels[rowOffset + x]
          val v =
            when (chId) {
              0 -> Color.red(px)
              1 -> Color.green(px)
              2 -> Color.blue(px)
              else -> Color.alpha(px)
            }
          rowBuf[x] = v.toByte()
        }
        val rleRow = packBitsCompress(rowBuf)
        rowCounts[y] = rleRow.size
        out.write(rleRow)
      }
      RleChannelData(chId, rowCounts, out.toByteArray())
    }
  }

  private fun packBitsCompress(input: ByteArray): ByteArray {
    val out = ByteArrayOutputStream(input.size + 16)
    var i = 0
    val n = input.size
    while (i < n) {
      // Check run of identical bytes (min length 3)
      var runLen = 1
      while (i + runLen < n && runLen < 128 && input[i + runLen] == input[i]) {
        runLen++
      }
      if (runLen >= 3) {
        out.write(257 - runLen) // -(runLen - 1) as unsigned byte
        out.write(input[i].toInt() and 0xFF)
        i += runLen
      } else {
        val litStart = i
        var litLen = 0
        while (i < n && litLen < 128) {
          // Stop literal run if a 3+ byte repeat begins here
          if (i + 2 < n && input[i] == input[i + 1] && input[i] == input[i + 2]) {
            break
          }
          litLen++
          i++
        }
        if (litLen > 0) {
          out.write(litLen - 1)
          out.write(input, litStart, litLen)
        }
      }
    }
    return out.toByteArray()
  }
}
