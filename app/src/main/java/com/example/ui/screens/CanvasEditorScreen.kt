package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.PointF
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.PhotoSizeSelectLarge
import androidx.compose.material.icons.filled.Polyline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.canvas.ImageResizerUpscalerEngine
import kotlin.math.hypot
import com.example.ai.model.CanvasTool
import com.example.ai.model.EraseMode
import com.example.ai.model.LayerItem
import com.example.canvas.figPinCheckerboardBackground
import com.example.ui.StudioUiState
import com.example.ui.components.LayerStackSheet
import com.example.ui.theme.AiViolet
import com.example.ui.theme.EraseCoral
import com.example.ui.theme.FigmaBlue
import com.example.ui.theme.NpuEmerald
import com.example.ui.theme.StudioBackground
import com.example.ui.theme.StudioBorderStrong
import com.example.ui.theme.StudioCardBorder
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

private data class DecodedLayerRender(
  val layer: LayerItem,
  val bitmap: ImageBitmap,
)

@Composable
fun CanvasEditorScreen(
  uiState: StudioUiState,
  onPickImage: () -> Unit,
  onSelectTool: (CanvasTool) -> Unit,
  onSelectEraseMode: (EraseMode) -> Unit,
  onBrushRadiusChange: (Float) -> Unit,
  onToggleSmartSnap: (Boolean) -> Unit,
  onSelectIsolateSourceAction: (EraseMode?) -> Unit,
  onRunBgRemoval: () -> Unit,
  onCommitBrushStrokes: (List<List<PointF>>) -> Unit,
  onCommitLassoErase: (List<PointF>) -> Unit,
  onCommitLassoIsolate: (List<PointF>) -> Unit,
  onUndo: () -> Unit,
  onRedo: () -> Unit,
  onToggleSplitCompare: (Boolean) -> Unit,
  onSplitPositionChange: (Float) -> Unit,
  onSelectLayer: (String) -> Unit,
  onToggleLayerVisibility: (String) -> Unit,
  onChangeLayerOpacity: (String, Float) -> Unit,
  onDeleteLayer: (String) -> Unit,
  onExportPsd: () -> Unit,
  onSaveLayerPng: (LayerItem) -> Unit,
  onApplyResizeUpscale: (targetWidth: Int, targetHeight: Int, sharpness: Float, clarity: Float) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (uiState.layers.isEmpty() || uiState.imageWidth <= 0 || uiState.imageHeight <= 0) {
    Box(
      modifier = modifier.fillMaxSize().background(StudioBackground),
      contentAlignment = Alignment.Center,
    ) {
      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(24.dp),
      ) {
        Icon(
          imageVector = Icons.Filled.Brush,
          contentDescription = null,
          tint = FigmaBlue,
          modifier = Modifier.size(48.dp),
        )
        Text(
          text = "Canvas Editor Empty",
          style = MaterialTheme.typography.titleMedium,
          color = StudioTextPrimary,
        )
        Text(
          text = "Import an image to use BG Remover, Brush Eraser, Lasso Isolate, and Lasso Erase.",
          style = MaterialTheme.typography.bodySmall,
          color = StudioTextSecondary,
        )
        Button(
          onClick = onPickImage,
          colors = ButtonDefaults.buttonColors(containerColor = FigmaBlue),
          modifier = Modifier.height(48.dp),
        ) {
          Icon(Icons.Filled.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Pick Image")
        }
      }
    }
    return
  }

  // Decode visible software ARGB_8888 bitmaps for fast Adreno GPU canvas rendering
  var decodedLayers by remember { mutableStateOf<List<DecodedLayerRender>>(emptyList()) }
  var originalBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

  val layerSignature = uiState.layers.joinToString("|") { "${it.id}:${it.version}:${it.visible}" }
  LaunchedEffect(layerSignature) {
    val loaded =
      withContext(Dispatchers.IO) {
        val opts =
          BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = false
          }
        uiState.layers.mapNotNull { layer ->
          if (!layer.visible) return@mapNotNull null
          val bmp = BitmapFactory.decodeFile(layer.filePath, opts) ?: return@mapNotNull null
          DecodedLayerRender(layer, bmp.asImageBitmap())
        }
      }
    decodedLayers = loaded
  }

  LaunchedEffect(
    uiState.sourceImagePath,
    uiState.imageWidth,
    uiState.imageHeight,
    uiState.splitCompareEnabled,
  ) {
    if (uiState.splitCompareEnabled && uiState.sourceImagePath != null) {
      originalBitmap =
        withContext(Dispatchers.IO) {
          val opts =
            BitmapFactory.Options().apply {
              inPreferredConfig = Bitmap.Config.ARGB_8888
              inMutable = false
            }
          BitmapFactory.decodeFile(uiState.sourceImagePath, opts)?.asImageBitmap()
        }
    }
  }

  var zoom by remember(uiState.projectId) { mutableFloatStateOf(1f) }
  var panOffset by remember(uiState.projectId) { mutableStateOf(Offset.Zero) }
  var showLayerSheet by remember { mutableStateOf(false) }

  val activeLayer = uiState.layers.find { it.id == uiState.activeLayerId } ?: uiState.layers.last()
  val activeGesturePoints = remember { mutableStateListOf<PointF>() }

  Column(modifier = modifier.fillMaxSize().background(StudioBackground)) {
    // Top Canvas Action Bar
    Surface(
      color = StudioSurface,
      border = BorderStroke(1.dp, StudioCardBorder),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          IconButton(
            onClick = onUndo,
            enabled = uiState.canUndo && !uiState.isCanvasBusy,
            modifier = Modifier.testTag("undo_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Filled.Undo,
              contentDescription = "Undo",
              tint = if (uiState.canUndo) StudioTextPrimary else StudioTextSecondary.copy(alpha = 0.35f),
            )
          }
          IconButton(
            onClick = onRedo,
            enabled = uiState.canRedo && !uiState.isCanvasBusy,
            modifier = Modifier.testTag("redo_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Filled.Redo,
              contentDescription = "Redo",
              tint = if (uiState.canRedo) StudioTextPrimary else StudioTextSecondary.copy(alpha = 0.35f),
            )
          }
          IconButton(
            onClick = {
              zoom = 1f
              panOffset = Offset.Zero
            },
          ) {
            Icon(
              imageVector = Icons.Filled.CenterFocusStrong,
              contentDescription = "Reset Zoom",
              tint = StudioTextSecondary,
            )
          }
          IconButton(
            onClick = { onToggleSplitCompare(!uiState.splitCompareEnabled) },
            modifier = Modifier.testTag("split_compare_button"),
          ) {
            Icon(
              imageVector = Icons.Filled.Compare,
              contentDescription = "Before/After Split Compare",
              tint = if (uiState.splitCompareEnabled) FigmaBlue else StudioTextSecondary,
            )
          }
        }

        Surface(
          color = StudioSurfaceElevated,
          shape = RoundedCornerShape(8.dp),
          border = BorderStroke(1.dp, StudioBorderStrong),
          modifier =
            Modifier.height(48.dp)
              .clickable { showLayerSheet = true }
              .testTag("layers_sheet_button"),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(
              imageVector = Icons.Filled.Layers,
              contentDescription = "Layers",
              tint = FigmaBlue,
              modifier = Modifier.size(16.dp),
            )
            Text(
              text = "${activeLayer.name.take(14)} (${uiState.layers.size})",
              style = MaterialTheme.typography.labelMedium,
              color = StudioTextPrimary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }

    // Interactive Viewport (AGSL Checkerboard + Layer Stack + Brush/Lasso Overlay)
    BoxWithConstraints(
      modifier =
        Modifier.weight(1f)
          .fillMaxWidth()
          .clipToBounds()
          .figPinCheckerboardBackground(cellPx = 22f),
    ) {
      val vpW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
      val vpH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
      val imgW = uiState.imageWidth.toFloat()
      val imgH = uiState.imageHeight.toFloat()
      val baseScale = min(vpW / imgW, vpH / imgH) * 0.94f
      val currentBusy by rememberUpdatedState(uiState.isCanvasBusy)
      val currentTool by rememberUpdatedState(uiState.activeTool)

      fun screenToImage(pos: Offset): PointF {
        val totalScale = baseScale * zoom
        val centerVp = Offset(vpW / 2f, vpH / 2f) + panOffset
        val ix = ((pos.x - centerVp.x) / totalScale) + (imgW / 2f)
        val iy = ((pos.y - centerVp.y) / totalScale) + (imgH / 2f)
        return PointF(ix.coerceIn(0f, imgW), iy.coerceIn(0f, imgH))
      }

      fun imageToScreen(pt: PointF): Offset {
        val totalScale = baseScale * zoom
        val centerVp = Offset(vpW / 2f, vpH / 2f) + panOffset
        val sx = (pt.x - imgW / 2f) * totalScale + centerVp.x
        val sy = (pt.y - imgH / 2f) * totalScale + centerVp.y
        return Offset(sx, sy)
      }

      val gestureModifier =
        if (
          uiState.activeTool == CanvasTool.PAN_ZOOM ||
            uiState.activeTool == CanvasTool.RESIZE_UPSCALE
        ) {
          Modifier.pointerInput(uiState.projectId, uiState.activeTool) {
            detectTransformGestures { _, pan, gestureZoom, _ ->
              zoom = (zoom * gestureZoom).coerceIn(0.6f, 8f)
              panOffset += pan
            }
          }
        } else if (
          uiState.activeTool == CanvasTool.BRUSH_ERASE ||
            uiState.activeTool == CanvasTool.LASSO_ERASE ||
            uiState.activeTool == CanvasTool.LASSO_ISOLATE
        ) {
          Modifier.pointerInput(uiState.projectId, uiState.activeTool, vpW, vpH) {
            awaitPointerEventScope {
              while (true) {
                val downEvent = awaitPointerEvent(PointerEventPass.Main)
                val activeChanges = downEvent.changes.filter { it.pressed }
                if (activeChanges.isEmpty()) continue

                if (activeChanges.size >= 2) {
                  activeGesturePoints.clear()
                  var prevCentroid =
                    Offset(
                      activeChanges.map { it.position.x }.average().toFloat(),
                      activeChanges.map { it.position.y }.average().toFloat(),
                    )
                  var prevSpan =
                    hypot(
                      activeChanges[0].position.x - activeChanges[1].position.x,
                      activeChanges[0].position.y - activeChanges[1].position.y,
                    )
                  activeChanges.forEach { it.consume() }
                  while (true) {
                    val transformEvent = awaitPointerEvent(PointerEventPass.Main)
                    val pressed = transformEvent.changes.filter { it.pressed }
                    if (pressed.size < 2) break
                    val centroid =
                      Offset(
                        pressed.map { it.position.x }.average().toFloat(),
                        pressed.map { it.position.y }.average().toFloat(),
                      )
                    val span =
                      hypot(
                        pressed[0].position.x - pressed[1].position.x,
                        pressed[0].position.y - pressed[1].position.y,
                      )
                    if (prevSpan > 8f && span > 8f) {
                      zoom = (zoom * (span / prevSpan)).coerceIn(0.6f, 8f)
                    }
                    panOffset += (centroid - prevCentroid)
                    prevCentroid = centroid
                    prevSpan = span
                    pressed.forEach { it.consume() }
                  }
                } else if (activeChanges.size == 1 && !currentBusy) {
                  val first = activeChanges.first()
                  first.consume()
                  activeGesturePoints.clear()
                  activeGesturePoints.add(screenToImage(first.position))

                  while (true) {
                    val moveEvent = awaitPointerEvent(PointerEventPass.Main)
                    val pressed = moveEvent.changes.filter { it.pressed }
                    if (pressed.size > 1) {
                      // Cancel partial 1-finger stroke and transition into 2-finger pinch/pan
                      activeGesturePoints.clear()
                      var prevCentroid =
                        Offset(
                          pressed.map { it.position.x }.average().toFloat(),
                          pressed.map { it.position.y }.average().toFloat(),
                        )
                      var prevSpan =
                        hypot(
                          pressed[0].position.x - pressed[1].position.x,
                          pressed[0].position.y - pressed[1].position.y,
                        )
                      pressed.forEach { it.consume() }
                      while (true) {
                        val transformEvent = awaitPointerEvent(PointerEventPass.Main)
                        val multi = transformEvent.changes.filter { it.pressed }
                        if (multi.size < 2) break
                        val centroid =
                          Offset(
                            multi.map { it.position.x }.average().toFloat(),
                            multi.map { it.position.y }.average().toFloat(),
                          )
                        val span =
                          hypot(
                            multi[0].position.x - multi[1].position.x,
                            multi[0].position.y - multi[1].position.y,
                          )
                        if (prevSpan > 8f && span > 8f) {
                          zoom = (zoom * (span / prevSpan)).coerceIn(0.6f, 8f)
                        }
                        panOffset += (centroid - prevCentroid)
                        prevCentroid = centroid
                        prevSpan = span
                        multi.forEach { it.consume() }
                      }
                      break
                    }
                    val change = moveEvent.changes.firstOrNull { it.id == first.id }
                    if (change == null || !change.pressed) {
                      val snapshot = activeGesturePoints.toList()
                      activeGesturePoints.clear()
                      if (snapshot.isNotEmpty()) {
                        when (currentTool) {
                          CanvasTool.BRUSH_ERASE -> onCommitBrushStrokes(listOf(snapshot))
                          CanvasTool.LASSO_ERASE ->
                            if (snapshot.size >= 3) onCommitLassoErase(snapshot)
                          CanvasTool.LASSO_ISOLATE ->
                            if (snapshot.size >= 3) onCommitLassoIsolate(snapshot)
                          else -> Unit
                        }
                      }
                      break
                    } else {
                      change.consume()
                      activeGesturePoints.add(screenToImage(change.position))
                    }
                  }
                }
              }
            }
          }
        } else {
          Modifier
        }

      Canvas(modifier = Modifier.fillMaxSize().then(gestureModifier)) {
        val totalScale = baseScale * zoom
        val drawW = (imgW * totalScale).roundToInt().coerceAtLeast(1)
        val drawH = (imgH * totalScale).roundToInt().coerceAtLeast(1)
        val topLeftX = ((vpW - drawW) / 2f + panOffset.x).roundToInt()
        val topLeftY = ((vpH - drawH) / 2f + panOffset.y).roundToInt()
        val dstOffset = IntOffset(topLeftX, topLeftY)
        val dstSize = IntSize(drawW, drawH)

        val origBmp = originalBitmap
        if (uiState.splitCompareEnabled && origBmp != null) {
          val splitX = vpW * uiState.splitPosition
          clipRect(left = 0f, top = 0f, right = splitX, bottom = vpH) {
            drawImage(
              image = origBmp,
              dstOffset = dstOffset,
              dstSize = dstSize,
              filterQuality = FilterQuality.High,
            )
          }
          clipRect(left = splitX, top = 0f, right = vpW, bottom = vpH) {
            for (item in decodedLayers) {
              drawImage(
                image = item.bitmap,
                dstOffset = dstOffset,
                dstSize = dstSize,
                alpha = item.layer.opacity,
                filterQuality = FilterQuality.High,
              )
            }
          }
          drawLine(
            color = FigmaBlue,
            start = Offset(splitX, 0f),
            end = Offset(splitX, vpH),
            strokeWidth = 3f,
          )
        } else {
          for (item in decodedLayers) {
            drawImage(
              image = item.bitmap,
              dstOffset = dstOffset,
              dstSize = dstSize,
              alpha = item.layer.opacity,
              filterQuality = FilterQuality.High,
            )
          }
        }

        // Render active Brush / Lasso gesture preview
        if (activeGesturePoints.isNotEmpty()) {
          val path = Path()
          val firstPt = imageToScreen(activeGesturePoints.first())
          path.moveTo(firstPt.x, firstPt.y)
          for (i in 1 until activeGesturePoints.size) {
            val pt = imageToScreen(activeGesturePoints[i])
            path.lineTo(pt.x, pt.y)
          }

          if (uiState.activeTool == CanvasTool.BRUSH_ERASE) {
            val strokeColor =
              if (uiState.eraseMode == EraseMode.AI_GENERATIVE_FILL) AiViolet.copy(alpha = 0.55f)
              else EraseCoral.copy(alpha = 0.55f)
            drawPath(
              path = path,
              color = strokeColor,
              style =
                Stroke(
                  width = uiState.brushRadiusPx * 2f * totalScale,
                  cap = StrokeCap.Round,
                  join = StrokeJoin.Round,
                ),
            )
          } else {
            path.close()
            val lassoColor =
              if (uiState.activeTool == CanvasTool.LASSO_ISOLATE) FigmaBlue
              else if (uiState.eraseMode == EraseMode.AI_GENERATIVE_FILL) AiViolet
              else EraseCoral
            drawPath(path = path, color = lassoColor.copy(alpha = 0.18f))
            drawPath(
              path = path,
              color = lassoColor,
              style =
                Stroke(
                  width = 4f,
                  pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f),
                ),
            )
          }
        }
      }

      if (uiState.splitCompareEnabled) {
        Slider(
          value = uiState.splitPosition,
          onValueChange = onSplitPositionChange,
          modifier =
            Modifier.align(Alignment.TopCenter)
              .padding(horizontal = 36.dp, vertical = 6.dp)
              .fillMaxWidth(),
          colors = SliderDefaults.colors(thumbColor = FigmaBlue, activeTrackColor = FigmaBlue),
        )
      }

      if (uiState.isCanvasBusy) {
        Surface(
          color = StudioSurface.copy(alpha = 0.92f),
          shape = RoundedCornerShape(12.dp),
          border = BorderStroke(1.dp, AiViolet),
          modifier = Modifier.align(Alignment.Center),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = AiViolet, strokeWidth = 2.5.dp)
            Text(
              text =
                if (uiState.activeTool == CanvasTool.RESIZE_UPSCALE) {
                  "Resizing & enhancing image quality..."
                } else {
                  "Running Snapdragon AI edit..."
                },
              style = MaterialTheme.typography.bodyMedium,
              color = StudioTextPrimary,
            )
          }
        }
      }
    }

    // Tool Options Strip
    Surface(
      color = StudioSurfaceElevated,
      border = BorderStroke(1.dp, StudioCardBorder),
      modifier = Modifier.fillMaxWidth(),
    ) {
      when (uiState.activeTool) {
        CanvasTool.PAN_ZOOM -> {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "Pinch to zoom • Drag to pan • Zoom ${(zoom * 100).toInt()}%",
              style = MaterialTheme.typography.bodySmall,
              color = StudioTextSecondary,
            )
          }
        }
        CanvasTool.BG_REMOVE -> {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "Isolate subject on '${activeLayer.name.take(18)}'",
              style = MaterialTheme.typography.bodySmall,
              color = StudioTextSecondary,
              modifier = Modifier.weight(1f),
            )
            Button(
              onClick = onRunBgRemoval,
              enabled = !uiState.isCanvasBusy,
              colors = ButtonDefaults.buttonColors(containerColor = NpuEmerald),
              modifier = Modifier.height(48.dp).testTag("run_bg_remove_button"),
            ) {
              Text("Remove BG", color = Color.Black, fontWeight = FontWeight.Bold)
            }
          }
        }
        CanvasTool.BRUSH_ERASE -> {
          Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              EraseModeToggle(selected = uiState.eraseMode, onSelect = onSelectEraseMode)
              Text(
                text = "Size ${uiState.brushRadiusPx.toInt()}px",
                style = MaterialTheme.typography.labelSmall,
                color = StudioTextSecondary,
              )
              Slider(
                value = uiState.brushRadiusPx,
                onValueChange = onBrushRadiusChange,
                valueRange = 10f..110f,
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(thumbColor = AiViolet, activeTrackColor = AiViolet),
              )
            }
          }
        }
        CanvasTool.LASSO_ERASE -> {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            EraseModeToggle(selected = uiState.eraseMode, onSelect = onSelectEraseMode)
            Text(
              text = "Draw closed lasso around region",
              style = MaterialTheme.typography.bodySmall,
              color = StudioTextSecondary,
            )
          }
        }
        CanvasTool.LASSO_ISOLATE -> {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              Text("Smart Snap", style = MaterialTheme.typography.labelMedium, color = StudioTextPrimary)
              Switch(
                checked = uiState.settings.smartSnapEnabled,
                onCheckedChange = onToggleSmartSnap,
                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = FigmaBlue),
              )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
              listOf(
                null to "Keep",
                EraseMode.TRANSPARENT_CUTOUT to "Cut",
                EraseMode.AI_GENERATIVE_FILL to "Fill",
              ).forEach { (action, label) ->
                val selected = uiState.isolateSourceAction == action
                Surface(
                  color = if (selected) FigmaBlue else StudioSurface,
                  shape = RoundedCornerShape(8.dp),
                  border = BorderStroke(1.dp, if (selected) FigmaBlue else StudioBorderStrong),
                  modifier =
                    Modifier.height(48.dp)
                      .clickable { onSelectIsolateSourceAction(action) },
                ) {
                  Box(modifier = Modifier.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                    Text(
                      text = label,
                      style = MaterialTheme.typography.labelMedium,
                      color = if (selected) Color.White else StudioTextSecondary,
                    )
                  }
                }
              }
            }
          }
        }
        CanvasTool.RESIZE_UPSCALE -> {
          ResizeUpscaleOptionsPanel(
            currentWidth = uiState.imageWidth,
            currentHeight = uiState.imageHeight,
            isBusy = uiState.isCanvasBusy,
            onApply = onApplyResizeUpscale,
          )
        }
      }
    }

    // Bottom Docked Tool Selector
    Surface(
      color = StudioSurface,
      border = BorderStroke(1.dp, StudioCardBorder),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
      ) {
        CanvasTool.entries.forEach { tool ->
          val selected = tool == uiState.activeTool
          val icon =
            when (tool) {
              CanvasTool.PAN_ZOOM -> Icons.Filled.PanTool
              CanvasTool.BG_REMOVE -> Icons.Filled.AutoFixHigh
              CanvasTool.BRUSH_ERASE -> Icons.Filled.Brush
              CanvasTool.LASSO_ISOLATE -> Icons.Filled.Polyline
              CanvasTool.LASSO_ERASE -> Icons.Filled.ContentCut
              CanvasTool.RESIZE_UPSCALE -> Icons.Filled.PhotoSizeSelectLarge
            }
          Surface(
            color = if (selected) FigmaBlue else Color.Transparent,
            shape = RoundedCornerShape(10.dp),
            modifier =
              Modifier.weight(1f)
                .height(52.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable { onSelectTool(tool) }
                .testTag("tool_${tool.name.lowercase()}"),
          ) {
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.Center,
              modifier = Modifier.padding(horizontal = 2.dp),
            ) {
              Icon(
                imageVector = icon,
                contentDescription = tool.label,
                tint = if (selected) Color.White else StudioTextSecondary,
                modifier = Modifier.size(18.dp),
              )
              Text(
                text = tool.label,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) Color.White else StudioTextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
      }
    }
  }

  if (showLayerSheet) {
    LayerStackSheet(
      layers = uiState.layers,
      activeLayerId = activeLayer.id,
      onSelectLayer = onSelectLayer,
      onToggleVisibility = onToggleLayerVisibility,
      onChangeOpacity = onChangeLayerOpacity,
      onDeleteLayer = onDeleteLayer,
      onExportPsd = onExportPsd,
      onSaveLayerPng = onSaveLayerPng,
      onDismiss = { showLayerSheet = false },
    )
  }
}

