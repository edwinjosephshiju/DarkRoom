package com.example.ai.runtime

import android.content.Context
import android.net.Uri
import com.example.ai.model.AiModelId
import com.example.ai.model.ModelInstallStatus
import com.example.ai.model.ModelRegistryEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

class ModelManager(
  private val context: Context,
  private val runtimeProvider: OnnxQnnRuntimeProvider,
  private val onLog: (tag: String, message: String, isError: Boolean) -> Unit,
) {

  private val okHttpClient =
    OkHttpClient.Builder()
      .connectTimeout(30, TimeUnit.SECONDS)
      .readTimeout(120, TimeUnit.SECONDS)
      .followRedirects(true)
      .build()

  private val modelsDir: File by lazy {
    File(context.filesDir, "onnx_models").apply { if (!exists()) mkdirs() }
  }

  private val _models =
    MutableStateFlow(
      AiModelId.entries.associateWith { id -> ModelRegistryEntry(modelId = id) }
    )
  val models: StateFlow<Map<AiModelId, ModelRegistryEntry>> = _models.asStateFlow()

  init {
    refreshInstalledModels()
  }

  fun getModelFile(modelId: AiModelId): File = File(modelsDir, modelId.fileName)

  fun isModelReady(modelId: AiModelId): Boolean {
    val file = getModelFile(modelId)
    return file.exists() && file.length() >= modelId.minValidBytes
  }

  fun refreshInstalledModels() {
    _models.update { current ->
      current.mapValues { (id, entry) ->
        val file = getModelFile(id)
        if (file.exists() && file.length() >= id.minValidBytes) {
          val sizeMb = file.length() / (1024L * 1024L)
          val ctxReady = !id.supportsNpuContext || runtimeProvider.hasCompiledContext(id)
          entry.copy(
            status = ModelInstallStatus.READY,
            fileSizeMb = sizeMb,
            downloadProgress = 1f,
            npuContextReady = ctxReady,
            statusMessage =
              if (id.supportsNpuContext && ctxReady) "Ready ($sizeMb MB • NPU Cached)"
              else if (id.supportsNpuContext) "Ready ($sizeMb MB • Uncached)"
              else "Ready ($sizeMb MB • CPU Fast)",
          )
        } else if (entry.status == ModelInstallStatus.DOWNLOADING ||
          entry.status == ModelInstallStatus.COMPILING_NPU_CONTEXT
        ) {
          entry
        } else {
          entry.copy(
            status = ModelInstallStatus.NOT_INSTALLED,
            fileSizeMb = 0L,
            downloadProgress = 0f,
            npuContextReady = false,
            statusMessage = "Not downloaded (~${id.approxSizeMb} MB)",
          )
        }
      }
    }
  }

  suspend fun downloadModel(
    modelId: AiModelId,
    strictNoCpuFallback: Boolean = false,
  ): Boolean =
    withContext(Dispatchers.IO) {
      val destFile = getModelFile(modelId)
      val tempFile = File(modelsDir, "${modelId.fileName}.download")

      updateEntry(modelId) {
        it.copy(
          status = ModelInstallStatus.DOWNLOADING,
          downloadProgress = 0f,
          downloadSpeedText = "Connecting...",
          statusMessage = "Downloading from Hugging Face...",
        )
      }
      onLog("MODEL", "Starting download: ${modelId.displayName} (${modelId.downloadUrl})", false)

      try {
        val request = Request.Builder().url(modelId.downloadUrl).build()
        val response = okHttpClient.newCall(request).execute()
        if (!response.isSuccessful) {
          throw IllegalStateException("HTTP ${response.code}: ${response.message}")
        }
        val body = response.body ?: throw IllegalStateException("Empty HTTP body")
        val totalBytes = body.contentLength()
        var downloadedBytes = 0L
        val buffer = ByteArray(65536)
        var lastTime = System.currentTimeMillis()
        var lastBytes = 0L

        body.byteStream().use { input ->
          FileOutputStream(tempFile).use { output ->
            while (true) {
              if (!currentCoroutineContext().isActive) {
                tempFile.delete()
                updateEntry(modelId) {
                  it.copy(
                    status = ModelInstallStatus.NOT_INSTALLED,
                    statusMessage = "Download cancelled",
                  )
                }
                return@withContext false
              }
              val read = input.read(buffer)
              if (read == -1) break
              output.write(buffer, 0, read)
              downloadedBytes += read
              val now = System.currentTimeMillis()
              val delta = now - lastTime
              if (delta >= 400L) {
                val bps = ((downloadedBytes - lastBytes) * 1000L) / delta.coerceAtLeast(1L)
                val speedText =
                  if (bps >= 1024L * 1024L) {
                    String.format("%.1f MB/s", bps / (1024f * 1024f))
                  } else {
                    String.format("%d KB/s", bps / 1024L)
                  }
                val progress =
                  if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
                  else 0f
                updateEntry(modelId) {
                  it.copy(
                    downloadProgress = progress,
                    downloadSpeedText = speedText,
                    statusMessage = "${(progress * 100).toInt()}% ($speedText)",
                  )
                }
                lastTime = now
                lastBytes = downloadedBytes
              }
            }
          }
        }

        if (tempFile.length() < modelId.minValidBytes) {
          val kb = tempFile.length() / 1024L
          tempFile.delete()
          throw IllegalStateException("Downloaded file too small ($kb KB); check network/repo.")
        }

        if (destFile.exists()) destFile.delete()
        if (!tempFile.renameTo(destFile)) {
          throw IllegalStateException("Failed to finalize model file in app storage.")
        }

        onLog(
          "MODEL",
          "Downloaded ${modelId.displayName} (${destFile.length() / (1024 * 1024)} MB)",
          false,
        )

        if (modelId.supportsNpuContext) {
          compileNpuContextForModel(modelId, strictNoCpuFallback)
        } else {
          refreshInstalledModels()
        }
        true
      } catch (e: Throwable) {
        tempFile.delete()
        val msg = e.localizedMessage ?: e.javaClass.simpleName
        onLog("MODEL", "Download failed for ${modelId.displayName}: $msg", true)
        updateEntry(modelId) {
          it.copy(
            status = ModelInstallStatus.ERROR,
            statusMessage = "Download failed: $msg",
          )
        }
        false
      }
    }

  suspend fun importLocalModel(
    modelId: AiModelId,
    uri: Uri,
    strictNoCpuFallback: Boolean = false,
  ): Boolean =
    withContext(Dispatchers.IO) {
      val destFile = getModelFile(modelId)
      val tempFile = File(modelsDir, "${modelId.fileName}.import")
      updateEntry(modelId) {
        it.copy(
          status = ModelInstallStatus.DOWNLOADING,
          downloadProgress = 0.5f,
          statusMessage = "Importing local .onnx file...",
        )
      }
      try {
        context.contentResolver.openInputStream(uri)?.use { input ->
          FileOutputStream(tempFile).use { output -> input.copyTo(output, 65536) }
        } ?: throw IllegalStateException("Cannot open URI stream.")

        if (tempFile.length() < modelId.minValidBytes) {
          val mb = tempFile.length() / (1024L * 1024L)
          tempFile.delete()
          throw IllegalStateException("Selected .onnx is too small ($mb MB) for ${modelId.displayName}.")
        }
        if (destFile.exists()) destFile.delete()
        if (!tempFile.renameTo(destFile)) {
          throw IllegalStateException("Failed to move imported model into storage.")
        }
        onLog(
          "MODEL",
          "Imported local ${modelId.displayName} (${destFile.length() / (1024 * 1024)} MB)",
          false,
        )
        if (modelId.supportsNpuContext) {
          compileNpuContextForModel(modelId, strictNoCpuFallback)
        } else {
          refreshInstalledModels()
        }
        true
      } catch (e: Throwable) {
        tempFile.delete()
        val msg = e.localizedMessage ?: e.javaClass.simpleName
        onLog("MODEL", "Local import failed for ${modelId.displayName}: $msg", true)
        updateEntry(modelId) {
          it.copy(
            status = ModelInstallStatus.ERROR,
            statusMessage = "Import failed: $msg",
          )
        }
        false
      }
    }

  suspend fun compileNpuContextForModel(
    modelId: AiModelId,
    strictNoCpuFallback: Boolean = false,
  ): Boolean =
    withContext(Dispatchers.IO) {
      val file = getModelFile(modelId)
      if (!file.exists()) return@withContext false

      updateEntry(modelId) {
        it.copy(
          status = ModelInstallStatus.COMPILING_NPU_CONTEXT,
          statusMessage = "Optimizing HTP v73 context binary...",
        )
      }
      onLog("NPU", "Compiling external HTP v73 context binary for ${modelId.displayName}...", false)

      val result =
        runtimeProvider.compileNpuContext(
          modelId = modelId,
          sourceOnnxFile = file,
          enableFp16Precision = true,
          strictNoCpuFallback = strictNoCpuFallback,
        )

      if (result.isSuccess) {
        onLog("NPU", "Cached external HTP context for ${modelId.displayName}.", false)
      } else {
        val err = result.exceptionOrNull()?.localizedMessage ?: "Unsupported NPU ops"
        onLog(
          "NPU",
          "HTP context compile skipped for ${modelId.displayName} ($err); runtime fallback active.",
          false,
        )
      }
      refreshInstalledModels()
      result.isSuccess
    }

  suspend fun deleteModel(modelId: AiModelId) =
    withContext(Dispatchers.IO) {
      runtimeProvider.releaseActiveSession()
      getModelFile(modelId).delete()
      runtimeProvider.clearCompiledContext(modelId)
      onLog("MODEL", "Removed ${modelId.displayName} and its NPU cache.", false)
      refreshInstalledModels()
    }

  private fun updateEntry(modelId: AiModelId, transform: (ModelRegistryEntry) -> ModelRegistryEntry) {
    _models.update { current ->
      val existing = current[modelId] ?: ModelRegistryEntry(modelId)
      current + (modelId to transform(existing))
    }
  }
}
