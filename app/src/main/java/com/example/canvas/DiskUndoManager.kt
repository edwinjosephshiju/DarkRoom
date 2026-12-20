package com.example.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import com.example.ai.model.LayerItem
import com.example.ai.model.ResizeUndoEntry
import com.example.ai.model.UndoPatchEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

sealed interface UndoHistoryStep {
  data class Patch(val entry: UndoPatchEntry) : UndoHistoryStep

  data class Resize(val entry: ResizeUndoEntry) : UndoHistoryStep
}

data class ProjectUndoResult(
  val layers: List<LayerItem>,
  val sourceImagePath: String?,
  val imageWidth: Int,
  val imageHeight: Int,
  val dimensionsChanged: Boolean,
  val message: String,
)

/**
 * Disk-backed Undo/Redo manager protecting 8 GB unified RAM by storing cropped lossless PNG patches
 * for local brush/lasso edits and versioned file references for project-wide Resize/Upscale steps.
 */
class DiskUndoManager(context: Context) {

  companion object {
    private const val MAX_HISTORY_STEPS = 24
  }

  private val patchDir = File(context.cacheDir, "undo_patches").apply { if (!exists()) mkdirs() }
  private val undoStack = ArrayDeque<UndoHistoryStep>()
  private val redoStack = ArrayDeque<UndoHistoryStep>()

  val canUndo: Boolean
    get() = undoStack.isNotEmpty()

  val canRedo: Boolean
    get() = redoStack.isNotEmpty()

  suspend fun recordPatch(
    layerId: String,
    dirtyRect: Rect,
    beforeBitmap: Bitmap,
    afterBitmap: Bitmap,
    description: String,
  ): UndoPatchEntry =
    withContext(Dispatchers.IO) {
      val safeRect =
        Rect(
          dirtyRect.left.coerceIn(0, beforeBitmap.width - 1),
          dirtyRect.top.coerceIn(0, beforeBitmap.height - 1),
          dirtyRect.right.coerceIn(1, beforeBitmap.width),
          dirtyRect.bottom.coerceIn(1, beforeBitmap.height),
        )
      val id = UUID.randomUUID().toString().take(8)
      val beforeFile = File(patchDir, "${id}_before.png")
      val afterFile = File(patchDir, "${id}_after.png")

      saveCroppedPatch(beforeBitmap, safeRect, beforeFile)
      saveCroppedPatch(afterBitmap, safeRect, afterFile)

      clearRedoBranch()
      trimUndoOverflow()

      val entry =
        UndoPatchEntry(
          id = id,
          layerId = layerId,
          dirtyRect = safeRect,
          beforePatchPath = beforeFile.absolutePath,
          afterPatchPath = afterFile.absolutePath,
          description = description,
        )
      undoStack.addLast(UndoHistoryStep.Patch(entry))
      entry
    }

  suspend fun recordResizeSnapshot(
    beforeWidth: Int,
    beforeHeight: Int,
    afterWidth: Int,
    afterHeight: Int,
    beforeSourcePath: String?,
    afterSourcePath: String?,
    beforeLayers: List<LayerItem>,
    afterLayers: List<LayerItem>,
    description: String,
  ): ResizeUndoEntry =
    withContext(Dispatchers.IO) {
      clearRedoBranch()
      trimUndoOverflow()

      val entry =
        ResizeUndoEntry(
          id = UUID.randomUUID().toString().take(8),
          beforeWidth = beforeWidth,
          beforeHeight = beforeHeight,
          afterWidth = afterWidth,
          afterHeight = afterHeight,
          beforeSourcePath = beforeSourcePath,
          afterSourcePath = afterSourcePath,
          beforeLayers = beforeLayers,
          afterLayers = afterLayers,
          description = description,
        )
      undoStack.addLast(UndoHistoryStep.Resize(entry))
      entry
    }