@Composable
private fun EraseModeToggle(selected: EraseMode, onSelect: (EraseMode) -> Unit) {
  Row(
    modifier =
      Modifier.clip(RoundedCornerShape(8.dp))
        .background(StudioSurface)
        .border(1.dp, StudioBorderStrong, RoundedCornerShape(8.dp))
        .padding(3.dp),
    horizontalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    EraseMode.entries.forEach { mode ->
      val isSel = mode == selected
      val activeColor = if (mode == EraseMode.AI_GENERATIVE_FILL) AiViolet else EraseCoral
      Surface(
        color = if (isSel) activeColor else Color.Transparent,
        shape = RoundedCornerShape(6.dp),
        modifier =
          Modifier.height(42.dp)
            .clickable { onSelect(mode) }
            .testTag("erase_mode_${mode.name.lowercase()}"),
      ) {
        Box(modifier = Modifier.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
          Text(
            text = mode.label,
            style = MaterialTheme.typography.labelMedium,
            color = if (isSel) Color.White else StudioTextSecondary,
          )
        }
      }
    }
  }
}

@Composable
private fun ResizeUpscaleOptionsPanel(
  currentWidth: Int,
  currentHeight: Int,
  isBusy: Boolean,
  onApply: (targetWidth: Int, targetHeight: Int, sharpness: Float, clarity: Float) -> Unit,
) {
  val safeBaseW = currentWidth.coerceAtLeast(1)
  val safeBaseH = currentHeight.coerceAtLeast(1)
  val maxPercentForBounds =
    min(
      (ImageResizerUpscalerEngine.MAX_EDGE_PX * 100f) / safeBaseW.toFloat(),
      (ImageResizerUpscalerEngine.MAX_EDGE_PX * 100f) / safeBaseH.toFloat(),
    ).coerceIn(100f, 400f)

  var scalePercent by remember(safeBaseW, safeBaseH) { mutableFloatStateOf(100f) }
  var widthText by remember(safeBaseW, safeBaseH) { mutableStateOf(safeBaseW.toString()) }
  var heightText by remember(safeBaseW, safeBaseH) { mutableStateOf(safeBaseH.toString()) }
  var lockAspect by remember { mutableStateOf(true) }
  var sharpness by remember { mutableFloatStateOf(0.65f) }
  var clarity by remember { mutableFloatStateOf(0.45f) }

  fun updateFromPercent(pct: Float) {
    val clampedPct = pct.coerceIn(10f, maxPercentForBounds)
    scalePercent = clampedPct
    val nextW =
      (safeBaseW * (clampedPct / 100f))
        .roundToInt()
        .coerceIn(ImageResizerUpscalerEngine.MIN_EDGE_PX, ImageResizerUpscalerEngine.MAX_EDGE_PX)
    val nextH =
      (safeBaseH * (clampedPct / 100f))
        .roundToInt()
        .coerceIn(ImageResizerUpscalerEngine.MIN_EDGE_PX, ImageResizerUpscalerEngine.MAX_EDGE_PX)
    widthText = nextW.toString()
    heightText = nextH.toString()
  }

  val targetW =
    (widthText.toIntOrNull() ?: safeBaseW).coerceIn(
      ImageResizerUpscalerEngine.MIN_EDGE_PX,
      ImageResizerUpscalerEngine.MAX_EDGE_PX,
    )
  val targetH =
    (heightText.toIntOrNull() ?: safeBaseH).coerceIn(
      ImageResizerUpscalerEngine.MIN_EDGE_PX,
      ImageResizerUpscalerEngine.MAX_EDGE_PX,
    )
  val effectivePct = ((targetW.toFloat() / safeBaseW.toFloat()) * 100f).roundToInt()
  val isDownscale = targetW < safeBaseW || targetH < safeBaseH
  val isUpscale = targetW > safeBaseW || targetH > safeBaseH

  Column(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    // Current -> Target Dimension Summary
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "Current ${safeBaseW}×${safeBaseH}",
        style = MaterialTheme.typography.labelMedium,
        color = StudioTextSecondary,
      )
      Text(
        text = "Target ${targetW}×${targetH} (${effectivePct}%)",
        style = MaterialTheme.typography.labelMedium,
        color = if (isDownscale) FigmaBlue else if (isUpscale) NpuEmerald else AiViolet,
        fontWeight = FontWeight.SemiBold,
      )
    }

    // Percentage Presets Row (Downscale + Upscale)
    val presets = listOf(25, 50, 75, 100, 150, 200, 300, 400)
    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      presets.forEach { pct ->
        val enabled = pct <= maxPercentForBounds.roundToInt() || pct <= 100
        val selected = effectivePct == pct
        val accent =
          when {
            pct < 100 -> FigmaBlue
            pct > 100 -> NpuEmerald
            else -> AiViolet
          }
        Surface(
          color = if (selected) accent else StudioSurface,
          shape = RoundedCornerShape(8.dp),
          border =
            BorderStroke(
              1.dp,
              when {
                !enabled -> StudioCardBorder.copy(alpha = 0.4f)
                selected -> accent
                else -> StudioBorderStrong
              },
            ),
          modifier =
            Modifier.height(48.dp)
              .clip(RoundedCornerShape(8.dp))
              .clickable(enabled = enabled && !isBusy) { updateFromPercent(pct.toFloat()) }
              .testTag("resize_preset_${pct}"),
        ) {
          Box(modifier = Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Text(
              text = "$pct%",
              style = MaterialTheme.typography.labelMedium,
              fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
              color =
                when {
                  !enabled -> StudioTextSecondary.copy(alpha = 0.35f)
                  selected -> if (pct > 100) Color.Black else Color.White
                  else -> StudioTextPrimary
                },
            )
          }
        }
      }
    }

    // Continuous Percentage Slider
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
        text = "Scale ${scalePercent.roundToInt()}%",
        style = MaterialTheme.typography.labelSmall,
        color = StudioTextSecondary,
        modifier = Modifier.width(68.dp),
      )
      Slider(
        value = scalePercent.coerceIn(10f, maxPercentForBounds),
        onValueChange = { updateFromPercent(it) },
        valueRange = 10f..maxPercentForBounds,
        enabled = !isBusy,
        modifier = Modifier.weight(1f).testTag("resize_percent_slider"),
        colors =
          SliderDefaults.colors(
            thumbColor = if (isDownscale) FigmaBlue else NpuEmerald,
            activeTrackColor = if (isDownscale) FigmaBlue else NpuEmerald,
          ),
      )
    }

    // Editable Width x Height + Aspect Lock
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      OutlinedTextField(
        value = widthText,
        onValueChange = { raw ->
          val digits = raw.filter { it.isDigit() }.take(4)
          widthText = digits
          val parsed = digits.toIntOrNull()
          if (parsed != null && parsed > 0) {
            val clampedW = parsed.coerceAtMost(ImageResizerUpscalerEngine.MAX_EDGE_PX)
            scalePercent = ((clampedW.toFloat() / safeBaseW.toFloat()) * 100f).coerceIn(10f, 400f)
            if (lockAspect) {
              val linkedH =
                ((clampedW.toFloat() * safeBaseH.toFloat()) / safeBaseW.toFloat())
                  .roundToInt()
                  .coerceIn(
                    ImageResizerUpscalerEngine.MIN_EDGE_PX,
                    ImageResizerUpscalerEngine.MAX_EDGE_PX,
                  )
              heightText = linkedH.toString()
            }
          }
        },
        label = { Text("Width px") },
        singleLine = true,
        enabled = !isBusy,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        colors =
          OutlinedTextFieldDefaults.colors(
            focusedTextColor = StudioTextPrimary,
            unfocusedTextColor = StudioTextPrimary,
            focusedBorderColor = FigmaBlue,
            unfocusedBorderColor = StudioBorderStrong,
            focusedLabelColor = FigmaBlue,
            unfocusedLabelColor = StudioTextSecondary,
          ),
        modifier = Modifier.weight(1f).testTag("resize_width_input"),
      )

      IconButton(
        onClick = { lockAspect = !lockAspect },
        enabled = !isBusy,
        modifier = Modifier.testTag("resize_aspect_lock_button"),
      ) {
        Icon(
          imageVector = if (lockAspect) Icons.Filled.Link else Icons.Filled.LinkOff,
          contentDescription = if (lockAspect) "Unlock aspect ratio" else "Lock aspect ratio",
          tint = if (lockAspect) FigmaBlue else StudioTextSecondary,
        )
      }

      OutlinedTextField(
        value = heightText,
        onValueChange = { raw ->
          val digits = raw.filter { it.isDigit() }.take(4)
          heightText = digits
          val parsed = digits.toIntOrNull()
          if (parsed != null && parsed > 0) {
            val clampedH = parsed.coerceAtMost(ImageResizerUpscalerEngine.MAX_EDGE_PX)
            scalePercent = ((clampedH.toFloat() / safeBaseH.toFloat()) * 100f).coerceIn(10f, 400f)
            if (lockAspect) {
              val linkedW =
                ((clampedH.toFloat() * safeBaseW.toFloat()) / safeBaseH.toFloat())
                  .roundToInt()
                  .coerceIn(
                    ImageResizerUpscalerEngine.MIN_EDGE_PX,
                    ImageResizerUpscalerEngine.MAX_EDGE_PX,
                  )
              widthText = linkedW.toString()
            }
          }
        },
        label = { Text("Height px") },
        singleLine = true,
        enabled = !isBusy,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        colors =
          OutlinedTextFieldDefaults.colors(
            focusedTextColor = StudioTextPrimary,
            unfocusedTextColor = StudioTextPrimary,
            focusedBorderColor = FigmaBlue,
            unfocusedBorderColor = StudioBorderStrong,
            focusedLabelColor = FigmaBlue,
            unfocusedLabelColor = StudioTextSecondary,
          ),
        modifier = Modifier.weight(1f).testTag("resize_height_input"),
      )
    }

    // Quality, Sharpness & Clarity Enhancement Sliders + Apply CTA
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = "Sharp ${(sharpness * 100).roundToInt()}%",
            style = MaterialTheme.typography.labelSmall,
            color = StudioTextSecondary,
            modifier = Modifier.width(64.dp),
          )
          Slider(
            value = sharpness,
            onValueChange = { sharpness = it },
            valueRange = 0f..1f,
            enabled = !isBusy,
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(thumbColor = AiViolet, activeTrackColor = AiViolet),
          )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = "Clarity ${(clarity * 100).roundToInt()}%",
            style = MaterialTheme.typography.labelSmall,
            color = StudioTextSecondary,
            modifier = Modifier.width(64.dp),
          )
          Slider(
            value = clarity,
            onValueChange = { clarity = it },
            valueRange = 0f..1f,
            enabled = !isBusy,
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(thumbColor = NpuEmerald, activeTrackColor = NpuEmerald),
          )
        }
      }

      Button(
        onClick = { onApply(targetW, targetH, sharpness, clarity) },
        enabled = !isBusy,
        colors =
          ButtonDefaults.buttonColors(
            containerColor = if (isDownscale) FigmaBlue else NpuEmerald,
          ),
        modifier = Modifier.height(48.dp).testTag("apply_resize_upscale_button"),
      ) {
        Text(
          text =
            when {
              isDownscale -> "Downscale (${effectivePct}%)"
              isUpscale -> "Upscale (${effectivePct}%)"
              else -> "Enhance 100%"
            },
          color = if (isDownscale) Color.White else Color.Black,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
        )
      }
    }
  }
}

