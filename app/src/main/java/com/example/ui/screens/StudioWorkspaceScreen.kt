package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.ai.model.AiModelId
import com.example.ai.model.LayerItem
import com.example.ai.model.ModelInstallStatus
import com.example.ai.model.PotencyLevel
import com.example.ai.model.ProcessingStage
import com.example.canvas.figPinCheckerboardBackground
import com.example.ui.StudioUiState
import com.example.ui.theme.AiViolet
import com.example.ui.theme.FigmaBlue
import com.example.ui.theme.GpuAmber
import com.example.ui.theme.NpuEmerald
import com.example.ui.theme.StudioBackground
import com.example.ui.theme.StudioBorderStrong
import com.example.ui.theme.StudioCardBorder
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import java.io.File

@Composable
fun StudioWorkspaceScreen(
  uiState: StudioUiState,
  onPickImage: () -> Unit,
  onSelectPotency: (PotencyLevel) -> Unit,
  onDeconstructLayers: () -> Unit,
  onOpenCanvasEditor: (layerId: String?) -> Unit,
  onSaveLayerPng: (LayerItem) -> Unit,
  onShareLayerPng: (LayerItem) -> Unit,
  onSavePsd: () -> Unit,
  onSharePsd: () -> Unit,
  onOpenEngineTab: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val mattingReady =
    uiState.models[AiModelId.RMBG_1_4]?.status == ModelInstallStatus.READY ||
      uiState.models[AiModelId.U2NETP]?.status == ModelInstallStatus.READY
  val miganReady = uiState.models[AiModelId.MIGAN_512]?.status == ModelInstallStatus.READY

  var previewLayer by remember { mutableStateOf<LayerItem?>(null) }

  Box(
    modifier = modifier.fillMaxSize().background(StudioBackground),
    contentAlignment = Alignment.TopCenter,
  ) {
    LazyColumn(
      modifier = Modifier.fillMaxSize().widthIn(max = 760.dp),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      // Optional banner if NPU ONNX models haven't been downloaded yet
      if (!mattingReady || !miganReady) {
        item {
          Surface(
            color = StudioSurfaceElevated,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, GpuAmber.copy(alpha = 0.4f)),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(12.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = "NPU Models Ready to Download",
                  style = MaterialTheme.typography.titleSmall,
                  color = GpuAmber,
                )
                Text(
                  text =
                    "Built-in OCR & Telea fill work immediately. Download RMBG-1.4, MI-GAN 512 & MobileSAM in Engine for full HTP v73 NPU quality.",
                  style = MaterialTheme.typography.bodySmall,
                  color = StudioTextSecondary,
                )
              }
              Spacer(modifier = Modifier.width(8.dp))
              OutlinedButton(
                onClick = onOpenEngineTab,
                border = BorderStroke(1.dp, GpuAmber.copy(alpha = 0.6f)),
                modifier = Modifier.height(48.dp).testTag("open_model_hub_button"),
              ) {
                Text("Models", color = GpuAmber)
              }
            }
          }
        }
      }

      // Source Image Card & Photo Picker
      item {
        Surface(
          color = StudioSurface,
          shape = RoundedCornerShape(14.dp),
          border = BorderStroke(1.dp, StudioCardBorder),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text =
                    uiState.sourceImageName.ifBlank { "Import Poster, Graphic, or Photo" },
                  style = MaterialTheme.typography.titleMedium,
                  color = StudioTextPrimary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text =
                    if (uiState.imageWidth > 0)
                      "${uiState.imageWidth}×${uiState.imageHeight} px • Software ARGB_8888"
                    else "Zero-permission Photo Picker • Local on-device processing",
                  style = MaterialTheme.typography.bodySmall,
                  color = StudioTextSecondary,
                )
              }
              Spacer(modifier = Modifier.width(8.dp))
              Button(
                onClick = onPickImage,
                colors = ButtonDefaults.buttonColors(containerColor = FigmaBlue),
                modifier = Modifier.height(48.dp).testTag("import_image_button"),
              ) {
                Icon(
                  imageVector = Icons.Filled.AddPhotoAlternate,
                  contentDescription = "Import Image",
                  modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (uiState.sourceImagePath == null) "Pick Image" else "Change")
              }
            }

            if (uiState.sourceImagePath != null) {
              Box(
                modifier =
                  Modifier.fillMaxWidth()
                    .height(190.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .border(1.dp, StudioBorderStrong, RoundedCornerShape(10.dp))
                    .figPinCheckerboardBackground()
                    .clickable { onOpenCanvasEditor(null) },
                contentAlignment = Alignment.Center,
              ) {
                AsyncImage(
                  model =
                    ImageRequest.Builder(context)
                      .data(File(uiState.sourceImagePath))
                      .memoryCacheKey(uiState.projectId)
                      .allowHardware(false)
                      .crossfade(true)
                      .build(),
                  contentDescription = "Source image preview",
                  contentScale = ContentScale.Fit,
                  modifier = Modifier.fillMaxSize().padding(8.dp),
                )
              }
            } else {
              Box(
                modifier =
                  Modifier.fillMaxWidth()
                    .height(150.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(StudioSurfaceElevated)
                    .border(1.dp, StudioBorderStrong, RoundedCornerShape(10.dp))
                    .clickable { onPickImage() },
                contentAlignment = Alignment.Center,
              ) {
                Column(
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Icon(
                    imageVector = Icons.Filled.Layers,
                    contentDescription = null,
                    tint = FigmaBlue,
                    modifier = Modifier.size(36.dp),
                  )
                  Text(
                    text = "Tap to load an image for NPU layer separation",
                    style = MaterialTheme.typography.bodyMedium,
                    color = StudioTextSecondary,
                  )
                }
              }
            }

            // Potency Rate Selector (1X..6X)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Icon(
                  imageVector = Icons.Filled.Tune,
                  contentDescription = null,
                  tint = AiViolet,
                  modifier = Modifier.size(16.dp),
                )
                Text(
                  text = "AI Potency Rate: ${uiState.settings.potency.description}",
                  style = MaterialTheme.typography.bodySmall,
                  color = StudioTextSecondary,
                )
              }
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                PotencyLevel.entries.forEach { level ->
                  val selected = level == uiState.settings.potency
                  Surface(
                    color = if (selected) AiViolet else StudioSurfaceElevated,
                    shape = RoundedCornerShape(8.dp),
                    border =
                      BorderStroke(1.dp, if (selected) AiViolet else StudioBorderStrong),
                    modifier =
                      Modifier.weight(1f)
                        .height(48.dp)
                        .clickable { onSelectPotency(level) }
                        .testTag("potency_${level.multiplier}x"),
                  ) {
                    Box(contentAlignment = Alignment.Center) {
                      Text(
                        text = "${level.multiplier}X",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) Color.White else StudioTextPrimary,
                      )
                    }
                  }
                }
              }
            }

            // Primary Deconstruct + Open Canvas buttons
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Button(
                onClick = onDeconstructLayers,
                enabled = uiState.sourceImagePath != null && !uiState.isPipelineRunning,
                colors = ButtonDefaults.buttonColors(containerColor = AiViolet),
                modifier =
                  Modifier.weight(1f).height(50.dp).testTag("deconstruct_layers_button"),
              ) {
                Icon(
                  imageVector = Icons.Filled.AutoAwesome,
                  contentDescription = null,
                  modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (uiState.isPipelineRunning) "Processing..." else "Deconstruct Layers")
              }

              OutlinedButton(
                onClick = { onOpenCanvasEditor(null) },
                enabled = uiState.layers.isNotEmpty(),
                border = BorderStroke(1.dp, StudioBorderStrong),
                modifier = Modifier.height(50.dp).testTag("open_canvas_button"),
              ) {
                Icon(
                  imageVector = Icons.Filled.Brush,
                  contentDescription = "Open Canvas Editor",
                  tint = FigmaBlue,
                  modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Canvas", color = StudioTextPrimary)
              }
            }
          }
        }
      }

      // Live 5-Stage Progress Card
      item {
        AnimatedVisibility(
          visible =
            uiState.isPipelineRunning ||
              uiState.pipelineProgress.stage != ProcessingStage.IDLE,
        ) {
          Surface(
            color = StudioSurface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, StudioCardBorder),
          ) {
            Column(
              modifier = Modifier.fillMaxWidth().padding(14.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = uiState.pipelineProgress.stage.label,
                  style = MaterialTheme.typography.titleSmall,
                  color =
                    when (uiState.pipelineProgress.stage) {
                      ProcessingStage.COMPLETED -> NpuEmerald
                      ProcessingStage.FAILED -> MaterialTheme.colorScheme.error
                      else -> FigmaBlue
                    },
                )
                Text(
                  text = "${(uiState.pipelineProgress.progress * 100).toInt()}%",
                  style = MaterialTheme.typography.labelSmall,
                  color = StudioTextPrimary,
                )
              }
              LinearProgressIndicator(
                progress = { uiState.pipelineProgress.progress },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                color =
                  if (uiState.pipelineProgress.stage == ProcessingStage.COMPLETED) NpuEmerald
                  else AiViolet,
                trackColor = StudioSurfaceElevated,
              )
              Text(
                text = uiState.pipelineProgress.description,
                style = MaterialTheme.typography.bodySmall,
                color = StudioTextSecondary,
              )
            }
          }
        }
      }

      // PSD Multi-Layer Export Bar
      if (uiState.layers.size > 1) {
        item {
          Surface(
            color = StudioSurfaceElevated,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, NpuEmerald.copy(alpha = 0.45f)),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(12.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = "Photoshop .PSD Project Ready",
                  style = MaterialTheme.typography.titleSmall,
                  color = StudioTextPrimary,
                )
                Text(
                  text = "${uiState.layers.size} RGBA layers • PackBits RLE binary PSD",
                  style = MaterialTheme.typography.bodySmall,
                  color = StudioTextSecondary,
                )
              }
              Button(
                onClick = onSavePsd,
                colors = ButtonDefaults.buttonColors(containerColor = NpuEmerald),
                modifier = Modifier.height(48.dp).testTag("export_psd_button"),
              ) {
                Icon(
                  imageVector = Icons.Filled.Download,
                  contentDescription = "Save PSD",
                  tint = Color.Black,
                  modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Save .PSD", color = Color.Black, fontWeight = FontWeight.Bold)
              }
              IconButton(onClick = onSharePsd, modifier = Modifier.testTag("share_psd_button")) {
                Icon(
                  imageVector = Icons.Filled.Share,
                  contentDescription = "Share PSD",
                  tint = StudioTextPrimary,
                )
              }
            }
          }
        }
      }

      // Layer Cards (Tap card or thumbnail to preview; quick actions below)
      items(uiState.layers, key = { "${it.id}_${it.version}" }) { layer ->
        LayerOutputCard(
          layer = layer,
          isActive = layer.id == uiState.activeLayerId,
          onPreviewLayer = { previewLayer = layer },
          onEditInCanvas = { onOpenCanvasEditor(layer.id) },
          onSavePng = { onSaveLayerPng(layer) },
          onSharePng = { onShareLayerPng(layer) },
        )
      }
    }
  }

  val layerToPreview = previewLayer
  if (layerToPreview != null) {
    LayerPreviewDialog(
      layer = layerToPreview,
      onDismiss = { previewLayer = null },
      onEditInCanvas = {
        previewLayer = null
        onOpenCanvasEditor(layerToPreview.id)
      },
      onSavePng = { onSaveLayerPng(layerToPreview) },
      onSharePng = { onShareLayerPng(layerToPreview) },
    )
  }
}