  suspend fun undoProject(
    layers: List<LayerItem>,
    sourceImagePath: String?,
    imageWidth: Int,
    imageHeight: Int,
  ): ProjectUndoResult? =
    withContext(Dispatchers.IO) {
      val step = undoStack.removeLastOrNull() ?: return@withContext null
      when (step) {
        is UndoHistoryStep.Patch -> {
          val target = layers.find { it.id == step.entry.layerId }
          if (target == null) {
            undoStack.addLast(step)
            return@withContext null
          }
          applyPatchToLayer(target, step.entry.dirtyRect, step.entry.beforePatchPath)
          redoStack.addLast(step)
          val updatedTarget = target.copy(version = System.currentTimeMillis())
          ProjectUndoResult(
            layers = layers.map { if (it.id == updatedTarget.id) updatedTarget else it },
            sourceImagePath = sourceImagePath,
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            dimensionsChanged = false,
            message = "Undo: ${step.entry.description}",
          )
        }
        is UndoHistoryStep.Resize -> {
          redoStack.addLast(step)
          val restoredLayers =
            step.entry.beforeLayers.map { it.copy(version = System.currentTimeMillis()) }
          ProjectUndoResult(
            layers = restoredLayers,
            sourceImagePath = step.entry.beforeSourcePath,
            imageWidth = step.entry.beforeWidth,
            imageHeight = step.entry.beforeHeight,
            dimensionsChanged = true,
            message = "Undo: ${step.entry.description}",
          )
        }
      }
    }

  suspend fun redoProject(
    layers: List<LayerItem>,
    sourceImagePath: String?,
    imageWidth: Int,
    imageHeight: Int,
  ): ProjectUndoResult? =
    withContext(Dispatchers.IO) {
      val step = redoStack.removeLastOrNull() ?: return@withContext null
      when (step) {
        is UndoHistoryStep.Patch -> {
          val target = layers.find { it.id == step.entry.layerId }
          if (target == null) {
            redoStack.addLast(step)
            return@withContext null
          }
          applyPatchToLayer(target, step.entry.dirtyRect, step.entry.afterPatchPath)
          undoStack.addLast(step)
          val updatedTarget = target.copy(version = System.currentTimeMillis())
          ProjectUndoResult(
            layers = layers.map { if (it.id == updatedTarget.id) updatedTarget else it },
            sourceImagePath = sourceImagePath,
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            dimensionsChanged = false,
            message = "Redo: ${step.entry.description}",
          )
        }
        is UndoHistoryStep.Resize -> {
          undoStack.addLast(step)
          val restoredLayers =
            step.entry.afterLayers.map { it.copy(version = System.currentTimeMillis()) }
          ProjectUndoResult(
            layers = restoredLayers,
            sourceImagePath = step.entry.afterSourcePath,
            imageWidth = step.entry.afterWidth,
            imageHeight = step.entry.afterHeight,
            dimensionsChanged = true,
            message = "Redo: ${step.entry.description}",
          )
        }
      }
    }

  suspend fun undo(layers: List<LayerItem>): Pair<LayerItem, String>? =
    withContext(Dispatchers.IO) {
      val step = undoStack.lastOrNull() as? UndoHistoryStep.Patch ?: return@withContext null
      undoStack.removeLast()
      val target = layers.find { it.id == step.entry.layerId } ?: return@withContext null
      applyPatchToLayer(target, step.entry.dirtyRect, step.entry.beforePatchPath)
      redoStack.addLast(step)
      target.copy(version = System.currentTimeMillis()) to "Undo: ${step.entry.description}"
    }

  suspend fun redo(layers: List<LayerItem>): Pair<LayerItem, String>? =
    withContext(Dispatchers.IO) {
      val step = redoStack.lastOrNull() as? UndoHistoryStep.Patch ?: return@withContext null
      redoStack.removeLast()
      val target = layers.find { it.id == step.entry.layerId } ?: return@withContext null
      applyPatchToLayer(target, step.entry.dirtyRect, step.entry.afterPatchPath)
      undoStack.addLast(step)
      target.copy(version = System.currentTimeMillis()) to "Redo: ${step.entry.description}"
    }

