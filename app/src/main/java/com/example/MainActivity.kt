package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ai.model.ModelInstallStatus
import com.example.ui.FigPinStudioViewModel
import com.example.ui.StudioTab
import com.example.ui.components.StudioHeaderBar
import com.example.ui.screens.CanvasEditorScreen
import com.example.ui.screens.EngineLogsScreen
import com.example.ui.screens.StudioWorkspaceScreen
import com.example.ui.theme.FigPinStudioTheme
import com.example.ui.theme.StudioBackground

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      FigPinStudioTheme {
        val viewModel: FigPinStudioViewModel = viewModel()
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val snackbarHostState = remember { SnackbarHostState() }
        val context = LocalContext.current

        val photoPickerLauncher =
          rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickVisualMedia(),
          ) { uri ->
            if (uri != null) {
              viewModel.importImageFromUri(uri)
            }
          }

        LaunchedEffect(uiState.snackbarMessage) {
          val msg = uiState.snackbarMessage
          if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
          }
        }

        // Handle back press from Canvas/Engine tabs back to Studio Workspace
        BackHandler(enabled = uiState.activeTab != StudioTab.WORKSPACE) {
          viewModel.selectTab(StudioTab.WORKSPACE)
        }

        val anyNpuReady =
          uiState.models.values.any {
            it.status == ModelInstallStatus.READY && it.modelId.supportsNpuContext
          }

        Scaffold(
          modifier = Modifier.fillMaxSize(),
          containerColor = StudioBackground,
          contentWindowInsets = WindowInsets.safeDrawing,
          snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        ) { innerPadding ->
          Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            StudioHeaderBar(
              activeTab = uiState.activeTab,
              backend = uiState.settings.backend,
              anyNpuModelReady = anyNpuReady,
              onSelectTab = viewModel::selectTab,
            )

            when (uiState.activeTab) {
              StudioTab.WORKSPACE ->
                StudioWorkspaceScreen(
                  uiState = uiState,
                  onPickImage = {
                    photoPickerLauncher.launch(
                      PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                  },
                  onSelectPotency = viewModel::setPotency,
                  onDeconstructLayers = viewModel::runAutoDeconstruction,
                  onOpenCanvasEditor = { layerId ->
                    if (layerId != null) viewModel.selectActiveLayer(layerId)
                    viewModel.selectTab(StudioTab.CANVAS)
                  },
                  onSaveLayerPng = viewModel::exportLayerPng,
                  onShareLayerPng = { layer ->
                    val intent =
                      viewModel.buildShareIntentForFile(
                        layer.filePath,
                        "image/png",
                        "Share ${layer.name}",
                      )
                    context.startActivity(intent)
                  },
                  onSavePsd = viewModel::exportPsdToDownloads,
                  onSharePsd = {
                    viewModel.buildAndSharePsd { intent -> context.startActivity(intent) }
                  },
                  onOpenEngineTab = { viewModel.selectTab(StudioTab.ENGINE) },
                )

              StudioTab.CANVAS ->
                CanvasEditorScreen(
                  uiState = uiState,
                  onPickImage = {
                    photoPickerLauncher.launch(
                      PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                  },
                  onSelectTool = viewModel::setActiveTool,
                  onSelectEraseMode = viewModel::setEraseMode,
                  onBrushRadiusChange = viewModel::setBrushRadius,
                  onToggleSmartSnap = viewModel::setSmartSnapEnabled,
                  onSelectIsolateSourceAction = viewModel::setIsolateSourceAction,
                  onRunBgRemoval = viewModel::runBgRemovalOnActiveLayer,
                  onCommitBrushStrokes = viewModel::commitBrushStrokes,
                  onCommitLassoErase = viewModel::commitLassoErase,
                  onCommitLassoIsolate = viewModel::commitLassoIsolate,
                  onUndo = viewModel::undo,
                  onRedo = viewModel::redo,
                  onToggleSplitCompare = viewModel::setSplitCompareEnabled,
                  onSplitPositionChange = viewModel::setSplitPosition,
                  onSelectLayer = viewModel::selectActiveLayer,
                  onToggleLayerVisibility = viewModel::toggleLayerVisibility,
                  onChangeLayerOpacity = viewModel::setLayerOpacity,
                  onDeleteLayer = viewModel::deleteLayer,
                  onExportPsd = viewModel::exportPsdToDownloads,
                  onSaveLayerPng = viewModel::exportLayerPng,
                  onApplyResizeUpscale = viewModel::applyResizeUpscale,
                )

              StudioTab.ENGINE ->
                EngineLogsScreen(
                  uiState = uiState,
                  onSelectBackend = viewModel::setBackend,
                  onSelectMattingModel = viewModel::setPreferredMattingModel,
                  onToggleStrictNpu = viewModel::setStrictNpuNoFallback,
                  onDownloadModel = viewModel::downloadModel,
                  onImportLocalModel = viewModel::importLocalModel,
                  onCompileNpuContext = viewModel::compileNpuContext,
                  onDeleteModel = viewModel::deleteModel,
                  onClearLogs = viewModel::clearLogs,
                )
            }
          }
        }
      }
    }
  }
}
