package dev.gitreel.app.domain

import dev.gitreel.app.data.model.CustomRadar
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.model.RepoTier
import dev.gitreel.app.data.model.TasteProfile
import kotlin.math.max
import kotlin.math.pow

data class RankContext(
  val channelId: String,
  val customRadar: CustomRadar? = null,
  val taste: TasteProfile,
  val seenAtByRepoId: Map<Long, Long>,
  val blockedRepoIds: Set<Long> = emptySet(),
  val blockedOwners: Set<String> = emptySet(),
  val blockedKeywords: Set<String> = emptySet(),
  val starredRepoIds: Set<Long> = emptySet(),
  val tierBias: Int = 2,
  val exploreBias: Int = 2,
  val nowMs: Long = System.currentTimeMillis(),
  val sessionSeed: String = "default",
  val limit: Int = 120,
)

data class RankResult(
  val items: List<RepoCard>,
  val isReviewFallback: Boolean,
)

object LocalRanker {
  const val COOLDOWN_MS: Long = 30L * 86_400_000L
  private const val DAY_MS: Double = 86_400_000.0
  private const val MMR_WINDOW: Int = 140

  private data class ScoredCandidate(
    val repo: RepoCard,
    val score: Double,
    val novelty: Double,
    val exploreRand: Double,
    val topicSet: Set<String>,
    val langLower: String,
    val ownerLower: String,
    val tasteBoost: Double,
  )

  fun matchesRadar(repo: RepoCard, radar: CustomRadar): Boolean {
    if (repo.stars < radar.minStars) return false
    if (radar.maxStars != null && repo.stars > radar.maxStars) return false
    if (!radar.language.isNullOrBlank()) {
      if (!repo.language.equals(radar.language.trim(), ignoreCase = true)) return false
    }
    if (!radar.topic.isNullOrBlank()) {
      val wanted = radar.topic.trim().lowercase()
      val inTopics = repo.topics.any { it.lowercase() == wanted || it.lowercase().contains(wanted) }
      val inChannels = repo.channels.any { it.equals(wanted, ignoreCase = true) }
      if (!inTopics && !inChannels) return false
    }
    if (!radar.keyword.isNullOrBlank()) {
      val kw = radar.keyword.trim().lowercase()
      val haystack = buildString {
        append(repo.fullName.lowercase()).append(' ')
        append(repo.hookEn.lowercase()).append(' ')
        append((repo.hookZh ?: "").lowercase()).append(' ')
        append(repo.summaryEn.lowercase()).append(' ')
        append(repo.topics.joinToString(" ").lowercase())
      }
      if (!haystack.contains(kw)) return false
    }
    return true
  }

  fun tierFactor(tier: RepoTier, tierBias: Int): Double {
    val b = tierBias.coerceIn(0, 4)
    return when (tier) {
      RepoTier.GEM -> listOf(0.75, 0.95, 1.18, 1.38, 1.58)[b]
      RepoTier.RISING -> listOf(1.05, 1.08, 1.08, 1.04, 0.98)[b]
      RepoTier.CLASSIC -> listOf(1.35, 1.05, 0.78, 0.60, 0.44)[b]
    }
  }

  fun tasteFactor(repo: RepoCard, taste: TasteProfile): Double {
    var delta = 0.0
    repo.language?.lowercase()?.let { lang ->
      delta += (taste.langWeights[lang] ?: 0.0) * 0.14
    }
    if (repo.topics.isNotEmpty()) {
      val avgTopic = repo.topics.map { taste.topicWeights[it.lowercase()] ?: 0.0 }.average()
      delta += avgTopic * 0.16
    }
    delta += (taste.ownerWeights[repo.owner.lowercase()] ?: 0.0) * 0.10
    delta += (taste.tierWeights[repo.tier] ?: 0.0) * 0.08
    return (1.0 + delta).coerceIn(0.25, 3.2)
  }

