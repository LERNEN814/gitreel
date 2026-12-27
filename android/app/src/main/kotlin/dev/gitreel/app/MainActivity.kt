package dev.gitreel.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.gitreel.app.data.local.ReadmeCacheEntity
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.model.ThemeMode
import dev.gitreel.app.domain.FeedbackSignal
import dev.gitreel.app.ui.detail.RepoDetailSheet
import dev.gitreel.app.ui.detail.RepoDetailViewModel
import dev.gitreel.app.ui.feed.HomeFeedScreen
import dev.gitreel.app.ui.feed.HomeFeedViewModel
import dev.gitreel.app.ui.profile.AuthorProfileScreen
import dev.gitreel.app.ui.profile.AuthorProfileViewModel
import dev.gitreel.app.ui.search.SearchScreen
import dev.gitreel.app.ui.search.SearchViewModel
import dev.gitreel.app.ui.settings.LoginSheet
import dev.gitreel.app.ui.settings.MeAndSettingsScreen
import dev.gitreel.app.ui.settings.SettingsViewModel
import dev.gitreel.app.ui.theme.GitReelTheme
import kotlinx.coroutines.launch

private sealed interface AppRoute {
  data object Home : AppRoute
  data object Search : AppRoute
  data class Author(val login: String) : AppRoute
  data class MeAndSettings(val initialSection: Int = 0) : AppRoute
}

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val container = (application as GitReelApp).container

    setContent {
      val prefs by container.preferencesState.collectAsState()
      val authState by container.authRepository.authState.collectAsState()
      val isDark = when (prefs.themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
      }

      LaunchedEffect(isDark) {
        enableEdgeToEdge(
          statusBarStyle = if (isDark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
          else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
          navigationBarStyle = if (isDark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
          else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
      }

      val lifecycleOwner = LocalLifecycleOwner.current
      DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
          if (event == Lifecycle.Event.ON_STOP) {
            container.sharedVideoPlayer.pause()
          }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
          lifecycleOwner.lifecycle.removeObserver(observer)
          container.sharedVideoPlayer.pause()
        }
      }

      GitReelTheme(themeMode = prefs.themeMode) {
        GitReelRoot(container = container, prefs = prefs, authState = authState)
      }
    }
  }
}