@Composable
private fun LayerOutputCard(
  layer: LayerItem,
  isActive: Boolean,
  onPreviewLayer: () -> Unit,
  onEditInCanvas: () -> Unit,
  onSavePng: () -> Unit,
  onSharePng: () -> Unit,
) {
  val context = LocalContext.current
  Surface(
    color = StudioSurface,
    shape = RoundedCornerShape(12.dp),
    border =
      BorderStroke(
        width = if (isActive) 1.5.dp else 1.dp,
        color = if (isActive) FigmaBlue else StudioCardBorder,
      ),
    modifier =
      Modifier.fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .clickable { onPreviewLayer() }
        .testTag("layer_card_${layer.id}"),
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Box(
          modifier =
            Modifier.size(76.dp)
              .clip(RoundedCornerShape(8.dp))
              .border(1.dp, StudioBorderStrong, RoundedCornerShape(8.dp))
              .figPinCheckerboardBackground(cellPx = 12f),
          contentAlignment = Alignment.Center,
        ) {
          AsyncImage(
            model =
              ImageRequest.Builder(context)
                .data(File(layer.filePath))
                .memoryCacheKey("${layer.id}_${layer.version}")
                .allowHardware(false)
                .build(),
            contentDescription = "${layer.name} thumbnail",
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().padding(4.dp),
          )
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(
            text = layer.name,
            style = MaterialTheme.typography.titleSmall,
            color = StudioTextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "${layer.width}×${layer.height} • ${layer.details}",
            style = MaterialTheme.typography.bodySmall,
            color = StudioTextSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Icon(
              imageVector = Icons.Filled.Visibility,
              contentDescription = null,
              tint = FigmaBlue,
              modifier = Modifier.size(13.dp),
            )
            Text(
              text = "Tap to preview layer",
              style = MaterialTheme.typography.labelSmall,
              color = FigmaBlue,
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(10.dp))
      HorizontalDivider(color = StudioCardBorder, thickness = 1.dp)
      Spacer(modifier = Modifier.height(6.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        LayerCardActionChip(
          icon = Icons.Filled.Visibility,
          label = "Preview",
          tint = StudioTextPrimary,
          onClick = onPreviewLayer,
          modifier = Modifier.weight(1f).testTag("preview_layer_${layer.id}"),
        )
        LayerCardActionChip(
          icon = Icons.Filled.Brush,
          label = "Edit",
          tint = FigmaBlue,
          onClick = onEditInCanvas,
          modifier = Modifier.weight(1f).testTag("edit_layer_${layer.id}"),
        )
        LayerCardActionChip(
          icon = Icons.Filled.Download,
          label = "Save",
          tint = NpuEmerald,
          onClick = onSavePng,
          modifier = Modifier.weight(1f).testTag("save_layer_${layer.id}"),
        )
        IconButton(
          onClick = onSharePng,
          modifier = Modifier.testTag("share_layer_${layer.id}"),
        ) {
          Icon(
            imageVector = Icons.Filled.Share,
            contentDescription = "Share ${layer.name} PNG",
            tint = StudioTextSecondary,
          )
        }
      }
    }
  }
}

@Composable
private fun LayerCardActionChip(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  label: String,
  tint: Color,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    color = StudioSurfaceElevated,
    shape = RoundedCornerShape(8.dp),
    border = BorderStroke(1.dp, StudioBorderStrong),
    modifier = modifier.height(48.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick),
  ) {
    Row(
      modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
      horizontalArrangement = Arrangement.Center,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        imageVector = icon,
        contentDescription = label,
        tint = tint,
        modifier = Modifier.size(16.dp),
      )
      Spacer(modifier = Modifier.width(5.dp))
      Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = StudioTextPrimary,
        maxLines = 1,
      )
    }
  }
}