  fun rank(candidates: List<RepoCard>, context: RankContext): RankResult {
    val decayedTaste = TasteEngine.decay(context.taste, context.nowMs)
    val blockedOwnersLower = context.blockedOwners.map { it.lowercase() }.toSet()
    val blockedKeywordsLower = context.blockedKeywords.map { it.lowercase() }.filter { it.isNotBlank() }.toSet()

    val channelEligible = candidates.filter { repo ->
      if (repo.id in context.blockedRepoIds) return@filter false
      if (repo.owner.lowercase() in blockedOwnersLower) return@filter false
      if (repo.id in context.starredRepoIds && context.customRadar == null) return@filter false
      if (blockedKeywordsLower.isNotEmpty()) {
        val text = "${repo.fullName} ${repo.hookEn} ${repo.hookZh.orEmpty()} ${repo.topics.joinToString(" ")}".lowercase()
        if (blockedKeywordsLower.any { text.contains(it) }) return@filter false
      }
      if (context.customRadar != null) {
        matchesRadar(repo, context.customRadar)
      } else if (context.channelId == "recommend") {
        true
      } else if (context.channelId == "gems") {
        repo.tier == RepoTier.GEM || "gems" in repo.channels
      } else if (context.channelId == "rising") {
        repo.tier == RepoTier.RISING || "rising" in repo.channels
      } else {
        context.channelId.lowercase() in repo.channels.map { it.lowercase() } ||
          repo.language.equals(context.channelId, ignoreCase = true)
      }
    }

    val cooldownCutoff = context.nowMs - COOLDOWN_MS
    val unseen = channelEligible.filter { repo ->
      val seenAt = context.seenAtByRepoId[repo.id]
      seenAt == null || seenAt < cooldownCutoff
    }

    // Tiny custom radar exhaustion fallback: surface oldest-seen items cleanly with flag
    if (unseen.isEmpty()) {
      if (context.customRadar != null && channelEligible.isNotEmpty()) {
        val reviewOrdered = channelEligible
          .sortedBy { context.seenAtByRepoId[it.id] ?: 0L }
          .take(context.limit)
          .map { it.copy(recommendReason = "雷达「${context.customRadar.title}」回顾") }
        return RankResult(items = reviewOrdered, isReviewFallback = true)
      }
      return RankResult(items = emptyList(), isReviewFallback = false)
    }

    val scored = unseen.map { repo ->
      val baseQuality = max(10.0, repo.qualityScore)
      val tFactor = tierFactor(repo.tier, context.tierBias)
      val pFactor = tasteFactor(repo, decayedTaste)
      val pushedDays = if (repo.pushedAtEpochMs > 0L) {
        max(0.0, (context.nowMs - repo.pushedAtEpochMs) / DAY_MS)
      } else {
        14.0
      }
      val freshness = 1.0 + 0.18 * 0.5.pow(pushedDays / 14.0)
      val jitter = 0.92 + 0.16 * hashFraction("${context.sessionSeed}:${context.channelId}:${repo.id}")
      val total = baseQuality * tFactor * pFactor * freshness * jitter

      val topicSet = repo.topics.map { it.lowercase() }.toSet()
      val knownTopics = topicSet.count { (decayedTaste.topicWeights[it] ?: 0.0) != 0.0 }
      val novelty = if (topicSet.isEmpty()) 0.5 else 1.0 - knownTopics.toDouble() / topicSet.size
      val exploreRand = hashFraction("${context.sessionSeed}:explore:${repo.id}")

      ScoredCandidate(
        repo = repo,
        score = total,
        novelty = novelty,
        exploreRand = exploreRand,
        topicSet = topicSet,
        langLower = repo.language?.lowercase().orEmpty(),
        ownerLower = repo.owner.lowercase(),
        tasteBoost = pFactor,
      )
    }.sortedByDescending { it.score }

    val exploreEvery = if (decayedTaste.signalCount == 0 && context.exploreBias > 0) {
      3
    } else {
      listOf(10, 7, 5, 4, 3)[context.exploreBias.coerceIn(0, 4)]
    }

    val pool = scored.toMutableList()
    val picked = ArrayList<RepoCard>(minOf(context.limit, pool.size))
    val recent = ArrayDeque<ScoredCandidate>(4)

    while (pool.isNotEmpty() && picked.size < context.limit) {
      val pos = picked.size
      val prevOwner = recent.lastOrNull()?.ownerLower
      val isExploreSlot = context.exploreBias > 0 && (pos + 1) % exploreEvery == 0
      val scanLimit = minOf(MMR_WINDOW, pool.size)
      val topScore = pool[0].score.coerceAtLeast(1.0)

      var bestIndex = -1
      var bestVal = Double.NEGATIVE_INFINITY

      for (i in 0 until scanLimit) {
        val cand = pool[i]
        if (prevOwner != null && cand.ownerLower == prevOwner) continue

        var penalty = 1.0
        for (r in recent) {
          if (cand.langLower.isNotEmpty() && cand.langLower == r.langLower) {
            penalty *= 0.82
          }
          if (cand.topicSet.isNotEmpty() && r.topicSet.isNotEmpty()) {
            val shared = cand.topicSet.count { it in r.topicSet }
            if (shared > 0) {
              penalty *= (1.0 - shared * 0.12).coerceAtLeast(0.65)
            }
          }
        }

        var value = cand.score * penalty
        if (isExploreSlot) {
          // Bounded UCB/novelty exploration: strongly boost unexplored high-velocity gems
          val velocityBonus = 1.0 + (cand.repo.velocityScore / 35.0).coerceIn(0.0, 1.2)
          if (cand.novelty >= 0.5 && cand.score >= topScore * 0.25) {
            value *= (1.0 + cand.novelty * 2.2 * velocityBonus) * (0.85 + 0.3 * cand.exploreRand)
          }
        }
        if (value > bestVal) {
          bestVal = value
          bestIndex = i
        }
      }

      if (bestIndex < 0) bestIndex = 0
      val chosen = pool.removeAt(bestIndex)
      val reason = buildReason(chosen, isExploreSlot, context.customRadar)
      picked.add(chosen.repo.copy(recommendReason = reason))
      if (recent.size == 3) recent.removeFirst()
      recent.addLast(chosen)
    }

    return RankResult(items = picked, isReviewFallback = false)
  }

