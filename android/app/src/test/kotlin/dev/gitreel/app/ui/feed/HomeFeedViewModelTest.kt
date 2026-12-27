package dev.gitreel.app.ui.feed

import dev.gitreel.app.data.local.KeystoreTokenStore
import dev.gitreel.app.data.local.TokenCipher
import dev.gitreel.app.data.model.MediaItem
import dev.gitreel.app.data.model.MediaKind
import dev.gitreel.app.data.model.MediaType
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.model.RepoTier
import dev.gitreel.app.data.model.UserPreferences
import dev.gitreel.app.data.model.packRgb
import dev.gitreel.app.data.remote.DeviceAuthClient
import dev.gitreel.app.data.remote.GitHubApiClient
import dev.gitreel.app.data.repo.AuthRepository
import dev.gitreel.app.data.repo.FeedRepository
import dev.gitreel.app.data.repo.InMemoryFeedStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeFeedViewModelTest {

  private val dispatcher = StandardTestDispatcher()

  @Before
  fun setup() {
    Dispatchers.setMain(dispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun sampleCards(n: Int): List<RepoCard> = (1..n).map { i ->
    RepoCard(
      id = i.toLong(),
      fullName = "dev$i/proj$i",
      owner = "dev$i",
      name = "proj$i",
      avatarUrl = "https://avatars.githubusercontent.com/u/$i",
      stars = 200 + i * 30,
      forks = 15 + i,
      language = if (i % 2 == 0) "Rust" else "Kotlin",
      license = "MIT",
      topics = listOf("cli", "android"),
      createdAtEpochMs = 1_796_000_000_000L,
      pushedAtEpochMs = 1_798_300_000_000L,
      tier = RepoTier.GEM,
      qualityScore = 82.0 - i * 0.2,
      velocityScore = 24.0,
      hookEn = "Project $i hook",
      hookZh = "项目 $i 钩子",
      summaryEn = "Summary $i",
      summaryZh = "摘要 $i",
      installCmd = "cargo install proj$i",
      media = listOf(MediaItem(MediaType.IMG, "https://example.com/$i.png", MediaKind.SHOT)),
      accentRgb = packRgb(59, 130, 246),
      homepage = null,
      defaultBranch = "main",
      channels = listOf("recommend", "gems", "rust", "kotlin"),
    )
  }

  private fun buildVm(prefsFlow: MutableStateFlow<UserPreferences>, onCompleteOnboarding: () -> Unit = {}): Triple<HomeFeedViewModel, InMemoryFeedStorage, AuthRepository> {
    val storage = InMemoryFeedStorage(sampleCards(25))
    val feedRepo = FeedRepository(storage = storage, preferencesProvider = { prefsFlow.value })
    val backing = mutableMapOf<String, String>()
    val tokenStore = KeystoreTokenStore(
      readRaw = { backing[it] },
      writeRaw = { k, v -> if (v == null) backing.remove(k) else backing[k] = v },
      cipher = object : TokenCipher {
        override fun encrypt(plain: ByteArray) = plain
        override fun decrypt(cipher: ByteArray) = cipher
      },
    )
    val http = OkHttpClient()
    val api = GitHubApiClient(http, tokenProvider = { tokenStore.readToken() })
    val authRepo = AuthRepository(tokenStore, api, DeviceAuthClient(http))
    val vm = HomeFeedViewModel(
      feedRepository = feedRepo,
      authRepository = authRepo,
      preferencesFlow = prefsFlow,
      markOnboardingCompleted = {
        prefsFlow.value = prefsFlow.value.copy(onboardingCompleted = true)
        onCompleteOnboarding()
      },
    )
    return Triple(vm, storage, authRepo)
  }

  @Test
  fun tappingActiveChannel_triggersInstantRefreshAndToast_withoutClearingCards() = runTest {
    val prefs = MutableStateFlow(UserPreferences(onboardingCompleted = true))
    val (vm, _, _) = buildVm(prefs)
    advanceUntilIdle()

    assertTrue(vm.uiState.value.cards.isNotEmpty())
    vm.selectChannel("recommend") // tapping already active channel = 0ms refresh
    advanceUntilIdle()

    assertTrue(vm.uiState.value.cards.isNotEmpty())
    assertNotNull(vm.uiState.value.toastMessage)
  }

  @Test
  fun loggedOutStar_opensLoginSheet_whileWatchLaterSavesLocally() = runTest {
    val prefs = MutableStateFlow(UserPreferences(onboardingCompleted = true))
    val (vm, storage, _) = buildVm(prefs)
    advanceUntilIdle()

    val repo = vm.uiState.value.cards.first()
    vm.onWatchLaterTap(repo)
    advanceUntilIdle()
    assertTrue(repo.id in storage.getSavedIds("later"))
    assertFalse(vm.uiState.value.showLoginSheet)

    vm.onStarTap(repo)
    advanceUntilIdle()
    assertTrue("Logged-out Star must prompt GitHub login", vm.uiState.value.showLoginSheet)
  }

  @Test
  fun coldStartSelection_seedsTasteWeights_andPersistsOnboardingCompleted() = runTest {
    var persisted = false
    val prefs = MutableStateFlow(UserPreferences(onboardingCompleted = false))
    val (vm, storage, _) = buildVm(prefs) { persisted = true }
    advanceUntilIdle()

    assertTrue(vm.uiState.value.showOnboarding)
    vm.completeOnboarding(listOf("rust", "ai", "android"))
    advanceUntilIdle()

    assertTrue(persisted)
    assertFalse(vm.uiState.value.showOnboarding)
    assertTrue((storage.getTasteProfile().langWeights["rust"] ?: 0.0) > 0.0)
  }

  @Test
  fun notInterested_removesCardImmediately_andRecordsBlock() = runTest {
    val prefs = MutableStateFlow(UserPreferences(onboardingCompleted = true))
    val (vm, storage, _) = buildVm(prefs)
    advanceUntilIdle()

    val first = vm.uiState.value.cards.first()
    vm.onNotInterested(first)
    advanceUntilIdle()

    assertFalse(vm.uiState.value.cards.any { it.id == first.id })
    assertTrue(first.id in storage.getBlockedRepoIds())
  }
}
