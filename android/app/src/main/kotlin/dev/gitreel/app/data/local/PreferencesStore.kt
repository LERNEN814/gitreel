package dev.gitreel.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.gitreel.app.data.model.ByokConfig
import dev.gitreel.app.data.model.ParticleMode
import dev.gitreel.app.data.model.ThemeMode
import dev.gitreel.app.data.model.UserPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.gitReelDataStore: DataStore<Preferences> by preferencesDataStore(name = "gitreel_prefs")

class PreferencesStore(
  private val dataStore: DataStore<Preferences>,
  private val secretStore: KeystoreTokenStore? = null,
) {
  constructor(context: Context, secretStore: KeystoreTokenStore? = null) : this(
    dataStore = context.applicationContext.gitReelDataStore,
    secretStore = secretStore,
  )

  private object Keys {
    val THEME = stringPreferencesKey("theme_mode")
    val PARTICLE = stringPreferencesKey("particle_mode")
    val TIER_BIAS = intPreferencesKey("tier_bias")
    val EXPLORE_BIAS = intPreferencesKey("explore_bias")
    val WORKER_URL = stringPreferencesKey("worker_url")
    val SHARD_BASE_URL = stringPreferencesKey("shard_base_url")
    val GITHUB_CLIENT_ID = stringPreferencesKey("github_client_id")
    val BYOK_BASE_URL = stringPreferencesKey("byok_base_url")
    val BYOK_API_KEY_LEGACY = stringPreferencesKey("byok_api_key")
    val BYOK_MODEL = stringPreferencesKey("byok_model")
    val BYOK_UPDATED_AT = longPreferencesKey("byok_updated_at")
    val FOLLOWED_OWNERS = stringSetPreferencesKey("followed_owners")
    val ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
    val PREFER_CHINESE = booleanPreferencesKey("prefer_chinese")
  }

  val preferences: Flow<UserPreferences> = dataStore.data.map { p ->
    // Prefer Keystore-encrypted BYOK key; fall back to legacy plaintext only for migration read
    val apiKey = secretStore?.readByokApiKey() ?: p[Keys.BYOK_API_KEY_LEGACY].orEmpty()
    UserPreferences(
      themeMode = runCatching { ThemeMode.valueOf(p[Keys.THEME] ?: ThemeMode.DARK.name) }.getOrDefault(ThemeMode.DARK),
      particleMode = runCatching { ParticleMode.valueOf(p[Keys.PARTICLE] ?: ParticleMode.SUBTLE.name) }.getOrDefault(ParticleMode.SUBTLE),
      tierBias = (p[Keys.TIER_BIAS] ?: 2).coerceIn(0, 4),
      exploreBias = (p[Keys.EXPLORE_BIAS] ?: 2).coerceIn(0, 4),
      customWorkerUrl = p[Keys.WORKER_URL] ?: "",
      customShardBaseUrl = p[Keys.SHARD_BASE_URL] ?: "",
      githubClientId = p[Keys.GITHUB_CLIENT_ID] ?: "",
      byokConfig = ByokConfig(
        baseUrl = p[Keys.BYOK_BASE_URL] ?: "",
        apiKey = apiKey,
        model = p[Keys.BYOK_MODEL] ?: "gpt-4o-mini",
      ),
      onboardingCompleted = p[Keys.ONBOARDING_DONE] ?: false,
      preferChinese = p[Keys.PREFER_CHINESE] ?: true,
    )
  }

  suspend fun current(): UserPreferences = preferences.first()

  suspend fun setThemeMode(mode: ThemeMode) {
    dataStore.edit { it[Keys.THEME] = mode.name }
  }

  suspend fun setParticleMode(mode: ParticleMode) {
    dataStore.edit { it[Keys.PARTICLE] = mode.name }
  }

  suspend fun setTierBias(value: Int) {
    dataStore.edit { it[Keys.TIER_BIAS] = value.coerceIn(0, 4) }
  }

  suspend fun setExploreBias(value: Int) {
    dataStore.edit { it[Keys.EXPLORE_BIAS] = value.coerceIn(0, 4) }
  }

  suspend fun setNetworkConfig(workerUrl: String, shardBaseUrl: String) {
    dataStore.edit {
      it[Keys.WORKER_URL] = workerUrl.trim().trimEnd('/')
      it[Keys.SHARD_BASE_URL] = shardBaseUrl.trim().trimEnd('/')
    }
  }

  suspend fun setGithubClientId(clientId: String) {
    dataStore.edit { it[Keys.GITHUB_CLIENT_ID] = clientId.trim() }
  }

  suspend fun setByokConfig(config: ByokConfig) {
    secretStore?.saveByokApiKey(config.apiKey.trim())
    dataStore.edit {
      it[Keys.BYOK_BASE_URL] = config.baseUrl.trim().trimEnd('/')
      it.remove(Keys.BYOK_API_KEY_LEGACY)
      if (secretStore == null) {
        it[Keys.BYOK_API_KEY_LEGACY] = config.apiKey.trim()
      }
      it[Keys.BYOK_MODEL] = config.model.trim().ifBlank { "gpt-4o-mini" }
      it[Keys.BYOK_UPDATED_AT] = System.currentTimeMillis()
    }
  }

  suspend fun readFollowedOwners(): Set<String> =
    dataStore.data.first()[Keys.FOLLOWED_OWNERS]?.map { it.lowercase() }?.toSet() ?: emptySet()

  suspend fun saveFollowedOwners(owners: Set<String>) {
    dataStore.edit { it[Keys.FOLLOWED_OWNERS] = owners.map { o -> o.lowercase() }.toSet() }
  }

  suspend fun setOnboardingCompleted(done: Boolean) {
    dataStore.edit { it[Keys.ONBOARDING_DONE] = done }
  }

  suspend fun setPreferChinese(prefer: Boolean) {
    dataStore.edit { it[Keys.PREFER_CHINESE] = prefer }
  }
}
