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
import dev.gitreel.app.data.remote.MarkdownBlockTranslator
import dev.gitreel.app.data.repo.AuthRepository
import dev.gitreel.app.data.repo.FeedRepository
import dev.gitreel.app.data.repo.SyncOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

@Immutable
data class SettingsUiState(
  val totalPoolCount: Int = 0,
  val watchLaterRepos: List<RepoCard> = emptyList(),
  val starredRepos: List<RepoCard> = emptyList(),
  val historyRepos: List<RepoCard> = emptyList(),
  val radars: List<CustomRadar> = emptyList(),
  val taste: TasteProfile = TasteProfile(),
  val blockedOwners: Set<String> = emptySet(),
  val blockedKeywords: Set<String> = emptySet(),
  val isSyncingPool: Boolean = false,
  val isTestingByok: Boolean = false,
  val statusMessage: String? = null,
)

class SettingsViewModel(
  private val feedRepository: FeedRepository,
  private val preferencesStore: PreferencesStore,
  private val authRepository: AuthRepository,
  private val onRadarsChanged: suspend () -> Unit,
  private val byokTranslator: MarkdownBlockTranslator? = null,
  private val syncPoolNow: (suspend () -> SyncOutcome)? = null,
) : ViewModel() {

  private val _uiState = MutableStateFlow(SettingsUiState())
  val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

  fun reload() {
    viewModelScope.launch {
      val allRepos = feedRepository.storage.getAllRepos()
      val allById = allRepos.associateBy { it.id }
      val laterIds = feedRepository.storage.getSavedIds("later")
      val starIds = feedRepository.storage.getSavedIds("starred")
      val seenOrdered = feedRepository.storage.getSeenMap().entries
        .sortedByDescending { it.value }
        .take(120)
        .mapNotNull { allById[it.key] }

      _uiState.update { cur ->
        cur.copy(
          totalPoolCount = allRepos.size,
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
  }

  fun setThemeMode(mode: ThemeMode) {
    viewModelScope.launch { preferencesStore.setThemeMode(mode) }
  }

  fun setParticleMode(mode: ParticleMode) {
    viewModelScope.launch { preferencesStore.setParticleMode(mode) }
  }

  fun setTierBias(value: Int) {
    viewModelScope.launch {
      preferencesStore.setTierBias(value)
      feedRepository.rebuildLoadedChannels()
    }
  }

  fun setExploreBias(value: Int) {
    viewModelScope.launch {
      preferencesStore.setExploreBias(value)
      feedRepository.rebuildLoadedChannels()
    }
  }

  fun setPreferChinese(prefer: Boolean) {
    viewModelScope.launch { preferencesStore.setPreferChinese(prefer) }
  }

  fun saveByokConfig(baseUrl: String, apiKey: String, model: String) {
    val cleanUrl = baseUrl.trim().trimEnd('/')
    if (cleanUrl.isNotEmpty() && !cleanUrl.startsWith("https://")) {
      _uiState.update { it.copy(statusMessage = "BYOK Base URL 必须以 https:// 开头") }
      return
    }
    viewModelScope.launch {
      preferencesStore.setByokConfig(ByokConfig(cleanUrl, apiKey, model))
      _uiState.update { it.copy(statusMessage = "BYOK 翻译配置已加密保存") }
    }
  }

  fun testByokConnection(baseUrl: String, apiKey: String, model: String) {
    val translator = byokTranslator ?: return
    val cfg = ByokConfig(baseUrl.trim().trimEnd('/'), apiKey.trim(), model.trim().ifBlank { "gpt-4o-mini" })
    if (!cfg.isConfigured) {
      _uiState.update { it.copy(statusMessage = "请先填写 https:// 开头的 Base URL 和 API Key") }
      return
    }
    viewModelScope.launch {
      _uiState.update { it.copy(isTestingByok = true, statusMessage = "正在测试 BYOK 翻译接口连通性…") }
      val res = translator.translateBlocks(listOf("Fast native Android GitHub discovery app."), cfg)
      _uiState.update {
        it.copy(
          isTestingByok = false,
          statusMessage = res.fold(
            onSuccess = { out -> "BYOK 测试成功：${out.firstOrNull().orEmpty().take(36)}" },
            onFailure = { err -> "BYOK 测试失败：${err.message ?: "连接异常"}" },
          ),
        )
      }
    }
  }

  fun saveNetworkConfig(workerUrl: String, shardBaseUrl: String) {
    val cleanWorker = workerUrl.trim().trimEnd('/')
    val cleanShard = shardBaseUrl.trim().trimEnd('/')
    if (cleanWorker.isNotEmpty() && !cleanWorker.startsWith("https://")) {
      _uiState.update { it.copy(statusMessage = "Worker 加速域名必须以 https:// 开头，否则不会生效") }
      return
    }
    if (cleanShard.isNotEmpty() && !cleanShard.startsWith("https://")) {
      _uiState.update { it.copy(statusMessage = "自定义分片源 URL 必须以 https:// 开头") }
      return
    }
    viewModelScope.launch {
      preferencesStore.setNetworkConfig(cleanWorker, cleanShard)
      _uiState.update { it.copy(statusMessage = "网络加速配置已保存") }
    }
  }

  fun triggerManualSync() {
    val syncer = syncPoolNow ?: return
    viewModelScope.launch {
      _uiState.update { it.copy(isSyncingPool = true, statusMessage = "正在从云端同步最新项目池…") }
      val outcome = syncer()
      if (outcome is SyncOutcome.Updated) {
        feedRepository.rebuildLoadedChannels()
      }
      val msg = when (outcome) {
        is SyncOutcome.Updated -> "同步成功：已更新 ${outcome.count} 个项目（版本 ${outcome.revision}）"
        is SyncOutcome.Skipped -> "当前已是最新云端分片（无需重复下载）"
        is SyncOutcome.Failed -> "同步失败：${outcome.reason}（可开启代理或配置 Worker）"
      }
      _uiState.update { it.copy(isSyncingPool = false, statusMessage = msg) }
      reload()
    }
  }

  fun saveCustomRadar(
    existingId: String?,
    title: String,
    language: String,
    topic: String,
    keyword: String,
    minStars: Int,
    maxStars: Int?,
  ) {
    if (title.isBlank()) return
    viewModelScope.launch {
      val radar = CustomRadar(
        id = existingId ?: "radar:${UUID.randomUUID().toString().take(8)}",
        title = title.trim(),
        language = language.trim().ifBlank { null },
        topic = topic.trim().ifBlank { null },
        keyword = keyword.trim().ifBlank { null },
        minStars = minStars.coerceAtLeast(0),
        maxStars = maxStars?.takeIf { it >= minStars },
      )
      feedRepository.storage.saveCustomRadar(radar)
      onRadarsChanged()
      feedRepository.rebuildLoadedChannels()
      reload()
      _uiState.update {
        it.copy(statusMessage = if (existingId == null) "已创建雷达「${radar.title}」" else "已更新雷达「${radar.title}」")
      }
    }
  }

  fun deleteRadar(id: String) {
    viewModelScope.launch {
      feedRepository.storage.deleteCustomRadar(id)
      onRadarsChanged()
      reload()
    }
  }

  fun removeTasteTag(kind: String, key: String) {
    viewModelScope.launch {
      feedRepository.removeTasteTag(kind, key)
      reload()
      _uiState.update { it.copy(statusMessage = "已移除口味标签 $key，首页推荐已更新") }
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
      feedRepository.rebuildLoadedChannels()
      reload()
    }
  }

  fun removeBlockedKeyword(keyword: String) {
    viewModelScope.launch {
      feedRepository.storage.removeBlock("keyword", keyword)
      feedRepository.rebuildLoadedChannels()
      reload()
    }
  }

  fun resetTaste() {
    viewModelScope.launch {
      feedRepository.storage.clearTasteProfile()
      feedRepository.rebuildLoadedChannels()
      reload()
      _uiState.update { it.copy(statusMessage = "已重置本机口味记录并刷新首页推荐") }
    }
  }

  fun signOut() {
    authRepository.signOut()
    _uiState.update { it.copy(statusMessage = "已退出 GitHub 账号") }
  }
}
