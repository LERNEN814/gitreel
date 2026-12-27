package dev.gitreel.app.ui.search

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.gitreel.app.data.model.CustomRadar
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.remote.ClientReadmeEnricher
import dev.gitreel.app.data.remote.GitHubApiClient
import dev.gitreel.app.data.repo.FeedRepository
import dev.gitreel.app.domain.SearchIntent
import dev.gitreel.app.domain.SearchIntentParser
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

@Immutable
data class SearchUiState(
  val query: String = "",
  val localResults: List<RepoCard> = emptyList(),
  val remoteResults: List<RepoCard> = emptyList(),
  val isSearchingRemote: Boolean = false,
  val error: String? = null,
  val notice: String? = null,
)

class SearchViewModel(
  private val feedRepository: FeedRepository,
  private val apiClient: GitHubApiClient,
  private val onRadarCreated: suspend (CustomRadar) -> Unit,
) : ViewModel() {

  private val _uiState = MutableStateFlow(SearchUiState())
  val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

  private var localJob: Job? = null
  private var remoteJob: Job? = null

  fun onQueryChange(next: String) {
    _uiState.update { it.copy(query = next, error = null, notice = null) }
    localJob?.cancel()
    if (next.isBlank()) {
      _uiState.update { it.copy(localResults = emptyList(), remoteResults = emptyList()) }
      return
    }
    localJob = viewModelScope.launch {
      val hits = feedRepository.storage.searchLocalRepos(next.trim(), limit = 40)
      _uiState.update { it.copy(localResults = hits) }
    }
  }

  fun submitRemoteSearch() {
    val raw = _uiState.value.query.trim()
    if (raw.isEmpty()) return
    remoteJob?.cancel()
    _uiState.update { it.copy(isSearchingRemote = true, error = null) }
    remoteJob = viewModelScope.launch {
      runCatching {
        when (val intent = SearchIntentParser.parse(raw)) {
          is SearchIntent.ExactRepo -> {
            val dto = apiClient.fetchRepo("${intent.owner}/${intent.name}")
            listOf(ClientReadmeEnricher.enrichDto(dto, null, sourceLabel = "精确匹配"))
          }
          is SearchIntent.Author -> {
            apiClient.fetchUserRepos(intent.login, perPage = 25)
              .filter { !it.fork }
              .map { ClientReadmeEnricher.enrichDto(it, null, sourceLabel = "@${intent.login}") }
          }
          is SearchIntent.Topic -> {
            apiClient.searchRepositories("topic:${intent.topic} stars:>=30", sort = "stars", perPage = 20)
              .map { ClientReadmeEnricher.enrichDto(it, null, sourceLabel = "topic:${intent.topic}") }
          }
          is SearchIntent.Language -> {
            apiClient.searchRepositories("language:\"${intent.language}\" stars:>=50", sort = "stars", perPage = 20)
              .map { ClientReadmeEnricher.enrichDto(it, null, sourceLabel = intent.language) }
          }
          is SearchIntent.Keywords -> {
            apiClient.searchRepositories("${intent.query} in:name,description,topics", sort = "stars", perPage = 20)
              .map { ClientReadmeEnricher.enrichDto(it, null, sourceLabel = "在线搜索") }
          }
        }
      }.onSuccess { cards ->
        if (cards.isNotEmpty()) feedRepository.storage.upsertRepos(cards)
        _uiState.update { it.copy(remoteResults = cards, isSearchingRemote = false) }
      }.onFailure { err ->
        _uiState.update {
          it.copy(
            isSearchingRemote = false,
            error = "在线搜索失败（${err.message ?: "网络受限或触发匿名限流"}），下方已展示本地池结果",
          )
        }
      }
    }
  }

  fun saveQueryAsRadar() {
    val raw = _uiState.value.query.trim()
    if (raw.isEmpty()) return
    val intent = SearchIntentParser.parse(raw)
    val radar = when (intent) {
      is SearchIntent.Topic -> CustomRadar(
        id = "radar:${UUID.randomUUID().toString().take(8)}",
        title = "#${intent.topic}",
        topic = intent.topic,
      )
      is SearchIntent.Language -> CustomRadar(
        id = "radar:${UUID.randomUUID().toString().take(8)}",
        title = intent.language,
        language = intent.language,
      )
      else -> CustomRadar(
        id = "radar:${UUID.randomUUID().toString().take(8)}",
        title = raw.take(14),
        keyword = raw,
      )
    }
    viewModelScope.launch {
      feedRepository.storage.saveCustomRadar(radar)
      onRadarCreated(radar)
      _uiState.update { it.copy(notice = "已保存为自定义雷达「${radar.title}」并置顶到顶栏") }
    }
  }
}
