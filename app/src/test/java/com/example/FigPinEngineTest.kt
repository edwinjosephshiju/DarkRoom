package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import androidx.test.core.app.ApplicationProvider
import com.example.ai.model.LayerItem
import com.example.ai.model.LayerRole
import com.example.canvas.DiskUndoManager
import com.example.canvas.ImageResizerUpscalerEngine
import com.example.canvas.ResizeUpscaleParams
import com.example.export.PsdExporter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FigPinEngineTest {

  @Test
  fun psdExporter_writesValidBinary8BpsMultiLayerPsd() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val workDir = File(context.cacheDir, "psd_test").apply { mkdirs() }

    val bgFile = File(workDir, "bg.png")
    val subjFile = File(workDir, "subj.png")
    val bgBmp = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
    val subjBmp =
      Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.TRANSPARENT)
        setPixel(10, 10, Color.RED)
      }
    FileOutputStream(bgFile).use { bgBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    FileOutputStream(subjFile).use { subjBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

    val layers =
      listOf(
        LayerItem("l1", "Background", LayerRole.BACKGROUND_INPAINTED, bgFile.absolutePath, 32, 24),
        LayerItem("l2", "Subject", LayerRole.SUBJECT_CUTOUT, subjFile.absolutePath, 32, 24),
      )

    val outPsd = File(workDir, "out.psd")
    PsdExporter(context).exportPsdFromLayerItems(layers, outPsd)

    assertTrue(outPsd.exists())
    assertTrue(outPsd.length() > 100L)

    DataInputStream(FileInputStream(outPsd)).use { dis ->
      val sig = ByteArray(4)
      dis.readFully(sig)
      assertEquals("8BPS", String(sig, Charsets.US_ASCII))
      assertEquals(1, dis.readShort().toInt())
      dis.skipBytes(6)
      assertEquals(4, dis.readShort().toInt()) // RGBA
      assertEquals(24, dis.readInt()) // height
      assertEquals(32, dis.readInt()) // width
      assertEquals(8, dis.readShort().toInt()) // depth
      assertEquals(3, dis.readShort().toInt()) // RGB mode
    }
  }

  @Test
  fun diskUndoManager_restoresDirtyRectPixelsOnUndoAndRedo() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val workDir = File(context.cacheDir, "undo_test").apply { mkdirs() }
    val layerFile = File(workDir, "layer.png")

    val before = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
    val after =
      before.copy(Bitmap.Config.ARGB_8888, true).apply {
        setPixel(5, 5, Color.TRANSPARENT)
      }
    FileOutputStream(layerFile).use { after.compress(Bitmap.CompressFormat.PNG, 100, it) }

    val layer = LayerItem("l_undo", "Editable", LayerRole.CUSTOM_LAYER, layerFile.absolutePath, 20, 20)
    val undoMgr = DiskUndoManager(context)
    undoMgr.recordPatch(layer.id, Rect(4, 4, 7, 7), before, after, "Erase")

    assertTrue(undoMgr.canUndo)
    assertFalse(undoMgr.canRedo)

    val undone = undoMgr.undo(listOf(layer))
    assertNotNull(undone)
    val restoredBmp = BitmapFactory.decodeFile(layerFile.absolutePath)
    assertEquals(Color.GREEN, restoredBmp.getPixel(5, 5))
    assertTrue(undoMgr.canRedo)

    val redone = undoMgr.redo(listOf(layer))
    assertNotNull(redone)
    val redoneBmp = BitmapFactory.decodeFile(layerFile.absolutePath)
    assertEquals(Color.TRANSPARENT, redoneBmp.getPixel(5, 5))
  }

  @Test
  fun autoLayerizer_extractConnectedContourObjects_handlesForegroundBlobWithoutBoundsError() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val runtimeProvider = com.example.ai.runtime.OnnxQnnRuntimeProvider(context)
    val modelManager = com.example.ai.runtime.ModelManager(context, runtimeProvider) { _, _, _ -> }
    val engine =
      com.example.ai.pipeline.AutoLayerizerEngine(
        context = context,
        runtimeProvider = runtimeProvider,
        ocrEngine = com.example.ai.pipeline.OcrTextMaskEngine(),
        inpaintingEngine =
          com.example.ai.pipeline.InpaintingEngine(runtimeProvider, modelManager) { _, _, _ -> },
        mattingEngine =
          com.example.ai.pipeline.MattingEngine(runtimeProvider, modelManager) { _, _, _ -> },
        mobileSamEngine =
          com.example.ai.pipeline.MobileSamEngine(runtimeProvider, modelManager) { _, _, _ -> },
        psdExporter = PsdExporter(context),
      ) { _, _, _ -> }

    // 100x100 bitmap where bottom-right 60x60 blob has pixel indices > blob area (3600)
    val w = 100
    val h = 100
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
    val alpha = ByteArray(w * h)
    for (y in 40 until 100) {
      for (x in 40 until 100) {
        alpha[y * w + x] = 0xFF.toByte()
      }
    }

    val objects = engine.extractConnectedContourObjects(bmp, alpha)
    assertEquals(1, objects.size)
    assertEquals(Color.WHITE, objects[0].bitmap.getPixel(75, 75))
    assertEquals(Color.TRANSPARENT, objects[0].bitmap.getPixel(10, 10))
  }

  @Test
  fun runtimeProvider_resolvesToCpuSafelyWhenQnnHardwareAbsent() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val runtimeProvider = com.example.ai.runtime.OnnxQnnRuntimeProvider(context)
    assertFalse(runtimeProvider.isQnnNpuSupported())
    assertEquals(
      com.example.ai.model.ExecutionBackend.CPU_LOW_RAM,
      runtimeProvider.resolveEffectiveBackend(
        com.example.ai.model.ExecutionBackend.QNN_NPU,
        strictNoCpuFallback = false,
      ),
    )
    assertEquals(
      com.example.ai.model.ExecutionBackend.CPU_LOW_RAM,
      runtimeProvider.resolveEffectiveBackend(
        com.example.ai.model.ExecutionBackend.QNN_NPU,
        strictNoCpuFallback = true,
      ),
    )
  }

  @Test
  fun imageResizerUpscaler_downscalesByPercentageAndPreservesTransparency() = runBlocking {
    val src = Bitmap.createBitmap(100, 80, Bitmap.Config.ARGB_8888)
    for (y in 0 until 80) {
      for (x in 0 until 100) {
        src.setPixel(x, y, if (x < 50) Color.TRANSPARENT else Color.rgb(30, 120, 220))
      }
    }

    val downscaled =
      ImageResizerUpscalerEngine.processBitmap(
        src,
        ResizeUpscaleParams(targetWidth = 50, targetHeight = 40, sharpness = 0.5f, detailClarity = 0.3f),
      )

    assertEquals(50, downscaled.width)
    assertEquals(40, downscaled.height)
    assertEquals(0, Color.alpha(downscaled.getPixel(10, 20)))
    assertEquals(255, Color.alpha(downscaled.getPixel(40, 20)))
    assertTrue(Color.blue(downscaled.getPixel(40, 20)) > 200)
  }

  @Test
  fun imageResizerUpscaler_upscalesAndBoostsEdgeSharpness() = runBlocking {
    val src = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888)
    for (y in 0 until 40) {
      for (x in 0 until 40) {
        val v = if (x < 20) 90 else 160
        src.setPixel(x, y, Color.rgb(v, v, v))
      }
    }

    val softUpscaled =
      ImageResizerUpscalerEngine.processBitmap(
        src,
        ResizeUpscaleParams(targetWidth = 80, targetHeight = 80, sharpness = 0f, detailClarity = 0f),
      )
    val sharpUpscaled =
      ImageResizerUpscalerEngine.processBitmap(
        src,
        ResizeUpscaleParams(targetWidth = 80, targetHeight = 80, sharpness = 0.9f, detailClarity = 0.7f),
      )

    assertEquals(80, sharpUpscaled.width)
    assertEquals(80, sharpUpscaled.height)

    // Measure local step contrast just across the x = 40 edge
    val softStepDiff =
      Color.red(softUpscaled.getPixel(41, 40)) - Color.red(softUpscaled.getPixel(38, 40))
    val sharpStepDiff =
      Color.red(sharpUpscaled.getPixel(41, 40)) - Color.red(sharpUpscaled.getPixel(38, 40))
    assertTrue(
      "Expected sharpened upscale contrast ($sharpStepDiff) > unsharpened ($softStepDiff)",
      sharpStepDiff > softStepDiff,
    )
  }

  @Test
  fun diskUndoManager_restoresDimensionsAndLayersOnResizeUndoAndRedo() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val undoMgr = DiskUndoManager(context)
    val workDir = File(context.cacheDir, "resize_undo_test").apply { mkdirs() }
    val beforeFile = File(workDir, "before.png").apply { writeText("before") }
    val afterFile = File(workDir, "after.png").apply { writeText("after") }

    val beforeLayers =
      listOf(LayerItem("l1", "Base", LayerRole.ORIGINAL, beforeFile.absolutePath, 400, 300))
    val afterLayers =
      listOf(LayerItem("l1", "Base", LayerRole.ORIGINAL, afterFile.absolutePath, 200, 150))

    undoMgr.recordResizeSnapshot(
      beforeWidth = 400,
      beforeHeight = 300,
      afterWidth = 200,
      afterHeight = 150,
      beforeSourcePath = beforeFile.absolutePath,
      afterSourcePath = afterFile.absolutePath,
      beforeLayers = beforeLayers,
      afterLayers = afterLayers,
      description = "Downscale 200×150",
    )

    val undone = undoMgr.undoProject(afterLayers, afterFile.absolutePath, 200, 150)
    assertNotNull(undone)
    assertEquals(400, undone!!.imageWidth)
    assertEquals(300, undone.imageHeight)
    assertEquals(beforeFile.absolutePath, undone.layers.first().filePath)

    val redone = undoMgr.redoProject(undone.layers, undone.sourceImagePath, 400, 300)
    assertNotNull(redone)
    assertEquals(200, redone!!.imageWidth)
    assertEquals(150, redone.imageHeight)
    assertEquals(afterFile.absolutePath, redone.layers.first().filePath)
  }
}