@Composable
private fun GitReelRoot(
  container: AppContainer,
  prefs: dev.gitreel.app.data.model.UserPreferences,
  authState: dev.gitreel.app.data.repo.AuthState,
) {
  val scope = rememberCoroutineScope()
  var route by remember { mutableStateOf<AppRoute>(AppRoute.Home) }
  var seeded by remember { mutableStateOf(false) }
  var globalDetailRepo by remember { mutableStateOf<RepoCard?>(null) }

  LaunchedEffect(Unit) {
    container.ensureSeeded()
    seeded = true
    container.authRepository.refreshSession()
    container.syncEngine.syncManifestAndChannel("recommend")
  }

  if (!seeded) return

  val homeVm = remember {
    HomeFeedViewModel(
      feedRepository = container.feedRepository,
      authRepository = container.authRepository,
      preferencesFlow = container.preferencesStore.preferences,
      markOnboardingCompleted = { container.preferencesStore.setOnboardingCompleted(true) },
      onPrewarmMedia = { items, idx ->
        container.mediaPreloader.prewarmUpcoming(
          items = items,
          settledIndex = idx,
          workerBaseUrl = container.preferencesState.value.customWorkerUrl.ifBlank { null },
        )
      },
      readFollowedOwners = { container.preferencesStore.readFollowedOwners() },
      writeFollowedOwners = { owners -> container.preferencesStore.saveFollowedOwners(owners) },
      fetchRemoteFollowing = {
        runCatching { container.apiClient.fetchFollowing().map { it.login.lowercase() }.toSet() }.getOrNull()
      },
      fetchRemoteStarredIds = {
        runCatching { container.apiClient.fetchStarredRepos().map { it.id }.toSet() }.getOrNull()
      },
    )
  }

  val rootLifecycle = LocalLifecycleOwner.current
  DisposableEffect(rootLifecycle, homeVm) {
    val obs = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_STOP) {
        homeVm.onHostStopped()
      }
    }
    rootLifecycle.lifecycle.addObserver(obs)
    onDispose {
      rootLifecycle.lifecycle.removeObserver(obs)
      homeVm.onHostStopped()
    }
  }

  val detailVm = remember {
    RepoDetailViewModel(
      fetchReadme = { full, branch, zhOnly -> container.apiClient.fetchReadme(full, branch, zhOnly) },
      readCache = { full, lang -> container.database.readmeCacheDao().get(full, lang)?.content },
      writeCache = { full, lang, content ->
        container.database.readmeCacheDao().upsert(ReadmeCacheEntity(full, lang, content, System.currentTimeMillis()))
      },
      translator = container.byokTranslatorClient,
      byokConfigProvider = { container.preferencesStore.current().byokConfig },
    )
  }

  val searchVm = remember {
    SearchViewModel(
      feedRepository = container.feedRepository,
      apiClient = container.apiClient,
      onRadarCreated = { homeVm.refreshChannelTabs() },
    )
  }

  val authorVm = remember {
    AuthorProfileViewModel(
      apiClient = container.apiClient,
      feedRepository = container.feedRepository,
    )
  }

  val settingsVm = remember {
    SettingsViewModel(
      feedRepository = container.feedRepository,
      preferencesStore = container.preferencesStore,
      authRepository = container.authRepository,
      onRadarsChanged = { homeVm.refreshChannelTabs() },
    )
  }

  val homeState by homeVm.uiState.collectAsState()

  BackHandler(enabled = route != AppRoute.Home) {
    route = AppRoute.Home
  }

  when (val r = route) {
    AppRoute.Home -> {
      HomeFeedScreen(
        viewModel = homeVm,
        preferences = prefs,
        authState = authState,
        isMeteredNetwork = container.mediaPreloader.isMeteredNetwork(),
        imageLoader = container.imageLoader,
        videoPlayer = container.sharedVideoPlayer,
        onOpenSearch = { route = AppRoute.Search },
        onOpenMe = { route = AppRoute.MeAndSettings(0) },
        onOpenAuthor = { login -> route = AppRoute.Author(login) },
        onOpenAddRadar = { route = AppRoute.MeAndSettings(1) },
        detailSheetContent = { repo, onDismiss ->
          RepoDetailSheet(
            repo = repo,
            viewModel = detailVm,
            imageLoader = container.imageLoader,
            isStarred = repo.id in homeState.starredIds,
            isSavedLater = repo.id in homeState.watchLaterIds,
            preferChinese = prefs.preferChinese,
            onStarClick = { homeVm.onStarTap(repo) },
            onForkClick = { homeVm.onForkTap(repo) },
            onWatchLaterClick = { homeVm.onWatchLaterTap(repo) },
            onCopyInstall = {
              scope.launch { container.feedRepository.recordSignal(repo, FeedbackSignal.COPY_INSTALL) }
            },
            onDismiss = onDismiss,
          )
        },
      )
    }

    AppRoute.Search -> {
      SearchScreen(
        viewModel = searchVm,
        preferChinese = prefs.preferChinese,
        onBack = { route = AppRoute.Home },
        onOpenRepoDetail = { repo -> globalDetailRepo = repo },
        onOpenAuthor = { login -> route = AppRoute.Author(login) },
      )
    }

    is AppRoute.Author -> {
      AuthorProfileScreen(
        login = r.login,
        viewModel = authorVm,
        preferChinese = prefs.preferChinese,
        isFollowing = r.login.lowercase() in homeState.followedOwners,
        starredIds = homeState.starredIds,
        watchLaterIds = homeState.watchLaterIds,
        imageLoader = container.imageLoader,
        videoPlayer = container.sharedVideoPlayer,
        workerBaseUrl = prefs.customWorkerUrl.ifBlank { null },
        isMeteredNetwork = container.mediaPreloader.isMeteredNetwork(),
        onFollowToggle = { homeVm.onFollowTap(r.login) },
        onStarTap = { homeVm.onStarTap(it) },
        onDoubleTapStar = { homeVm.onStarTap(it, forceStar = true) },
        onForkTap = { homeVm.onForkTap(it) },
        onWatchLaterTap = { homeVm.onWatchLaterTap(it) },
        onOpenDetail = { globalDetailRepo = it },
        onBack = { route = AppRoute.Home },
      )
    }

    is AppRoute.MeAndSettings -> {
      MeAndSettingsScreen(
        viewModel = settingsVm,
        preferences = prefs,
        authState = authState,
        imageLoader = container.imageLoader,
        initialSection = r.initialSection,
        onOpenLogin = { homeVm.requestLoginSheet() },
        onOpenRepoDetail = { repo -> globalDetailRepo = repo },
        onOpenAuthor = { login -> route = AppRoute.Author(login) },
        onOpenRadarChannel = { radarId ->
          homeVm.selectChannel(radarId)
          route = AppRoute.Home
        },
        onBack = { route = AppRoute.Home },
      )
    }
  }

  globalDetailRepo?.let { repo ->
    RepoDetailSheet(
      repo = repo,
      viewModel = detailVm,
      imageLoader = container.imageLoader,
      isStarred = repo.id in homeState.starredIds,
      isSavedLater = repo.id in homeState.watchLaterIds,
      preferChinese = prefs.preferChinese,
      onStarClick = { homeVm.onStarTap(repo) },
      onForkClick = { homeVm.onForkTap(repo) },
      onWatchLaterClick = { homeVm.onWatchLaterTap(repo) },
      onCopyInstall = {
        scope.launch { container.feedRepository.recordSignal(repo, FeedbackSignal.COPY_INSTALL) }
      },
      onDismiss = { globalDetailRepo = null },
    )
  }

  // Single root LoginSheet host so signed-out Star/Fork/Follow works on Home, Author, Search, and Me routes
  if (homeState.showLoginSheet) {
    LoginSheet(
      authRepository = container.authRepository,
      savedClientId = prefs.githubClientId,
      onSaveClientId = { cid -> scope.launch { container.preferencesStore.setGithubClientId(cid) } },
      onFinished = { ok -> homeVm.dismissLoginSheet(ok) },
    )
  }
}
