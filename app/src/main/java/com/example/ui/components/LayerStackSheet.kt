package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.ai.model.LayerItem
import com.example.canvas.figPinCheckerboardBackground
import com.example.ui.theme.EraseCoral
import com.example.ui.theme.FigmaBlue
import com.example.ui.theme.NpuEmerald
import com.example.ui.theme.StudioBorderStrong
import com.example.ui.theme.StudioCardBorder
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LayerStackSheet(
  layers: List<LayerItem>,
  activeLayerId: String?,
  onSelectLayer: (String) -> Unit,
  onToggleVisibility: (String) -> Unit,
  onChangeOpacity: (String, Float) -> Unit,
  onDeleteLayer: (String) -> Unit,
  onExportPsd: () -> Unit,
  onSaveLayerPng: (LayerItem) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val context = LocalContext.current

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = StudioSurface,
    contentColor = StudioTextPrimary,
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column {
          Text(
            text = "Layer Stack (${layers.size})",
            style = MaterialTheme.typography.titleMedium,
            color = StudioTextPrimary,
          )
          Text(
            text = "Tap a layer to target brush, lasso, or BG remover",
            style = MaterialTheme.typography.bodySmall,
            color = StudioTextSecondary,
          )
        }
        Button(
          onClick = {
            onExportPsd()
            onDismiss()
          },
          colors = ButtonDefaults.buttonColors(containerColor = NpuEmerald),
          modifier = Modifier.height(48.dp),
        ) {
          Icon(
            imageVector = Icons.Filled.Download,
            contentDescription = "Export PSD",
            tint = Color.Black,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(4.dp))
          Text(".PSD", color = Color.Black)
        }
      }

      LazyColumn(
        modifier = Modifier.fillMaxWidth().height(340.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        // Show top-most layer first like Photoshop / Figma
        items(layers.reversed(), key = { "${it.id}_${it.version}" }) { layer ->
          val isSelected = layer.id == activeLayerId
          Surface(
            color = if (isSelected) StudioSurfaceElevated else Color(0xFF131317),
            shape = RoundedCornerShape(10.dp),
            border =
              BorderStroke(
                width = if (isSelected) 1.5.dp else 1.dp,
                color = if (isSelected) FigmaBlue else StudioCardBorder,
              ),
            modifier = Modifier.fillMaxWidth().clickable { onSelectLayer(layer.id) },
          ) {
            Column(
              modifier = Modifier.fillMaxWidth().padding(10.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Box(
                  modifier =
                    Modifier.size(44.dp)
                      .clip(RoundedCornerShape(6.dp))
                      .border(1.dp, StudioBorderStrong, RoundedCornerShape(6.dp))
                      .figPinCheckerboardBackground(cellPx = 8f),
                ) {
                  AsyncImage(
                    model =
                      ImageRequest.Builder(context)
                        .data(File(layer.filePath))
                        .memoryCacheKey("${layer.id}_${layer.version}")
                        .allowHardware(false)
                        .build(),
                    contentDescription = layer.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(44.dp),
                  )
                }

                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = layer.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = StudioTextPrimary,
                    maxLines = 1,
                  )
                  Text(
                    text = layer.details,
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioTextSecondary,
                    maxLines = 1,
                  )
                }

                IconButton(onClick = { onToggleVisibility(layer.id) }) {
                  Icon(
                    imageVector =
                      if (layer.visible) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                    contentDescription = if (layer.visible) "Hide layer" else "Show layer",
                    tint = if (layer.visible) FigmaBlue else StudioTextSecondary,
                  )
                }

                IconButton(onClick = { onSaveLayerPng(layer) }) {
                  Icon(
                    imageVector = Icons.Filled.Download,
                    contentDescription = "Save PNG",
                    tint = StudioTextPrimary,
                  )
                }

                if (layers.size > 1) {
                  IconButton(onClick = { onDeleteLayer(layer.id) }) {
                    Icon(
                      imageVector = Icons.Filled.DeleteOutline,
                      contentDescription = "Delete layer",
                      tint = EraseCoral,
                    )
                  }
                }
              }

              if (isSelected) {
                Row(
                  modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Text(
                    text = "Opacity ${(layer.opacity * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = StudioTextSecondary,
                  )
                  Slider(
                    value = layer.opacity,
                    onValueChange = { onChangeOpacity(layer.id, it) },
                    modifier = Modifier.weight(1f),
                    colors =
                      SliderDefaults.colors(
                        thumbColor = FigmaBlue,
                        activeTrackColor = FigmaBlue,
                      ),
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}
