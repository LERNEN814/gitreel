package dev.gitreel.app.ui.profile

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.remote.ClientReadmeEnricher
import dev.gitreel.app.data.remote.GitHubApiClient
import dev.gitreel.app.data.remote.GitHubUser
import dev.gitreel.app.data.repo.FeedRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class AuthorProfileUiState(
  val login: String = "",
  val user: GitHubUser? = null,
  val repos: List<RepoCard> = emptyList(),
  val isLoading: Boolean = false,
  val error: String? = null,
  val swipeStartIndex: Int? = null,
)

class AuthorProfileViewModel(
  private val apiClient: GitHubApiClient,
  private val feedRepository: FeedRepository,
) : ViewModel() {

  private val _uiState = MutableStateFlow(AuthorProfileUiState())
  val uiState: StateFlow<AuthorProfileUiState> = _uiState.asStateFlow()

  fun loadAuthor(login: String) {
    _uiState.value = AuthorProfileUiState(login = login, isLoading = true)
    viewModelScope.launch {
      // Show local cached repos for this author immediately
      val localMatches = feedRepository.storage.getAllRepos()
        .filter { it.owner.equals(login, ignoreCase = true) }
      if (localMatches.isNotEmpty()) {
        _uiState.update { it.copy(repos = localMatches) }
      }
      runCatching {
        val user = apiClient.fetchUserProfile(login)
        val remoteRepos = apiClient.fetchUserRepos(login, perPage = 30)
          .filter { !it.fork }
          .map { ClientReadmeEnricher.enrichDto(it, null, sourceLabel = "@$login") }
        user to remoteRepos
      }.onSuccess { (user, remoteRepos) ->
        val merged = LinkedHashMap<Long, RepoCard>()
        localMatches.forEach { merged[it.id] = it }
        remoteRepos.forEach { merged.putIfAbsent(it.id, it) }
        _uiState.update {
          it.copy(user = user, repos = merged.values.toList(), isLoading = false, error = null)
        }
      }.onFailure { err ->
        _uiState.update {
          it.copy(
            isLoading = false,
            error = if (localMatches.isEmpty()) "加载作者主页失败：${err.message}" else null,
          )
        }
      }
    }
  }

  fun openVerticalSwipeAt(index: Int) {
    _uiState.update { it.copy(swipeStartIndex = index) }
  }

  fun closeVerticalSwipe() {
    _uiState.update { it.copy(swipeStartIndex = null) }
  }
}
