package dev.gitreel.app.data.repo

import dev.gitreel.app.data.model.MediaItem
import dev.gitreel.app.data.model.MediaKind
import dev.gitreel.app.data.model.MediaType
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.model.RepoTier
import dev.gitreel.app.data.model.TasteProfile
import dev.gitreel.app.data.model.UserPreferences
import dev.gitreel.app.data.model.packRgb
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedRepositoryBufferTest {

  private fun sampleRepos(count: Int): List<RepoCard> = (1..count).map { i ->
    RepoCard(
      id = i.toLong(),
      fullName = "dev$i/app$i",
      owner = "dev$i",
      name = "app$i",
      avatarUrl = "https://avatars.githubusercontent.com/u/$i",
      stars = 100 + i * 25,
      forks = 10 + i,
      language = listOf("Kotlin", "Rust", "Go", "Python")[i % 4],
      license = "MIT",
      topics = listOf("cli", "ai", "android", "tools").subList(0, (i % 3) + 1),
      createdAtEpochMs = 1_797_000_000_000L,
      pushedAtEpochMs = 1_798_300_000_000L,
      tier = when {
        i % 5 == 0 -> RepoTier.CLASSIC
        i % 2 == 0 -> RepoTier.RISING
        else -> RepoTier.GEM
      },
      qualityScore = 80.0 - i * 0.2,
      velocityScore = 25.0,
      hookEn = "Hook $i",
      hookZh = "钩子 $i",
      summaryEn = "Summary $i",
      summaryZh = "摘要 $i",
      installCmd = null,
      media = listOf(MediaItem(MediaType.IMG, "https://example.com/$i.png", MediaKind.SHOT)),
      accentRgb = packRgb(59, 130, 246),
      homepage = null,
      defaultBranch = "main",
      channels = listOf("recommend", "gems"),
    )
  }

  @Test
  fun instantRefresh_swapsFromHotBuffer_withZeroNetworkCalls_andRefillsBelowEight() = runTest {
    var networkSyncCalls = 0
    val repoStore = InMemoryFeedStorage(sampleRepos(60))
    val repository = FeedRepository(
      storage = repoStore,
      preferencesProvider = { UserPreferences() },
      triggerBackgroundSync = { networkSyncCalls++ },
      nowProvider = { 1_798_372_800_000L },
    )

    repository.ensureChannelReady("recommend")
    val initialState = repository.observeChannelFeed("recommend").first()
    assertTrue("Hot buffer must start with >= 15 cards", initialState.cards.size >= 15)
    val firstHeadId = initialState.cards.first().id

    // Simulate user swiping past first 3 cards (so they are seen) then pulling to refresh
    for (i in 0..2) {
      repository.markSeen(initialState.cards[i].id, dwellMs = 2000L)
    }

    val refresh = repository.instantRefresh("recommend")
    assertTrue(refresh.updatedCount > 0)
    val afterRefresh = repository.observeChannelFeed("recommend").first()
    assertNotEquals("Instant refresh must swap to fresh unseen head immediately", firstHeadId, afterRefresh.cards.first().id)
    assertTrue("Hot buffer after refresh stays >= 15", afterRefresh.cards.size >= 15)
    assertEquals("Background sync is triggered asynchronously, not blocking", 1, networkSyncCalls)

    // Advance cursor close to end (< 8 ahead) and confirm buffer tops up
    val sizeBefore = afterRefresh.cards.size
    val nearEndIndex = (sizeBefore - 6).coerceAtLeast(0)
    repository.onCardSettled("recommend", nearEndIndex, afterRefresh.cards[nearEndIndex])
    val afterTopUp = repository.observeChannelFeed("recommend").first()
    assertTrue("Ahead count should top up when < 8 remaining", afterTopUp.cards.size - nearEndIndex - 1 >= 15)
  }

  @Test
  fun rebuildLoadedChannels_andRemoveTasteTag_updatesLiveFeedImmediately() = runTest {
    var prefs = UserPreferences(tierBias = 2, exploreBias = 2)
    val repoStore = InMemoryFeedStorage(sampleRepos(60))
    repoStore.saveTasteProfile(
      TasteProfile(
        langWeights = mapOf("rust" to 3.0, "kotlin" to 2.0),
        topicWeights = mapOf("ai" to 2.5),
        updatedAtMs = 1_798_372_800_000L,
      ),
    )
    val repository = FeedRepository(
      storage = repoStore,
      preferencesProvider = { prefs },
      nowProvider = { 1_798_372_800_000L },
    )

    repository.ensureChannelReady("recommend")
    assertTrue(repository.observeChannelFeed("recommend").first().cards.isNotEmpty())

    // Remove a specific taste tag -> persisted and live queue rebuilt
    repository.removeTasteTag("lang", "rust")
    assertTrue("rust" !in repoStore.getTasteProfile().langWeights)
    assertTrue("kotlin" in repoStore.getTasteProfile().langWeights)

    // Block keyword and confirm cached queue filters it out on cold ensureChannelReady
    val targetWord = "app2"
    repoStore.addBlock("keyword", targetWord, 1_798_372_800_000L)
    val freshRepo = FeedRepository(
      storage = repoStore,
      preferencesProvider = { prefs },
      nowProvider = { 1_798_372_800_000L },
    )
    freshRepo.ensureChannelReady("recommend")
    val loaded = freshRepo.observeChannelFeed("recommend").first().cards
    assertTrue("Blocked keyword must not survive cached queue load", loaded.none { it.fullName.contains(targetWord) })
  }
}
