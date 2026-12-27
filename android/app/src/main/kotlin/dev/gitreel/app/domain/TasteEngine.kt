package dev.gitreel.app.domain

import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.model.RepoTier
import dev.gitreel.app.data.model.TasteProfile
import kotlin.math.abs
import kotlin.math.pow

enum class FeedbackSignal(val weight: Double) {
  FORK(3.0),
  STAR(2.5),
  COPY_INSTALL(2.0),
  WATCH_LATER(1.5),
  OPEN_DETAIL(1.0),
  CAROUSEL_COMPLETE(0.8),
  DWELL_LONG(0.5),
  FAST_SWIPE(-0.2),
  UNSTAR(-1.2),
  NOT_INTERESTED(-2.5),
}

object TasteEngine {
  private const val HALF_LIFE_DAYS = 30.0
  private const val DAY_MS = 86_400_000.0
  private const val MIN_WEIGHT = -6.0
  private const val MAX_WEIGHT = 10.0

  fun decay(profile: TasteProfile, nowMs: Long): TasteProfile {
    if (profile.updatedAtMs <= 0L || nowMs <= profile.updatedAtMs) {
      return profile.copy(updatedAtMs = maxOf(profile.updatedAtMs, nowMs))
    }
    val elapsedDays = (nowMs - profile.updatedAtMs) / DAY_MS
    if (elapsedDays < 0.01) return profile
    val factor = 0.5.pow(elapsedDays / HALF_LIFE_DAYS)
    fun scaleMap(m: Map<String, Double>): Map<String, Double> =
      m.mapValues { (_, v) -> v * factor }.filterValues { abs(it) >= 0.05 }

    return TasteProfile(
      langWeights = scaleMap(profile.langWeights),
      topicWeights = scaleMap(profile.topicWeights),
      ownerWeights = scaleMap(profile.ownerWeights),
      tierWeights = profile.tierWeights.mapValues { (_, v) -> v * factor }.filterValues { abs(it) >= 0.05 },
      updatedAtMs = nowMs,
    )
  }

  fun applySignal(
    profile: TasteProfile,
    repo: RepoCard,
    signal: FeedbackSignal,
    nowMs: Long = System.currentTimeMillis(),
  ): TasteProfile {
    val base = decay(profile, nowMs)
    val delta = signal.weight

    val langs = base.langWeights.toMutableMap()
    repo.language?.lowercase()?.takeIf { it.isNotBlank() }?.let { lang ->
      langs[lang] = ((langs[lang] ?: 0.0) + delta).coerceIn(MIN_WEIGHT, MAX_WEIGHT)
    }

    val topics = base.topicWeights.toMutableMap()
    for (rawTopic in repo.topics) {
      val topic = rawTopic.lowercase().trim()
      if (topic.isNotEmpty()) {
        topics[topic] = ((topics[topic] ?: 0.0) + delta * 0.75).coerceIn(MIN_WEIGHT, MAX_WEIGHT)
      }
    }

    val owners = base.ownerWeights.toMutableMap()
    val owner = repo.owner.lowercase().trim()
    if (owner.isNotEmpty()) {
      owners[owner] = ((owners[owner] ?: 0.0) + delta * 0.85).coerceIn(MIN_WEIGHT, MAX_WEIGHT)
    }

    val tiers = base.tierWeights.toMutableMap()
    tiers[repo.tier] = ((tiers[repo.tier] ?: 0.0) + delta * 0.5).coerceIn(MIN_WEIGHT, MAX_WEIGHT)

    return TasteProfile(
      langWeights = trimMap(langs, 80),
      topicWeights = trimMap(topics, 260),
      ownerWeights = trimMap(owners, 260),
      tierWeights = tiers,
      updatedAtMs = nowMs,
    )
  }

  fun seedInterests(profile: TasteProfile, topics: List<String>, nowMs: Long = System.currentTimeMillis()): TasteProfile {
    val topicMap = profile.topicWeights.toMutableMap()
    val langMap = profile.langWeights.toMutableMap()
    val knownLangs = setOf("kotlin", "rust", "python", "typescript", "go", "c++", "swift", "dart")
    for (raw in topics) {
      val key = raw.lowercase().trim()
      if (key.isEmpty()) continue
      if (key in knownLangs) {
        langMap[key] = ((langMap[key] ?: 0.0) + 3.5).coerceIn(MIN_WEIGHT, MAX_WEIGHT)
      } else {
        topicMap[key] = ((topicMap[key] ?: 0.0) + 3.5).coerceIn(MIN_WEIGHT, MAX_WEIGHT)
      }
    }
    return profile.copy(
      langWeights = trimMap(langMap, 80),
      topicWeights = trimMap(topicMap, 260),
      updatedAtMs = nowMs,
    )
  }

  private fun trimMap(map: Map<String, Double>, cap: Int): Map<String, Double> {
    if (map.size <= cap) return map
    return map.entries
      .sortedByDescending { abs(it.value) }
      .take(cap)
      .associate { it.key to it.value }
  }
}
