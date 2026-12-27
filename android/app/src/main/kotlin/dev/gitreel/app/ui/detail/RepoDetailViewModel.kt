package dev.gitreel.app.ui.detail

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.gitreel.app.data.model.ByokConfig
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.remote.MarkdownBlockTranslator
import dev.gitreel.app.data.remote.MarkdownSegmenter
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class RepoDetailUiState(
  val repo: RepoCard? = null,
  val originalMarkdown: String = "",
  val chineseMarkdown: String? = null,
  val chineseSourceLabel: String? = null, // "官方中文 README" | "BYOK 翻译"
  val showingChinese: Boolean = false,
  val isLoadingReadme: Boolean = false,
  val isTranslating: Boolean = false,
  val notice: String? = null,
) {
  val displayedMarkdown: String
    get() = if (showingChinese && !chineseMarkdown.isNullOrBlank()) chineseMarkdown else originalMarkdown
}

class RepoDetailViewModel(
  private val fetchReadme: suspend (fullName: String, branch: String, chineseOnly: Boolean) -> String?,
  private val readCache: suspend (fullName: String, lang: String) -> String?,
  private val writeCache: suspend (fullName: String, lang: String, content: String) -> Unit,
  private val translator: MarkdownBlockTranslator,
  private val byokConfigProvider: suspend () -> ByokConfig,
) : ViewModel() {

  private val _uiState = MutableStateFlow(RepoDetailUiState())
  val uiState: StateFlow<RepoDetailUiState> = _uiState.asStateFlow()

  private var loadJob: Job? = null
  private var translateJob: Job? = null
  private var activeGeneration = 0L

  fun openRepo(repo: RepoCard) {
    loadJob?.cancel()
    translateJob?.cancel()
    val gen = ++activeGeneration
    _uiState.value = RepoDetailUiState(repo = repo, isLoadingReadme = true)

    loadJob = viewModelScope.launch {
      val cachedOrig = readCache(repo.fullName, "orig")
      val orig = cachedOrig ?: fetchReadme(repo.fullName, repo.defaultBranch, false).orEmpty().also {
        if (it.isNotBlank()) writeCache(repo.fullName, "orig", it)
      }
      if (gen != activeGeneration) return@launch
      _uiState.update {
        it.copy(
          originalMarkdown = orig,
          isLoadingReadme = false,
        )
      }
    }
  }

  fun dismiss() {
    activeGeneration++
    loadJob?.cancel()
    translateJob?.cancel()
    _uiState.value = RepoDetailUiState()
  }

  fun toggleChineseReadme() {
    val cur = _uiState.value
    val repo = cur.repo ?: return
    if (cur.showingChinese) {
      translateJob?.cancel()
      _uiState.update { it.copy(showingChinese = false, isTranslating = false, notice = null) }
      return
    }
    if (!cur.chineseMarkdown.isNullOrBlank()) {
      _uiState.update { it.copy(showingChinese = true, notice = null) }
      return
    }

    translateJob?.cancel()
    val gen = activeGeneration
    _uiState.update { it.copy(isTranslating = true, notice = null) }

    translateJob = viewModelScope.launch {
      // 1. Native zh README cache or remote fetch
      val nativeCached = readCache(repo.fullName, "zh_native")
      val nativeZh = nativeCached ?: fetchReadme(repo.fullName, repo.defaultBranch, true)?.also {
        if (it.isNotBlank()) writeCache(repo.fullName, "zh_native", it)
      }
      if (gen != activeGeneration) return@launch
      if (!nativeZh.isNullOrBlank()) {
        _uiState.update {
          it.copy(
            chineseMarkdown = nativeZh,
            chineseSourceLabel = "官方中文 README",
            showingChinese = true,
            isTranslating = false,
          )
        }
        return@launch
      }

      // 2. Cached BYOK translation
      val byokCached = readCache(repo.fullName, "zh_byok")
      if (gen != activeGeneration) return@launch
      if (!byokCached.isNullOrBlank()) {
        _uiState.update {
          it.copy(
            chineseMarkdown = byokCached,
            chineseSourceLabel = "BYOK 翻译（缓存）",
            showingChinese = true,
            isTranslating = false,
          )
        }
        return@launch
      }

      // 3. On-demand BYOK OpenAI-compatible block translation (fenced code untouched)
      val config = byokConfigProvider()
      if (!config.isConfigured) {
        if (gen != activeGeneration) return@launch
        _uiState.update {
          it.copy(
            isTranslating = false,
            notice = "该仓库无官方中文 README，可在「设置 → BYOK 翻译」填入 API Key 开启按需中译",
          )
        }
        return@launch
      }

      val orig = _uiState.value.originalMarkdown
      if (orig.isBlank()) {
        if (gen != activeGeneration) return@launch
        _uiState.update { it.copy(isTranslating = false, notice = "暂无 README 可翻译") }
        return@launch
      }

      val segments = MarkdownSegmenter.split(orig)
      val proseBlocks = segments.filter { it.translatable }.map { it.text }
      val result = translator.translateBlocks(proseBlocks, config)
      if (gen != activeGeneration) return@launch

      result.onSuccess { translated ->
        val merged = MarkdownSegmenter.reassemble(segments, translated)
        writeCache(repo.fullName, "zh_byok", merged)
        _uiState.update {
          it.copy(
            chineseMarkdown = merged,
            chineseSourceLabel = "BYOK 翻译",
            showingChinese = true,
            isTranslating = false,
            notice = null,
          )
        }
      }.onFailure { err ->
        _uiState.update {
          it.copy(
            isTranslating = false,
            notice = err.message ?: "BYOK 翻译失败，请检查配置",
          )
        }
      }
    }
  }
}
