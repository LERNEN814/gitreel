package dev.gitreel.app.domain

import dev.gitreel.app.data.model.CustomRadar
import dev.gitreel.app.data.model.MediaItem
import dev.gitreel.app.data.model.MediaKind
import dev.gitreel.app.data.model.MediaType
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.model.RepoTier
import dev.gitreel.app.data.model.TasteProfile
import dev.gitreel.app.data.model.packRgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalRankerAndTasteTest {

  private val dayMs = 86_400_000L
  private val nowMs = 1_798_372_800_000L // 2026-12-27T12:00:00Z

  private fun repo(
    id: Long,
    owner: String = "owner$id",
    stars: Int = 400,
    language: String? = "Kotlin",
    topics: List<String> = listOf("android"),
    tier: RepoTier = RepoTier.GEM,
    quality: Double = 70.0,
    velocity: Double = 20.0,
    pushedDaysAgo: Long = 2,
    channels: List<String> = listOf("recommend", "gems"),
  ): RepoCard = RepoCard(
    id = id,
    fullName = "$owner/repo$id",
    owner = owner,
    name = "repo$id",
    avatarUrl = "https://avatars.githubusercontent.com/u/$id",
    stars = stars,
    forks = (stars / 10).coerceAtLeast(1),
    language = language,
    license = "MIT",
    topics = topics,
    createdAtEpochMs = nowMs - 20 * dayMs,
    pushedAtEpochMs = nowMs - pushedDaysAgo * dayMs,
    tier = tier,
    qualityScore = quality,
    velocityScore = velocity,
    hookEn = "Useful project $id",
    hookZh = "实用项目 $id",
    summaryEn = "Summary for $id",
    summaryZh = "摘要 $id",
    installCmd = null,
    media = listOf(MediaItem(MediaType.IMG, "https://example.com/$id.png", MediaKind.SHOT)),
    accentRgb = packRgb(59, 130, 246),
    homepage = null,
    defaultBranch = "main",
    channels = channels,
  )

  @Test
  fun tasteFactor_range_overridesClassicStarBias() {
    val gemMatch = repo(
      id = 1,
      stars = 300,
      language = "Rust",
      topics = listOf("cli", "tui"),
      tier = RepoTier.GEM,
      quality = 72.0,
      velocity = 28.0,
    )
    val classicUnrelated = repo(
      id = 2,
      stars = 80_000,
      language = "PHP",
      topics = listOf("wordpress"),
      tier = RepoTier.CLASSIC,
      quality = 98.0,
      velocity = 15.0,
    )
    val taste = TasteProfile(
      langWeights = mapOf("rust" to 6.5, "php" to -4.0),
      topicWeights = mapOf("cli" to 7.0, "tui" to 6.0, "wordpress" to -4.0),
      updatedAtMs = nowMs,
    )

    val result = LocalRanker.rank(
      candidates = listOf(classicUnrelated, gemMatch),
      context = RankContext(
        channelId = "recommend",
        taste = taste,
        seenAtByRepoId = emptyMap(),
        tierBias = 2,
        exploreBias = 0,
        nowMs = nowMs,
        sessionSeed = "seed-1",
      ),
    )

    assertEquals(1L, result.items.first().id)
    val highFactor = LocalRanker.tasteFactor(gemMatch, taste)
    val lowFactor = LocalRanker.tasteFactor(classicUnrelated, taste)
    assertTrue("Expected high taste factor > 2.0, got $highFactor", highFactor > 2.0 && highFactor <= 3.2)
    assertTrue("Expected low taste factor < 0.4, got $lowFactor", lowFactor in 0.25..0.4)
  }

  @Test
  fun seenCooldown_30Days_excludesRecentAndReallowsOld() {
    val recent1d = repo(id = 10)
    val recent29d = repo(id = 11)
    val old31d = repo(id = 12)
    val unseen = repo(id = 13)

    val result = LocalRanker.rank(
      candidates = listOf(recent1d, recent29d, old31d, unseen),
      context = RankContext(
        channelId = "recommend",
        taste = TasteProfile(),
        seenAtByRepoId = mapOf(
          10L to (nowMs - 1 * dayMs),
          11L to (nowMs - 29 * dayMs),
          12L to (nowMs - 31 * dayMs),
        ),
        nowMs = nowMs,
        sessionSeed = "seed-cool",
      ),
    )

    val ids = result.items.map { it.id }.toSet()
    assertFalse(ids.contains(10L))
    assertFalse(ids.contains(11L))
    assertTrue(ids.contains(12L))
    assertTrue(ids.contains(13L))
    assertFalse(result.isReviewFallback)
  }

  @Test
  fun tinyCustomRadar_exhaustedCooldown_fallsBackOldestFirstWithFlag() {
    val radarRepos = (1L..5L).map { id -> repo(id = id, topics = listOf("frida"), language = "Python") }
    val seen = mapOf(
      1L to (nowMs - 5 * dayMs), // oldest
      2L to (nowMs - 4 * dayMs),
      3L to (nowMs - 3 * dayMs),
      4L to (nowMs - 2 * dayMs),
      5L to (nowMs - 1 * dayMs), // newest
    )

    val radarResult = LocalRanker.rank(
      candidates = radarRepos,
      context = RankContext(
        channelId = "radar:frida",
        customRadar = CustomRadar(id = "radar:frida", title = "Frida", topic = "frida"),
        taste = TasteProfile(),
        seenAtByRepoId = seen,
        nowMs = nowMs,
        sessionSeed = "seed-radar",
      ),
    )
    assertTrue(radarResult.isReviewFallback)
    assertEquals(listOf(1L, 2L, 3L, 4L, 5L), radarResult.items.map { it.id })

    // Normal channel must NOT revive seen repos within 30 days
    val normalResult = LocalRanker.rank(
      candidates = radarRepos,
      context = RankContext(
        channelId = "recommend",
        customRadar = null,
        taste = TasteProfile(),
        seenAtByRepoId = seen,
        nowMs = nowMs,
        sessionSeed = "seed-normal",
      ),
    )
    assertFalse(normalResult.isReviewFallback)
    assertTrue(normalResult.items.isEmpty())
  }

  @Test
  fun mmr_preventsAdjacentSameAuthor_andInsertsUnexploredExploreSlot() {
    val knownRepos = (1L..20L).map { i ->
      repo(
        id = i,
        owner = if (i <= 6) "prolific" else "dev$i",
        language = if (i % 2L == 0L) "Kotlin" else "Rust",
        topics = listOf("android"),
        quality = 90.0 - i * 0.5,
      )
    }
    val unexploredGem = repo(
      id = 99L,
      owner = "fresh-author",
      language = "Zig",
      topics = listOf("emulator", "retro"),
      tier = RepoTier.GEM,
      quality = 68.0,
      velocity = 42.0,
    )

    val taste = TasteProfile(
      langWeights = mapOf("kotlin" to 4.0, "rust" to 3.0),
      topicWeights = mapOf("android" to 5.0),
      updatedAtMs = nowMs,
    )

    val result = LocalRanker.rank(
      candidates = knownRepos + unexploredGem,
      context = RankContext(
        channelId = "recommend",
        taste = taste,
        seenAtByRepoId = emptyMap(),
        tierBias = 2,
        exploreBias = 2, // exploreEvery = 5 -> index 4
        nowMs = nowMs,
        sessionSeed = "seed-mmr",
      ),
    )

    for (i in 1 until result.items.size) {
      assertNotEquals(
        "Same author placed adjacent at index $i",
        result.items[i - 1].owner.lowercase(),
        result.items[i].owner.lowercase(),
      )
    }
    assertEquals("Explore slot at index 4 should pick unexplored gem", 99L, result.items[4].id)
    assertTrue(result.items.all { !it.recommendReason.isNullOrBlank() })
  }

  @Test
  fun tasteEngine_appliesExactWeights_andDecaysWith30DayHalfLife() {
    val target = repo(id = 1, owner = "alice", language = "Rust", topics = listOf("cli"), tier = RepoTier.GEM)
    val afterStar = TasteEngine.applySignal(TasteProfile(updatedAtMs = nowMs), target, FeedbackSignal.STAR, nowMs)
    assertEquals(2.5, afterStar.langWeights["rust"]!!, 0.01)

    val decayed = TasteEngine.decay(afterStar, nowMs + 30 * dayMs)
    assertEquals(1.25, decayed.langWeights["rust"]!!, 0.02)
  }
}