  fun clearAll() {
    while (undoStack.isNotEmpty()) {
      val step = undoStack.removeLast()
      if (step is UndoHistoryStep.Patch) deletePatchFiles(step.entry)
    }
    while (redoStack.isNotEmpty()) {
      val step = redoStack.removeLast()
      if (step is UndoHistoryStep.Patch) deletePatchFiles(step.entry)
    }
    patchDir.listFiles()?.forEach { it.delete() }
  }

  private fun clearRedoBranch() {
    while (redoStack.isNotEmpty()) {
      val step = redoStack.removeLast()
      when (step) {
        is UndoHistoryStep.Patch -> deletePatchFiles(step.entry)
        is UndoHistoryStep.Resize -> {
          val beforeSet = collectResizePaths(step.entry.beforeSourcePath, step.entry.beforeLayers)
          val afterSet = collectResizePaths(step.entry.afterSourcePath, step.entry.afterLayers)
          for (path in afterSet) {
            if (path !in beforeSet && !isPathReferencedInStacks(path)) {
              File(path).delete()
            }
          }
        }
      }
    }
  }

  private fun trimUndoOverflow() {
    while (undoStack.size >= MAX_HISTORY_STEPS) {
      val step = undoStack.removeFirst()
      if (step is UndoHistoryStep.Patch) {
        deletePatchFiles(step.entry)
      }
    }
  }

  private fun collectResizePaths(sourcePath: String?, layers: List<LayerItem>): Set<String> {
    val set = LinkedHashSet<String>()
    if (!sourcePath.isNullOrBlank()) set.add(sourcePath)
    for (layer in layers) set.add(layer.filePath)
    return set
  }

  private fun isPathReferencedInStacks(path: String): Boolean {
    for (step in undoStack) {
      if (step is UndoHistoryStep.Resize) {
        if (
          step.entry.beforeSourcePath == path ||
            step.entry.afterSourcePath == path ||
            step.entry.beforeLayers.any { it.filePath == path } ||
            step.entry.afterLayers.any { it.filePath == path }
        ) {
          return true
        }
      }
    }
    for (step in redoStack) {
      if (step is UndoHistoryStep.Resize) {
        if (
          step.entry.beforeSourcePath == path ||
            step.entry.afterSourcePath == path ||
            step.entry.beforeLayers.any { it.filePath == path } ||
            step.entry.afterLayers.any { it.filePath == path }
        ) {
          return true
        }
      }
    }
    return false
  }

  private fun saveCroppedPatch(source: Bitmap, rect: Rect, outFile: File) {
    val crop = Bitmap.createBitmap(source, rect.left, rect.top, rect.width(), rect.height())
    try {
      FileOutputStream(outFile).use { out -> crop.compress(Bitmap.CompressFormat.PNG, 100, out) }
    } finally {
      crop.recycle()
    }
  }

  private fun applyPatchToLayer(layer: LayerItem, rect: Rect, patchPath: String) {
    val opts =
      BitmapFactory.Options().apply {
        inPreferredConfig = Bitmap.Config.ARGB_8888
        inMutable = true
      }
    val layerBmp = BitmapFactory.decodeFile(layer.filePath, opts) ?: return
    val patchBmp =
      BitmapFactory.decodeFile(patchPath, opts.apply { inMutable = false }) ?: run {
        layerBmp.recycle()
        return
      }
    try {
      val canvas = Canvas(layerBmp)
      val replacePaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }
      canvas.drawBitmap(patchBmp, rect.left.toFloat(), rect.top.toFloat(), replacePaint)
      FileOutputStream(layer.filePath).use { out ->
        layerBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
      }
    } finally {
      patchBmp.recycle()
      layerBmp.recycle()
    }
  }

  private fun deletePatchFiles(entry: UndoPatchEntry) {
    File(entry.beforePatchPath).delete()
    File(entry.afterPatchPath).delete()
  }
}
