package com.example.ai.runtime

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.system.Os
import android.util.Log
import com.example.ai.model.AiModelId
import com.example.ai.model.ExecutionBackend
import com.example.ai.model.HardwareCapabilities
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class OnnxQnnRuntimeProvider(private val context: Context) {

  companion object {
    private const val TAG = "FigPinNpuRuntime"
    // Bump whenever onnxruntime-android-qnn changes to invalidate stale HTP binaries
    private const val CACHE_SCHEMA_VERSION = "ort_1.29.0_htp_v73"
    private val adspInitialized = AtomicBoolean(false)
  }

  private val env: OrtEnvironment by lazy {
    ensureAdspLibraryPath()
    OrtEnvironment.getEnvironment()
  }

  // Enforces sequential heavy model execution within the 8 GB RAM budget
  private val sessionMutex = Mutex()
  private var activeSession: OrtSession? = null
  private var activeModelKey: String? = null

  // Lightweight MobileSAM mask decoder stays independent so lasso taps stay <25ms
  private val decoderMutex = Mutex()
  private var samDecoderSession: OrtSession? = null
  private var samDecoderPath: String? = null

  fun ensureAdspLibraryPath(): Boolean {
    if (!adspInitialized.compareAndSet(false, true)) return true
    val nativeDir = context.applicationInfo.nativeLibraryDir
    val adspPath = "$nativeDir;/odm/lib/rfsa/adsp;/vendor/lib/rfsa/adsp;/system/lib/rfsa/adsp;/dsp"
    return try {
      Os.setenv("ADSP_LIBRARY_PATH", adspPath, true)
      Log.i(TAG, "ADSP_LIBRARY_PATH set to: $adspPath")
      true
    } catch (e: Throwable) {
      Log.e(TAG, "Failed to set ADSP_LIBRARY_PATH; HTP NPU may fall back", e)
      false
    }
  }

  fun detectHardwareCapabilities(): HardwareCapabilities {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val memInfo = ActivityManager.MemoryInfo()
    am?.getMemoryInfo(memInfo)

    val soc =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Build.SOC_MODEL.orEmpty()
      } else {
        ""
      }
    val hw = Build.HARDWARE.orEmpty()
    val board = Build.BOARD.orEmpty()
    val manufacturer =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Build.SOC_MANUFACTURER.orEmpty()
      } else {
        ""
      }
    val combined = "$soc $hw $board $manufacturer".lowercase()
    val isSd8Gen2 =
      combined.contains("sm8550") ||
        combined.contains("kalama") ||
        combined.contains("8 gen 2")

    val adspOk = ensureAdspLibraryPath() && isQnnNpuSupported()
    return HardwareCapabilities(
      socModel = soc.ifBlank { hw.ifBlank { "arm64-v8a" } },
      hardwareName = board.ifBlank { Build.MODEL },
      totalRamMb = memInfo.totalMem / (1024L * 1024L),
      availableRamMb = memInfo.availMem / (1024L * 1024L),
      isSnapdragon8Gen2 = isSd8Gen2,
      adspPathReady = adspOk,
      agslSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
    )
  }

  fun isQualcommHardware(): Boolean {
    val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL.orEmpty() else ""
    val mfg =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MANUFACTURER.orEmpty()
      else ""
    val hw = Build.HARDWARE.orEmpty()
    val board = Build.BOARD.orEmpty()
    val combined = "$soc $mfg $hw $board".lowercase()
    if (
      combined.contains("ranchu") ||
        combined.contains("goldfish") ||
        combined.contains("cutf_cvm")
    ) {
      return false
    }
    return combined.contains("qcom") ||
      combined.contains("qualcomm") ||
      combined.contains("qti") ||
      combined.contains("sm8") ||
      combined.contains("sm7") ||
      combined.contains("kalama") ||
      combined.contains("pineapple") ||
      combined.contains("taro") ||
      combined.contains("lahaina")
  }

  fun isQnnNpuSupported(): Boolean {
    val qnnHtp = File(context.applicationInfo.nativeLibraryDir, "libQnnHtp.so")
    if (!qnnHtp.exists()) return false
    val hasAdspRpc =
      File("/dev/adsprpc-smd").exists() ||
        File("/dev/adsprpc-smd-secure").exists() ||
        File("/vendor/lib64/libcdsprpc.so").exists() ||
        File("/system/vendor/lib64/libcdsprpc.so").exists() ||
        File("/system/lib64/libcdsprpc.so").exists()
    return hasAdspRpc || isQualcommHardware()
  }

  fun isQnnGpuSupported(): Boolean {
    val qnnGpu = File(context.applicationInfo.nativeLibraryDir, "libQnnGpu.so")
    if (!qnnGpu.exists()) return false
    val hasAdrenoEgl =
      File("/vendor/lib64/egl/libGLESv2_adreno.so").exists() ||
        File("/system/vendor/lib64/egl/libGLESv2_adreno.so").exists()
    return hasAdrenoEgl || isQualcommHardware()
  }

  fun resolveEffectiveBackend(
    requested: ExecutionBackend,
    strictNoCpuFallback: Boolean = false,
  ): ExecutionBackend {
    return when (requested) {
      ExecutionBackend.QNN_NPU ->
        when {
          isQnnNpuSupported() -> ExecutionBackend.QNN_NPU
          !strictNoCpuFallback && isQnnGpuSupported() -> ExecutionBackend.QNN_GPU
          isQnnGpuSupported() -> ExecutionBackend.QNN_GPU
          else -> ExecutionBackend.CPU_LOW_RAM
        }
      ExecutionBackend.QNN_GPU ->
        if (isQnnGpuSupported()) ExecutionBackend.QNN_GPU else ExecutionBackend.CPU_LOW_RAM
      ExecutionBackend.CPU_LOW_RAM -> ExecutionBackend.CPU_LOW_RAM
    }
  }

  private fun contextCacheDir(): File {
    val root = File(context.filesDir, "qnn_cache/$CACHE_SCHEMA_VERSION")
    if (!root.exists()) root.mkdirs()
    File(context.filesDir, "qnn_cache").listFiles()?.forEach { child ->
      if (child.isDirectory && child.name != CACHE_SCHEMA_VERSION) {
        child.deleteRecursively()
      }
    }
    return root
  }

  fun getCompiledContextFile(modelId: AiModelId): File =
    File(contextCacheDir(), "${modelId.name.lowercase()}_ctx.onnx")

  fun getCompiledContextBinFile(modelId: AiModelId): File =
    File(contextCacheDir(), "${modelId.name.lowercase()}_ctx.bin")

  fun hasCompiledContext(modelId: AiModelId): Boolean {
    val ctx = getCompiledContextFile(modelId)
    return ctx.exists() && ctx.length() > 0L
  }

  fun clearCompiledContext(modelId: AiModelId) {
    getCompiledContextFile(modelId).delete()
    getCompiledContextBinFile(modelId).delete()
    contextCacheDir().listFiles()?.forEach { file ->
      if (file.name.startsWith(modelId.name.lowercase())) {
        file.delete()
      }
    }
  }

  /**
   * One-time post-download "Optimize for NPU" pass. Generates a lightweight _ctx.onnx wrapper +
   * external .bin cache (ep.context_embed_mode=0) for instant future loads.
   */
  suspend fun compileNpuContext(
    modelId: AiModelId,
    sourceOnnxFile: File,
    enableFp16Precision: Boolean = true,
    strictNoCpuFallback: Boolean = false,
  ): Result<File> =
    sessionMutex.withLock {
      if (!modelId.supportsNpuContext) {
        return@withLock Result.failure(
          IllegalArgumentException("${modelId.displayName} runs on CPU session.")
        )
      }
      if (!isQnnNpuSupported()) {
        return@withLock Result.failure(
          UnsupportedOperationException(
            "Hexagon HTP NPU not present on this device; CPU execution will be used."
          )
        )
      }
      releaseActiveSessionLocked()
      clearCompiledContext(modelId)
      val ctxFile = getCompiledContextFile(modelId)

      val options =
        buildBaseLowRamOptions().apply {
          setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
          addConfigEntry("ep.context_enable", "1")
          addConfigEntry("ep.context_embed_mode", "0")
          addConfigEntry("ep.context_file_path", ctxFile.absolutePath)
          if (strictNoCpuFallback) {
            addConfigEntry("session.disable_cpu_ep_fallback", "1")
          }
          addQnn(buildHtpProviderOptions(enableFp16Precision, highSustained = false))
        }

      return@withLock try {
        options.use { opts -> env.createSession(sourceOnnxFile.absolutePath, opts).close() }
        if (ctxFile.exists() && ctxFile.length() > 0L) {
          Result.success(ctxFile)
        } else {
          Result.failure(IllegalStateException("QNN context binary was not emitted for $modelId"))
        }
      } catch (e: Throwable) {
        clearCompiledContext(modelId)
        Result.failure(e)
      }
    }

  /**
   * Acquires the single active OrtSession for [modelId], automatically unloading any previously
   * loaded heavy model first to protect the 8 GB unified memory budget.
   */
  suspend fun <T> withModelSession(
    modelId: AiModelId,
    modelFile: File,
    backend: ExecutionBackend,
    enableFp16Precision: Boolean = true,
    sustainedPass: Boolean = false,
    strictNoCpuFallback: Boolean = false,
    block: (OrtEnvironment, OrtSession) -> T,
  ): T =
    sessionMutex.withLock {
      val effectiveBackend = resolveEffectiveBackend(backend, strictNoCpuFallback)
      val targetKey = "$modelId:$effectiveBackend:$sustainedPass:$strictNoCpuFallback"
      if (activeModelKey != targetKey || activeSession == null) {
        releaseActiveSessionLocked()
        activeSession =
          createSessionLocked(
            modelId = modelId,
            modelFile = modelFile,
            backend = effectiveBackend,
            enableFp16Precision = enableFp16Precision,
            sustainedPass = sustainedPass,
            strictNoCpuFallback = strictNoCpuFallback,
          )
        activeModelKey = targetKey
      }
      block(env, checkNotNull(activeSession))
    }

  /**
   * Keeps the tiny MobileSAM Mask Decoder (~16 MB) in a standalone lightweight CPU session so
   * interactive lasso taps complete under 25 ms without tearing down the active HTP context.
   */
  suspend fun <T> withMobileSamDecoderSession(
    decoderFile: File,
    block: (OrtEnvironment, OrtSession) -> T,
  ): T =
    decoderMutex.withLock {
      if (samDecoderSession == null || samDecoderPath != decoderFile.absolutePath) {
        releaseSamDecoderLocked()
        samDecoderSession =
          OrtSession.SessionOptions().use { opts ->
            opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            opts.setIntraOpNumThreads(4)
            opts.setCPUArenaAllocator(false)
            env.createSession(decoderFile.absolutePath, opts)
          }
        samDecoderPath = decoderFile.absolutePath
      }
      block(env, checkNotNull(samDecoderSession))
    }

  suspend fun releaseActiveSession() = sessionMutex.withLock { releaseActiveSessionLocked() }

  suspend fun releaseAll() {
    sessionMutex.withLock { releaseActiveSessionLocked() }
    decoderMutex.withLock { releaseSamDecoderLocked() }
  }

  private fun releaseActiveSessionLocked() {
    try {
      activeSession?.close()
    } catch (e: Throwable) {
      Log.w(TAG, "Error closing OrtSession", e)
    } finally {
      activeSession = null
      activeModelKey = null
    }
  }

  private fun releaseSamDecoderLocked() {
    try {
      samDecoderSession?.close()
    } catch (e: Throwable) {
      Log.w(TAG, "Error closing MobileSAM decoder session", e)
    } finally {
      samDecoderSession = null
      samDecoderPath = null
    }
  }

  private fun createSessionLocked(
    modelId: AiModelId,
    modelFile: File,
    backend: ExecutionBackend,
    enableFp16Precision: Boolean,
    sustainedPass: Boolean,
    strictNoCpuFallback: Boolean,
  ): OrtSession {
    val cachedCtx = getCompiledContextFile(modelId)
    val useCachedContext =
      backend == ExecutionBackend.QNN_NPU && modelId.supportsNpuContext && cachedCtx.exists()
    val pathToLoad = if (useCachedContext) cachedCtx.absolutePath else modelFile.absolutePath

    fun openWithQnn(enforceNoCpuEpFallback: Boolean): OrtSession {
      val options =
        buildBaseLowRamOptions().apply {
          // Mandatory NO_OPT when loading precompiled QNN EPContext wrappers
          setOptimizationLevel(
            if (useCachedContext) OrtSession.SessionOptions.OptLevel.NO_OPT
            else OrtSession.SessionOptions.OptLevel.BASIC_OPT
          )

          if (enforceNoCpuEpFallback && backend != ExecutionBackend.CPU_LOW_RAM) {
            addConfigEntry("session.disable_cpu_ep_fallback", "1")
          }

          when (backend) {
            ExecutionBackend.QNN_NPU -> {
              addQnn(
                buildHtpProviderOptions(
                  enableFp16Precision = enableFp16Precision,
                  highSustained = sustainedPass || strictNoCpuFallback,
                )
              )
            }
            ExecutionBackend.QNN_GPU -> {
              addQnn(
                mapOf(
                  "backend_path" to resolveQnnBackendPath("libQnnGpu.so"),
                  "qnn_context_priority" to "high",
                )
              )
            }
            ExecutionBackend.CPU_LOW_RAM -> {
              setIntraOpNumThreads(2)
              setInterOpNumThreads(1)
            }
          }
        }
      return options.use { opts -> env.createSession(pathToLoad, opts) }
    }

    if (strictNoCpuFallback && backend != ExecutionBackend.CPU_LOW_RAM) {
      return try {
        openWithQnn(enforceNoCpuEpFallback = true)
      } catch (e: Throwable) {
        Log.w(
          TAG,
          "Pure QNN partitioning failed for $modelId (${e.localizedMessage}); retrying hybrid QNN+CPU graph.",
        )
        openWithQnn(enforceNoCpuEpFallback = false)
      }
    }
    return openWithQnn(enforceNoCpuEpFallback = false)
  }

  private fun buildBaseLowRamOptions(): OrtSession.SessionOptions =
    OrtSession.SessionOptions().apply {
      setCPUArenaAllocator(false)
      setMemoryPatternOptimization(false)
    }

  private fun resolveQnnBackendPath(libName: String): String {
    val fullFile = File(context.applicationInfo.nativeLibraryDir, libName)
    return if (fullFile.exists()) fullFile.absolutePath else libName
  }

  private fun buildHtpProviderOptions(
    enableFp16Precision: Boolean,
    highSustained: Boolean,
  ): Map<String, String> =
    buildMap {
      put("backend_path", resolveQnnBackendPath("libQnnHtp.so"))
      val soc =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL.orEmpty().lowercase()
        else ""
      val board = Build.BOARD.orEmpty().lowercase()
      if (soc.contains("sm8550") || board.contains("kalama")) {
        put("htp_arch", "73")
      }
      put(
        "htp_performance_mode",
        if (highSustained) "sustained_high_performance" else "burst",
      )
      put("enable_htp_fp16_precision", if (enableFp16Precision) "1" else "0")
      put("qnn_context_priority", "high")
    }
}
