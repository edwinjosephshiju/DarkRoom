package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ai.model.AiModelId
import com.example.ai.model.ExecutionBackend
import com.example.ai.model.PotencyLevel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.studioDataStore: DataStore<Preferences> by preferencesDataStore("figpin_prefs")

data class StudioSettings(
  val backend: ExecutionBackend = ExecutionBackend.QNN_NPU,
  val potency: PotencyLevel = PotencyLevel.P2X,
  val preferredMattingModel: AiModelId = AiModelId.RMBG_1_4,
  val strictNpuNoFallback: Boolean = false,
  val smartSnapEnabled: Boolean = true,
)

class StudioPreferences(private val context: Context) {

  private object Keys {
    val BACKEND = stringPreferencesKey("execution_backend")
    val POTENCY = intPreferencesKey("potency_multiplier")
    val MATTING_MODEL = stringPreferencesKey("preferred_matting_model")
    val STRICT_NPU = booleanPreferencesKey("strict_npu_no_fallback")
    val SMART_SNAP = booleanPreferencesKey("smart_snap_enabled")
  }

  fun settingsFlow(
    defaultBackend: ExecutionBackend = ExecutionBackend.CPU_LOW_RAM,
  ): Flow<StudioSettings> =
    context.studioDataStore.data.map { prefs ->
      val storedBackend =
        prefs[Keys.BACKEND]?.let { runCatching { ExecutionBackend.valueOf(it) }.getOrNull() }
      val backend =
        if (storedBackend != null) {
          if (defaultBackend == ExecutionBackend.CPU_LOW_RAM &&
            (storedBackend == ExecutionBackend.QNN_NPU || storedBackend == ExecutionBackend.QNN_GPU)
          ) {
            ExecutionBackend.CPU_LOW_RAM
          } else {
            storedBackend
          }
        } else {
          defaultBackend
        }
      val potencyMult = prefs[Keys.POTENCY] ?: 2
      val potency = PotencyLevel.entries.find { it.multiplier == potencyMult } ?: PotencyLevel.P2X
      val matting =
        prefs[Keys.MATTING_MODEL]?.let { runCatching { AiModelId.valueOf(it) }.getOrNull() }
          ?.takeIf { it == AiModelId.RMBG_1_4 || it == AiModelId.U2NETP }
          ?: AiModelId.RMBG_1_4

      StudioSettings(
        backend = backend,
        potency = potency,
        preferredMattingModel = matting,
        strictNpuNoFallback = prefs[Keys.STRICT_NPU] ?: false,
        smartSnapEnabled = prefs[Keys.SMART_SNAP] ?: true,
      )
    }

  suspend fun setBackend(backend: ExecutionBackend) {
    context.studioDataStore.edit { it[Keys.BACKEND] = backend.name }
  }

  suspend fun setPotency(potency: PotencyLevel) {
    context.studioDataStore.edit { it[Keys.POTENCY] = potency.multiplier }
  }

  suspend fun setPreferredMattingModel(modelId: AiModelId) {
    context.studioDataStore.edit { it[Keys.MATTING_MODEL] = modelId.name }
  }

  suspend fun setStrictNpuNoFallback(enabled: Boolean) {
    context.studioDataStore.edit { it[Keys.STRICT_NPU] = enabled }
  }

  suspend fun setSmartSnapEnabled(enabled: Boolean) {
    context.studioDataStore.edit { it[Keys.SMART_SNAP] = enabled }
  }
}