  private fun buildReason(
    chosen: ScoredCandidate,
    isExploreSlot: Boolean,
    radar: CustomRadar?,
  ): String {
    if (radar != null) return "命中自定义雷达「${radar.title}」"
    if (!chosen.repo.sourceLabel.isNullOrBlank()) return chosen.repo.sourceLabel
    if (isExploreSlot && chosen.novelty >= 0.5) {
      val lang = chosen.repo.language ?: "新领域"
      return "跨界探索 · $lang 高增速项目"
    }
    if (chosen.tasteBoost >= 1.25) {
      val hint = chosen.repo.language ?: chosen.repo.topics.firstOrNull() ?: "你的口味"
      return "符合你对 $hint 的偏好"
    }
    return when (chosen.repo.tier) {
      RepoTier.GEM -> "新锐黑马 · 近期涨星快"
      RepoTier.RISING -> "上升期佳作 · 近期活跃"
      RepoTier.CLASSIC -> "经典热门 · 持续更新"
    }
  }

  private fun hashFraction(input: String): Double {
    var h = 0x811c9dc5.toInt()
    for (ch in input) {
      h = h xor ch.code
      h *= 0x01000193
    }
    h = h xor (h ushr 13)
    h *= 0x85ebca6b.toInt()
    h = h xor (h ushr 16)
    val unsigned = h.toLong() and 0xFFFFFFFFL
    return (unsigned % 10_000L) / 10_000.0
  }
}
