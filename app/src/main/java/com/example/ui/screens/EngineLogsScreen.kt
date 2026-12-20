package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ai.model.AiModelId
import com.example.ai.model.ExecutionBackend
import com.example.ai.model.LogEntry
import com.example.ai.model.LogSeverity
import com.example.ai.model.ModelInstallStatus
import com.example.ai.model.ModelRegistryEntry
import com.example.ui.StudioUiState
import com.example.ui.theme.AiViolet
import com.example.ui.theme.ConsoleBackground
import com.example.ui.theme.EraseCoral
import com.example.ui.theme.FigmaBlue
import com.example.ui.theme.GpuAmber
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.NpuEmerald
import com.example.ui.theme.StudioBackground
import com.example.ui.theme.StudioBorderStrong
import com.example.ui.theme.StudioCardBorder
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioTextMuted
import com.example.ui.theme.StudioTextPrimary
import com.example.ui.theme.StudioTextSecondary

@Composable
fun EngineLogsScreen(
  uiState: StudioUiState,
  onSelectBackend: (ExecutionBackend) -> Unit,
  onSelectMattingModel: (AiModelId) -> Unit,
  onToggleStrictNpu: (Boolean) -> Unit,
  onDownloadModel: (AiModelId) -> Unit,
  onImportLocalModel: (AiModelId, Uri) -> Unit,
  onCompileNpuContext: (AiModelId) -> Unit,
  onDeleteModel: (AiModelId) -> Unit,
  onClearLogs: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var pendingImportModelId by remember { mutableStateOf<AiModelId?>(null) }
  val onnxPickerLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      val target = pendingImportModelId
      pendingImportModelId = null
      if (uri != null && target != null) {
        onImportLocalModel(target, uri)
      }
    }

  Box(
    modifier = modifier.fillMaxSize().background(StudioBackground),
    contentAlignment = Alignment.TopCenter,
  ) {
    LazyColumn(
      modifier = Modifier.fillMaxSize().widthIn(max = 760.dp),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      // Hardware Telemetry & Backend Switcher
      item {
        val hw = uiState.hardware
        Surface(
          color = StudioSurface,
          shape = RoundedCornerShape(14.dp),
          border = BorderStroke(1.dp, StudioCardBorder),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                imageVector = Icons.Filled.Memory,
                contentDescription = null,
                tint = NpuEmerald,
                modifier = Modifier.size(20.dp),
              )
              Column {
                Text(
                  text = "Snapdragon Hardware & Runtime",
                  style = MaterialTheme.typography.titleMedium,
                  color = StudioTextPrimary,
                )
                Text(
                  text =
                    if (hw != null)
                      "SoC: ${hw.socModel} • RAM: ${hw.availableRamMb}/${hw.totalRamMb} MB • ADSP: ${if (hw.adspPathReady) "Ready" else "Fallback"} • AGSL: ${if (hw.agslSupported) "120fps GPU" else "Canvas"}"
                    else "Detecting hardware...",
                  style = MaterialTheme.typography.labelSmall,
                  color = StudioTextSecondary,
                )
              }
            }

            // Execution Backend Selector
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              ExecutionBackend.entries.forEach { backend ->
                val selected = backend == uiState.settings.backend
                Surface(
                  color = if (selected) FigmaBlue else StudioSurfaceElevated,
                  shape = RoundedCornerShape(8.dp),
                  border =
                    BorderStroke(1.dp, if (selected) FigmaBlue else StudioBorderStrong),
                  modifier =
                    Modifier.weight(1f)
                      .height(48.dp)
                      .clickable { onSelectBackend(backend) }
                      .testTag("backend_${backend.name.lowercase()}"),
                ) {
                  Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 4.dp),
                  ) {
                    Text(
                      text = backend.shortBadge,
                      style = MaterialTheme.typography.labelMedium,
                      color = if (selected) Color.White else StudioTextPrimary,
                      maxLines = 1,
                    )
                  }
                }
              }
            }

            // Preferred Matting Preset
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "Matting Preset:",
                style = MaterialTheme.typography.bodySmall,
                color = StudioTextSecondary,
              )
              listOf(AiModelId.RMBG_1_4 to "RMBG-1.4 (Pro)", AiModelId.U2NETP to "U2NetP (5MB)")
                .forEach { (preset, label) ->
                  val sel = uiState.settings.preferredMattingModel == preset
                  Surface(
                    color = if (sel) AiViolet else StudioSurfaceElevated,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, if (sel) AiViolet else StudioBorderStrong),
                    modifier =
                      Modifier.weight(1f)
                        .height(48.dp)
                        .clickable { onSelectMattingModel(preset) },
                  ) {
                    Box(contentAlignment = Alignment.Center) {
                      Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (sel) Color.White else StudioTextSecondary,
                      )
                    }
                  }
                }
            }

            // Prefer Pure NPU / Sustained HTP verification toggle
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = "Force Pure NPU (Sustained HTP)",
                  style = MaterialTheme.typography.titleSmall,
                  color = StudioTextPrimary,
                )
                Text(
                  text =
                    if (hw?.adspPathReady == true)
                      "Prioritizes pure HTP v73 graph execution with safe hybrid/CPU fallback."
                    else
                      "No Hexagon HTP NPU detected on this device; safely runs on CPU Low-RAM.",
                  style = MaterialTheme.typography.bodySmall,
                  color = StudioTextSecondary,
                )
              }
              Switch(
                checked = uiState.settings.strictNpuNoFallback,
                onCheckedChange = onToggleStrictNpu,
                colors =
                  SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = NpuEmerald,
                  ),
                modifier = Modifier.testTag("strict_npu_switch"),
              )
            }
          }
        }
      }

      // On-Demand Hugging Face Model Hub
      item {
        Text(
          text = "On-Device ONNX Model Hub",
          style = MaterialTheme.typography.titleMedium,
          color = StudioTextPrimary,
        )
      }

      items(AiModelId.entries, key = { it.name }) { modelId ->
        val entry = uiState.models[modelId] ?: ModelRegistryEntry(modelId)
        ModelHubCard(
          entry = entry,
          onDownload = { onDownloadModel(modelId) },
          onImport = {
            pendingImportModelId = modelId
            onnxPickerLauncher.launch(arrayOf("*/*"))
          },
          onOptimizeNpu = { onCompileNpuContext(modelId) },
          onDelete = { onDeleteModel(modelId) },
        )
      }

      // Live Monospace Engine Console matching FigPin Desktop
      item {
        Surface(
          color = ConsoleBackground,
          shape = RoundedCornerShape(12.dp),
          border = BorderStroke(1.dp, StudioCardBorder),
        ) {
          Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "AI Engine Terminal Console (${uiState.logs.size})",
                style = MaterialTheme.typography.titleSmall,
                color = StudioTextPrimary,
              )
              TextButton(onClick = onClearLogs) {
                Text("Clear", color = StudioTextSecondary)
              }
            }
            Spacer(modifier = Modifier.height(6.dp))
            if (uiState.logs.isEmpty()) {
              Text(
                text = "> Waiting for pipeline or NPU events...",
                fontFamily = JetBrainsMonoFontFamily,
                style = MaterialTheme.typography.bodySmall,
                color = StudioTextMuted,
              )
            } else {
              Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                uiState.logs.takeLast(60).reversed().forEach { log ->
                  LogLineRow(log)
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ModelHubCard(
  entry: ModelRegistryEntry,
  onDownload: () -> Unit,
  onImport: () -> Unit,
  onOptimizeNpu: () -> Unit,
  onDelete: () -> Unit,
) {
  val id = entry.modelId
  val statusColor =
    when (entry.status) {
      ModelInstallStatus.READY -> NpuEmerald
      ModelInstallStatus.DOWNLOADING,
      ModelInstallStatus.COMPILING_NPU_CONTEXT -> FigmaBlue
      ModelInstallStatus.ERROR -> EraseCoral
      ModelInstallStatus.NOT_INSTALLED -> StudioTextSecondary
    }

  Surface(
    color = StudioSurface,
    shape = RoundedCornerShape(12.dp),
    border = BorderStroke(1.dp, StudioCardBorder),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = id.displayName,
            style = MaterialTheme.typography.titleSmall,
            color = StudioTextPrimary,
          )
          Text(
            text = "${id.roleTag} • ~${id.approxSizeMb} MB",
            style = MaterialTheme.typography.labelSmall,
            color = statusColor,
          )
        }
        Text(
          text = entry.statusMessage,
          style = MaterialTheme.typography.labelSmall,
          color = statusColor,
        )
      }

      Text(
        text = id.summary,
        style = MaterialTheme.typography.bodySmall,
        color = StudioTextSecondary,
      )

      if (
        entry.status == ModelInstallStatus.DOWNLOADING ||
          entry.status == ModelInstallStatus.COMPILING_NPU_CONTEXT
      ) {
        LinearProgressIndicator(
          progress = {
            if (entry.status == ModelInstallStatus.COMPILING_NPU_CONTEXT) 0.85f
            else entry.downloadProgress
          },
          modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
          color = FigmaBlue,
          trackColor = StudioSurfaceElevated,
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (entry.status != ModelInstallStatus.READY) {
          Button(
            onClick = onDownload,
            enabled =
              entry.status != ModelInstallStatus.DOWNLOADING &&
                entry.status != ModelInstallStatus.COMPILING_NPU_CONTEXT,
            colors = ButtonDefaults.buttonColors(containerColor = FigmaBlue),
            modifier = Modifier.weight(1f).height(48.dp).testTag("download_${id.name.lowercase()}"),
          ) {
            Icon(
              imageVector = Icons.Filled.Download,
              contentDescription = "Download ${id.displayName}",
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text("Download")
          }
        } else if (id.supportsNpuContext) {
          OutlinedButton(
            onClick = onOptimizeNpu,
            border =
              BorderStroke(
                1.dp,
                if (entry.npuContextReady) NpuEmerald.copy(alpha = 0.5f) else GpuAmber,
              ),
            modifier = Modifier.weight(1f).height(48.dp),
          ) {
            Icon(
              imageVector = Icons.Filled.Bolt,
              contentDescription = "Optimize for NPU",
              tint = if (entry.npuContextReady) NpuEmerald else GpuAmber,
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
              text = if (entry.npuContextReady) "Re-Optimize NPU" else "Optimize NPU",
              color = if (entry.npuContextReady) NpuEmerald else GpuAmber,
            )
          }
        }

        OutlinedButton(
          onClick = onImport,
          border = BorderStroke(1.dp, StudioBorderStrong),
          modifier = Modifier.height(48.dp).testTag("import_${id.name.lowercase()}"),
        ) {
          Icon(
            imageVector = Icons.Filled.FolderOpen,
            contentDescription = "Import local ONNX",
            tint = StudioTextPrimary,
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(4.dp))
          Text("Import", color = StudioTextPrimary)
        }

        if (entry.status == ModelInstallStatus.READY) {
          IconButton(onClick = onDelete) {
            Icon(
              imageVector = Icons.Filled.DeleteOutline,
              contentDescription = "Delete ${id.displayName}",
              tint = EraseCoral,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun LogLineRow(entry: LogEntry) {
  val tagColor =
    when (entry.severity) {
      LogSeverity.NPU -> NpuEmerald
      LogSeverity.WARN -> GpuAmber
      LogSeverity.ERROR -> EraseCoral
      LogSeverity.INFO -> FigmaBlue
    }
  Text(
    text = "${entry.timestamp} [${entry.tag}] ${entry.message}",
    fontFamily = JetBrainsMonoFontFamily,
    style = MaterialTheme.typography.bodySmall,
    color = tagColor,
  )
}
