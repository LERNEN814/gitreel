package dev.gitreel.app.ui.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.gitreel.app.data.local.PreferencesStore
import dev.gitreel.app.data.model.ByokConfig
import dev.gitreel.app.data.model.CustomRadar
import dev.gitreel.app.data.model.ParticleMode
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.model.TasteProfile
import dev.gitreel.app.data.model.ThemeMode
import dev.gitreel.app.data.repo.AuthRepository
import dev.gitreel.app.data.repo.FeedRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

@Immutable
data class SettingsUiState(
  val watchLaterRepos: List<RepoCard> = emptyList(),
  val starredRepos: List<RepoCard> = emptyList(),
  val historyRepos: List<RepoCard> = emptyList(),
  val radars: List<CustomRadar> = emptyList(),
  val taste: TasteProfile = TasteProfile(),
  val blockedOwners: Set<String> = emptySet(),
  val blockedKeywords: Set<String> = emptySet(),
  val statusMessage: String? = null,
)

class SettingsViewModel(
  private val feedRepository: FeedRepository,
  private val preferencesStore: PreferencesStore,
  private val authRepository: AuthRepository,
  private val onRadarsChanged: suspend () -> Unit,
) : ViewModel() {

  private val _uiState = MutableStateFlow(SettingsUiState())
  val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

  fun reload() {
    viewModelScope.launch {
      val allById = feedRepository.storage.getAllRepos().associateBy { it.id }
      val laterIds = feedRepository.storage.getSavedIds("later")
      val starIds = feedRepository.storage.getSavedIds("starred")
      val seenOrdered = feedRepository.storage.getSeenMap().entries
        .sortedByDescending { it.value }
        .take(120)
        .mapNotNull { allById[it.key] }

      _uiState.value = SettingsUiState(
        watchLaterRepos = laterIds.mapNotNull { allById[it] },
        starredRepos = starIds.mapNotNull { allById[it] },
        historyRepos = seenOrdered,
        radars = feedRepository.storage.getCustomRadars(),
        taste = feedRepository.storage.getTasteProfile(),
        blockedOwners = feedRepository.storage.getBlockedOwners(),
        blockedKeywords = feedRepository.storage.getBlockedKeywords(),
      )
    }
  }

  fun setThemeMode(mode: ThemeMode) {
    viewModelScope.launch { preferencesStore.setThemeMode(mode) }
  }

  fun setParticleMode(mode: ParticleMode) {
    viewModelScope.launch { preferencesStore.setParticleMode(mode) }
  }

  fun setTierBias(value: Int) {
    viewModelScope.launch { preferencesStore.setTierBias(value) }
  }

  fun setExploreBias(value: Int) {
    viewModelScope.launch { preferencesStore.setExploreBias(value) }
  }

  fun setPreferChinese(prefer: Boolean) {
    viewModelScope.launch { preferencesStore.setPreferChinese(prefer) }
  }

  fun saveByokConfig(baseUrl: String, apiKey: String, model: String) {
    viewModelScope.launch {
      preferencesStore.setByokConfig(ByokConfig(baseUrl, apiKey, model))
      _uiState.update { it.copy(statusMessage = "BYOK 翻译配置已保存") }
    }
  }

  fun saveNetworkConfig(workerUrl: String, shardBaseUrl: String) {
    viewModelScope.launch {
      preferencesStore.setNetworkConfig(workerUrl, shardBaseUrl)
      _uiState.update { it.copy(statusMessage = "网络加速配置已保存") }
    }
  }

  fun addCustomRadar(title: String, language: String, topic: String, keyword: String, minStars: Int, maxStars: Int?) {
    if (title.isBlank()) return
    viewModelScope.launch {
      val radar = CustomRadar(
        id = "radar:${UUID.randomUUID().toString().take(8)}",
        title = title.trim(),
        language = language.trim().ifBlank { null },
        topic = topic.trim().ifBlank { null },
        keyword = keyword.trim().ifBlank { null },
        minStars = minStars.coerceAtLeast(0),
        maxStars = maxStars?.takeIf { it >= minStars },
      )
      feedRepository.storage.saveCustomRadar(radar)
      onRadarsChanged()
      reload()
      _uiState.update { it.copy(statusMessage = "已创建雷达「${radar.title}」") }
    }
  }

  fun deleteRadar(id: String) {
    viewModelScope.launch {
      feedRepository.storage.deleteCustomRadar(id)
      onRadarsChanged()
      reload()
    }
  }

  fun addBlockedKeyword(keyword: String) {
    if (keyword.isBlank()) return
    viewModelScope.launch {
      feedRepository.blockKeyword(keyword.trim())
      reload()
    }
  }

  fun removeBlockedOwner(owner: String) {
    viewModelScope.launch {
      feedRepository.storage.removeBlock("owner", owner)
      reload()
    }
  }

  fun removeBlockedKeyword(keyword: String) {
    viewModelScope.launch {
      feedRepository.storage.removeBlock("keyword", keyword)
      reload()
    }
  }

  fun resetTaste() {
    viewModelScope.launch {
      feedRepository.storage.clearTasteProfile()
      reload()
      _uiState.update { it.copy(statusMessage = "已重置本机口味记录") }
    }
  }

  fun signOut() {
    authRepository.signOut()
    _uiState.update { it.copy(statusMessage = "已退出 GitHub 账号") }
  }
}