@Composable
private fun LayerPreviewDialog(
  layer: LayerItem,
  onDismiss: () -> Unit,
  onEditInCanvas: () -> Unit,
  onSavePng: () -> Unit,
  onSharePng: () -> Unit,
) {
  val context = LocalContext.current
  var zoom by remember(layer.id, layer.version) { mutableFloatStateOf(1f) }
  var panOffset by remember(layer.id, layer.version) { mutableStateOf(Offset.Zero) }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(
      color = Color(0xFF0F0F12),
      modifier = Modifier.fillMaxSize().systemBarsPadding(),
    ) {
      Column(modifier = Modifier.fillMaxSize()) {
        // Preview Header
        Surface(
          color = StudioSurface,
          border = BorderStroke(1.dp, StudioCardBorder),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = layer.name,
                style = MaterialTheme.typography.titleMedium,
                color = StudioTextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = "${layer.width}×${layer.height} • ${layer.details} • ${(zoom * 100).toInt()}%",
                style = MaterialTheme.typography.bodySmall,
                color = StudioTextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            IconButton(
              onClick = {
                zoom = 1f
                panOffset = Offset.Zero
              },
              modifier = Modifier.testTag("preview_reset_zoom_button"),
            ) {
              Icon(
                imageVector = Icons.Filled.CenterFocusStrong,
                contentDescription = "Reset preview zoom",
                tint = StudioTextSecondary,
              )
            }
            IconButton(
              onClick = onDismiss,
              modifier = Modifier.testTag("close_layer_preview_button"),
            ) {
              Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "Close layer preview",
                tint = StudioTextPrimary,
              )
            }
          }
        }

        // Pinch-to-zoom & pan checkerboard viewport
        Box(
          modifier =
            Modifier.weight(1f)
              .fillMaxWidth()
              .clipToBounds()
              .figPinCheckerboardBackground(cellPx = 24f)
              .pointerInput(layer.id, layer.version) {
                detectTransformGestures { _, pan, gestureZoom, _ ->
                  zoom = (zoom * gestureZoom).coerceIn(0.6f, 8f)
                  panOffset += pan
                }
              },
          contentAlignment = Alignment.Center,
        ) {
          AsyncImage(
            model =
              ImageRequest.Builder(context)
                .data(File(layer.filePath))
                .memoryCacheKey("${layer.id}_${layer.version}_preview")
                .allowHardware(false)
                .build(),
            contentDescription = "${layer.name} full preview",
            contentScale = ContentScale.Fit,
            modifier =
              Modifier.fillMaxSize()
                .padding(16.dp)
                .graphicsLayer(
                  scaleX = zoom,
                  scaleY = zoom,
                  translationX = panOffset.x,
                  translationY = panOffset.y,
                ),
          )
        }

        // Preview Footer Actions
        Surface(
          color = StudioSurface,
          border = BorderStroke(1.dp, StudioCardBorder),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Button(
              onClick = onEditInCanvas,
              colors = ButtonDefaults.buttonColors(containerColor = FigmaBlue),
              modifier = Modifier.weight(1f).height(48.dp).testTag("preview_edit_canvas_button"),
            ) {
              Icon(
                imageVector = Icons.Filled.Brush,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text("Edit in Canvas")
            }
            OutlinedButton(
              onClick = onSavePng,
              border = BorderStroke(1.dp, StudioBorderStrong),
              modifier = Modifier.height(48.dp).testTag("preview_save_png_button"),
            ) {
              Icon(
                imageVector = Icons.Filled.Download,
                contentDescription = null,
                tint = NpuEmerald,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text("Save PNG", color = StudioTextPrimary)
            }
            IconButton(
              onClick = onSharePng,
              modifier = Modifier.testTag("preview_share_png_button"),
            ) {
              Icon(
                imageVector = Icons.Filled.Share,
                contentDescription = "Share PNG",
                tint = StudioTextPrimary,
              )
            }
          }
        }
      }
    }
  }
}

