package dev.gitreel.app.ui.feed

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.gitreel.app.data.model.ChannelTab
import dev.gitreel.app.data.model.CustomRadar
import dev.gitreel.app.data.model.DefaultChannels
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.model.UserPreferences
import dev.gitreel.app.data.repo.AuthRepository
import dev.gitreel.app.data.repo.PendingGitHubAction
import dev.gitreel.app.data.repo.FeedRepository
import dev.gitreel.app.domain.FeedbackSignal
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class HomeFeedUiState(
  val activeChannelId: String = "recommend",
  val channels: List<ChannelTab> = DefaultChannels.core,
  val cards: List<RepoCard> = emptyList(),
  val isReviewFallback: Boolean = false,
  val isLoading: Boolean = true,
  val starredIds: Set<Long> = emptySet(),
  val watchLaterIds: Set<Long> = emptySet(),
  val followedOwners: Set<String> = emptySet(),
  val showOnboarding: Boolean = false,
  val showLoginSheet: Boolean = false,
  val quickActionRepo: RepoCard? = null,
  val detailRepo: RepoCard? = null,
  val toastMessage: String? = null,
  val scrollResetToken: Int = 0,
)

class HomeFeedViewModel(
  private val feedRepository: FeedRepository,
  private val authRepository: AuthRepository,
  private val preferencesFlow: Flow<UserPreferences>,
  private val markOnboardingCompleted: suspend () -> Unit,
  private val onPrewarmMedia: (List<RepoCard>, Int) -> Unit = { _, _ -> },
  private val readFollowedOwners: suspend () -> Set<String> = { emptySet() },
  private val writeFollowedOwners: suspend (Set<String>) -> Unit = {},
  private val fetchRemoteFollowing: suspend () -> Set<String>? = { null },
  private val fetchRemoteStarredIds: suspend () -> Set<Long>? = { null },
  private val onLoginSucceeded: () -> Unit = {},
  private val nowProvider: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

  private val _uiState = MutableStateFlow(HomeFeedUiState())
  val uiState: StateFlow<HomeFeedUiState> = _uiState.asStateFlow()

  private var channelCollectJob: Job? = null
  private var settledRepo: RepoCard? = null
  private var settledSinceMs: Long = 0L

  init {
    viewModelScope.launch {
      preferencesFlow.collect { prefs ->
        _uiState.update { it.copy(showOnboarding = !prefs.onboardingCompleted) }
      }
    }
    viewModelScope.launch {
      refreshChannelTabs()
      loadSavedSets()
      subscribeChannel("recommend")
      if (authRepository.isSignedIn) {
        hydrateRemoteSocialState()
      }
    }
  }

  private suspend fun loadSavedSets() {
    val starred = feedRepository.storage.getSavedIds("starred")
    val later = feedRepository.storage.getSavedIds("later")
    val followed = readFollowedOwners()
    _uiState.update { it.copy(starredIds = starred, watchLaterIds = later, followedOwners = followed) }
  }

  private suspend fun hydrateRemoteSocialState() {
    if (!authRepository.isSignedIn) return
    val remoteFollows = runCatching { fetchRemoteFollowing() }.getOrNull()
    if (remoteFollows != null) {
      val mergedFollows = remoteFollows.map { it.lowercase() }.toSet()
      writeFollowedOwners(mergedFollows)
      _uiState.update { it.copy(followedOwners = mergedFollows) }
    }
    val remoteStarred = runCatching { fetchRemoteStarredIds() }.getOrNull()
    if (remoteStarred != null && remoteStarred.isNotEmpty()) {
      val now = nowProvider()
      for (id in remoteStarred) {
        feedRepository.storage.setSaved(id, "starred", true, now)
      }
      _uiState.update { it.copy(starredIds = it.starredIds + remoteStarred) }
    }
  }

  suspend fun refreshChannelTabs() {
    val radars = feedRepository.storage.getCustomRadars()
    val radarTabs = radars.map { ChannelTab(id = it.id, label = it.title, isCustomRadar = true) }
    val core = DefaultChannels.core
    // Place user's custom radars right after 推荐 / 黑马 for instant access
    val combined = core.take(2) + radarTabs + core.drop(2)
    _uiState.update { it.copy(channels = combined) }
  }

  fun selectChannel(channelId: String) {
    if (channelId == _uiState.value.activeChannelId) {
      instantRefresh()
      return
    }
    _uiState.update { it.copy(activeChannelId = channelId, scrollResetToken = it.scrollResetToken + 1) }
    subscribeChannel(channelId)
  }

  private fun subscribeChannel(channelId: String) {
    channelCollectJob?.cancel()
    channelCollectJob = viewModelScope.launch {
      feedRepository.ensureChannelReady(channelId)
      feedRepository.observeChannelFeed(channelId).collectLatest { state ->
        _uiState.update { cur ->
          cur.copy(
            cards = state.cards,
            isReviewFallback = state.isReviewFallback,
            isLoading = state.isLoading,
          )
        }
        if (state.cards.isNotEmpty()) {
          onPrewarmMedia(state.cards, 0)
        }
      }
    }
  }

  fun instantRefresh() {
    val ch = _uiState.value.activeChannelId
    viewModelScope.launch {
      val res = feedRepository.instantRefresh(ch)
      val msg = when {
        res.isReviewFallback -> "该雷达近期项目已刷完，以下为回顾"
        res.updatedCount > 0 -> "已切出 ${res.updatedCount} 个新项目"
        else -> "当前已是最新缓冲"
      }
      _uiState.update { it.copy(toastMessage = msg, scrollResetToken = it.scrollResetToken + 1) }
    }
  }

  fun onPageSettled(index: Int) {
    val cards = _uiState.value.cards
    val current = cards.getOrNull(index) ?: return
    val now = nowProvider()

    val prev = settledRepo
    if (prev != null && prev.id != current.id && settledSinceMs > 0L) {
      val dwellMs = (now - settledSinceMs).coerceAtLeast(0L)
      viewModelScope.launch {
        if (dwellMs >= 1_500L) {
          feedRepository.markSeen(prev.id, dwellMs)
        }
        when {
          dwellMs >= 6_000L -> feedRepository.recordSignal(prev, FeedbackSignal.DWELL_LONG)
          dwellMs < 1_200L -> feedRepository.recordSignal(prev, FeedbackSignal.FAST_SWIPE)
        }
      }
    }

    settledRepo = current
    settledSinceMs = now
    onPrewarmMedia(cards, index)

    viewModelScope.launch {
      feedRepository.onCardSettled(_uiState.value.activeChannelId, index, current)
    }
  }

  fun onHostStopped() {
    val active = settledRepo ?: return
    val since = settledSinceMs
    if (since <= 0L) return
    val dwellMs = (nowProvider() - since).coerceAtLeast(0L)
    settledSinceMs = 0L
    viewModelScope.launch {
      if (dwellMs >= 1_500L) {
        feedRepository.markSeen(active.id, dwellMs)
      }
      if (dwellMs >= 6_000L) {
        feedRepository.recordSignal(active, FeedbackSignal.DWELL_LONG)
      }
    }
  }

  fun onCarouselCompleted(repo: RepoCard) {
    viewModelScope.launch { feedRepository.recordSignal(repo, FeedbackSignal.CAROUSEL_COMPLETE) }
  }

  fun onStarTap(repo: RepoCard, forceStar: Boolean = false) {
    if (!authRepository.isSignedIn) {
      authRepository.holdPendingAction(
        PendingGitHubAction.Star(repo.fullName, star = true, repoId = repo.id, repo = repo),
      )
      _uiState.update { it.copy(showLoginSheet = true) }
      return
    }
    val currentlyStarred = repo.id in _uiState.value.starredIds
    if (forceStar && currentlyStarred) {
      _uiState.update { it.copy(toastMessage = "已 Star ${repo.name}") }
      return
    }
    val target = if (forceStar) true else !currentlyStarred
    _uiState.update { cur ->
      val next = if (target) cur.starredIds + repo.id else cur.starredIds - repo.id
      cur.copy(starredIds = next, toastMessage = if (target) "已 Star ${repo.name}" else "已取消 Star")
    }
    viewModelScope.launch {
      val result = authRepository.toggleStar(repo.fullName, target)
      if (result.isSuccess) {
        feedRepository.storage.setSaved(repo.id, "starred", target, nowProvider())
        feedRepository.recordSignal(repo, if (target) FeedbackSignal.STAR else FeedbackSignal.UNSTAR)
      } else {
        // Roll back optimistic state on network error
        _uiState.update { cur ->
          val rolled = if (currentlyStarred) cur.starredIds + repo.id else cur.starredIds - repo.id
          cur.copy(starredIds = rolled, toastMessage = "Star 同步失败，请检查网络")
        }
      }
    }
  }

  fun onForkTap(repo: RepoCard) {
    if (!authRepository.isSignedIn) {
      authRepository.holdPendingAction(
        PendingGitHubAction.Fork(repo.fullName, repoId = repo.id, repo = repo),
      )
      _uiState.update { it.copy(showLoginSheet = true) }
      return
    }
    viewModelScope.launch {
      val res = authRepository.forkRepo(repo.fullName)
      if (res.isSuccess) {
        feedRepository.recordSignal(repo, FeedbackSignal.FORK)
        _uiState.update { it.copy(toastMessage = "已 Fork 到你的 GitHub") }
      } else {
        _uiState.update { it.copy(toastMessage = "Fork 失败，请稍后重试") }
      }
    }
  }

  fun onFollowTap(owner: String) {
    if (!authRepository.isSignedIn) {
      authRepository.holdPendingAction(PendingGitHubAction.Follow(owner, follow = true))
      _uiState.update { it.copy(showLoginSheet = true) }
      return
    }
    val key = owner.lowercase()
    val currentlyFollowing = key in _uiState.value.followedOwners
    val target = !currentlyFollowing
    val optimistic = if (target) _uiState.value.followedOwners + key else _uiState.value.followedOwners - key
    _uiState.update { cur ->
      cur.copy(followedOwners = optimistic, toastMessage = if (target) "已关注 @$owner" else "已取消关注 @$owner")
    }
    viewModelScope.launch {
      val res = authRepository.toggleFollow(owner, target)
      if (res.isSuccess) {
        writeFollowedOwners(optimistic)
      } else {
        _uiState.update { cur ->
          val rolled = if (currentlyFollowing) cur.followedOwners + key else cur.followedOwners - key
          cur.copy(followedOwners = rolled, toastMessage = "关注操作失败")
        }
      }
    }
  }

  fun onWatchLaterTap(repo: RepoCard) {
    val saved = repo.id in _uiState.value.watchLaterIds
    val nextSaved = !saved
    _uiState.update { cur ->
      val nextSet = if (nextSaved) cur.watchLaterIds + repo.id else cur.watchLaterIds - repo.id
      cur.copy(watchLaterIds = nextSet, toastMessage = if (nextSaved) "已加入稍后看" else "已移出稍后看")
    }
    viewModelScope.launch {
      feedRepository.storage.setSaved(repo.id, "later", nextSaved, nowProvider())
      if (nextSaved) feedRepository.recordSignal(repo, FeedbackSignal.WATCH_LATER)
    }
  }

  fun onNotInterested(repo: RepoCard) {
    _uiState.update { it.copy(quickActionRepo = null, toastMessage = "已屏蔽并减少此类推荐") }
    viewModelScope.launch {
      feedRepository.recordSignal(repo, FeedbackSignal.NOT_INTERESTED)
    }
  }

  fun onBlockAuthor(owner: String) {
    _uiState.update { it.copy(quickActionRepo = null, toastMessage = "已屏蔽作者 @$owner") }
    viewModelScope.launch { feedRepository.blockOwner(owner) }
  }

  fun openQuickActions(repo: RepoCard) {
    _uiState.update { it.copy(quickActionRepo = repo) }
  }

  fun dismissQuickActions() {
    _uiState.update { it.copy(quickActionRepo = null) }
  }

  fun openDetail(repo: RepoCard) {
    _uiState.update { it.copy(detailRepo = repo) }
    viewModelScope.launch { feedRepository.recordSignal(repo, FeedbackSignal.OPEN_DETAIL) }
  }

  fun dismissDetail() {
    _uiState.update { it.copy(detailRepo = null) }
  }

  fun requestLoginSheet() {
    _uiState.update { it.copy(showLoginSheet = true) }
  }

  fun dismissLoginSheet(completedLogin: Boolean) {
    _uiState.update { it.copy(showLoginSheet = false) }
    if (!completedLogin) {
      authRepository.cancelPendingAction()
    } else {
      viewModelScope.launch {
        val executed = authRepository.consumeAndExecutePendingAction()
        when (executed) {
          is PendingGitHubAction.Star -> {
            if (executed.repoId > 0L) {
              feedRepository.storage.setSaved(executed.repoId, "starred", executed.star, nowProvider())
              _uiState.update { cur ->
                val next = if (executed.star) cur.starredIds + executed.repoId else cur.starredIds - executed.repoId
                cur.copy(starredIds = next)
              }
            }
            executed.repo?.let {
              feedRepository.recordSignal(it, if (executed.star) FeedbackSignal.STAR else FeedbackSignal.UNSTAR)
            }
          }
          is PendingGitHubAction.Fork -> {
            executed.repo?.let { feedRepository.recordSignal(it, FeedbackSignal.FORK) }
          }
          is PendingGitHubAction.Follow -> {
            val key = executed.login.lowercase()
            val updated = if (executed.follow) {
              _uiState.value.followedOwners + key
            } else {
              _uiState.value.followedOwners - key
            }
            writeFollowedOwners(updated)
            _uiState.update { it.copy(followedOwners = updated) }
          }
          null -> Unit
        }
        loadSavedSets()
        hydrateRemoteSocialState()
        onLoginSucceeded()
        if (executed != null) {
          _uiState.update { it.copy(toastMessage = "登录成功，已自动完成刚才的操作") }
        } else {
          _uiState.update { it.copy(toastMessage = "登录成功，已开启个人图谱召回") }
        }
      }
    }
  }

  fun completeOnboarding(selectedTopics: List<String>) {
    viewModelScope.launch {
      if (selectedTopics.isNotEmpty()) {
        feedRepository.seedColdStartTopics(selectedTopics)
      }
      markOnboardingCompleted()
      _uiState.update { it.copy(showOnboarding = false) }
    }
  }

  fun clearToast() {
    _uiState.update { it.copy(toastMessage = null) }
  }

  fun addQuickRadarFromTopic(topic: String) {
    viewModelScope.launch {
      val radar = CustomRadar(
        id = "radar:${topic.lowercase()}",
        title = "#$topic",
        topic = topic.lowercase(),
      )
      feedRepository.storage.saveCustomRadar(radar)
      refreshChannelTabs()
      selectChannel(radar.id)
      _uiState.update { it.copy(toastMessage = "已添加自定义雷达 #$topic") }
    }
  }
}
