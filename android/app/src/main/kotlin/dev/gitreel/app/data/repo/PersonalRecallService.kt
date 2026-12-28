package dev.gitreel.app.data.repo

import dev.gitreel.app.data.model.CustomRadar
import dev.gitreel.app.data.model.MediaKind
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.remote.ClientReadmeEnricher
import dev.gitreel.app.data.remote.GitHubApiClient
import dev.gitreel.app.data.remote.GitHubRepoDto
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

class PersonalRecallService(
  private val api: GitHubApiClient,
  private val storage: FeedStorage,
  private val searchGapMs: Long = 2_000L,
  private val nowProvider: () -> Long = { System.currentTimeMillis() },
) {
  private val searchMutex = Mutex()
  private var lastSearchAtMs = 0L

  private suspend fun gatedSearch(query: String, sort: String = "stars", perPage: Int = 15): List<GitHubRepoDto> =
    searchMutex.withLock {
      val wait = (lastSearchAtMs + searchGapMs) - nowProvider()
      if (wait > 0L) delay(wait)
      lastSearchAtMs = nowProvider()
      api.searchRepositories(query, sort = sort, perPage = perPage)
    }

  /**
   * Fetches matching repos for a custom radar and enriches each with README media/summary
   * BEFORE inserting into Room so cards never pop-in media after landing on screen.
   */
  suspend fun fetchLiveRadarAndEnrich(radar: CustomRadar): List<RepoCard> {
    val q = buildRadarQuery(radar)
    val dtos = runCatching { gatedSearch(q, sort = "stars", perPage = 12) }.getOrDefault(emptyList())
    return enrichAndStore(dtos, sourceLabel = "雷达「${radar.title}」实时召回")
  }

  /**
   * Authenticated personal graph recall: inspects recent Starred languages/topics + Followed authors,
   * enriches README media in background, and upserts ready cards into Room.
   */
  suspend fun enrichAndIngestForSignedInUser(): List<RepoCard> {
    val starred = runCatching { api.fetchStarredRepos(perPage = 40) }.getOrDefault(emptyList())
    val following = runCatching { api.fetchFollowing(perPage = 15) }.getOrDefault(emptyList())
    val since = isoDaysAgo(14)

    val collected = mutableListOf<Pair<GitHubRepoDto, String>>()

    // 1. Star-neighbor long-tail gems
    val topLang = starred.mapNotNull { it.language }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
    val topTopic = starred.flatMap { it.topics }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
    val qParts = buildList {
      if (!topTopic.isNullOrBlank()) add("topic:$topTopic")
      if (!topLang.isNullOrBlank()) add("language:\"$topLang\"")
      add("stars:50..5000")
      add("pushed:>$since")
    }
    if (qParts.size >= 3) {
      val related = runCatching { gatedSearch(qParts.joinToString(" "), sort = "updated", perPage = 12) }
        .getOrDefault(emptyList())
      related.forEach { collected.add(it to "与你 Star 相似") }
    }

    // 2. Followed authors' recently updated repos
    val logins = following.map { it.login }.filter { it.isNotBlank() }.take(8)
    if (logins.isNotEmpty()) {
      val userQuery = logins.joinToString(" ") { "user:$it" } + " pushed:>$since"
      val fromFollowing = runCatching { gatedSearch(userQuery, sort = "updated", perPage = 10) }
        .getOrDefault(emptyList())
      fromFollowing.forEach { collected.add(it to "关注作者新作") }
    }

    val deduped = LinkedHashMap<Long, Pair<GitHubRepoDto, String>>()
    val alreadyStarredIds = starred.map { it.id }.toSet()
    for ((dto, label) in collected) {
      if (dto.id !in alreadyStarredIds && !dto.fork && !dto.archived && !dto.private) {
        deduped.putIfAbsent(dto.id, dto to label)
      }
    }

    val cards = enrichBatch(deduped.values.take(15).toList())
    if (cards.isNotEmpty()) {
      storage.upsertRepos(cards)
    }
    return cards
  }

  private suspend fun enrichAndStore(dtos: List<GitHubRepoDto>, sourceLabel: String): List<RepoCard> {
    val clean = dtos.filter { !it.fork && !it.archived && !it.disabled && !it.private && !it.description.isNullOrBlank() }
    val enriched = enrichBatch(clean.take(12).map { it to sourceLabel })
    if (enriched.isNotEmpty()) {
      storage.upsertRepos(enriched)
    }
    return enriched
  }

  private suspend fun enrichBatch(pairs: List<Pair<GitHubRepoDto, String>>): List<RepoCard> = coroutineScope {
    val existingById = storage.getAllRepos().associateBy { it.id }
    val sem = Semaphore(4)
    pairs.map { (dto, label) ->
      async {
        val cached = existingById[dto.id]
        if (cached != null && cached.media.any { it.kind != MediaKind.OG } && cached.summaryEn.isNotBlank()) {
          cached.copy(
            stars = dto.stargazersCount.coerceAtLeast(cached.stars),
            forks = dto.forksCount.coerceAtLeast(cached.forks),
            sourceLabel = label,
          )
        } else {
          sem.withPermit {
            val md = api.fetchReadme(dto.fullName, dto.defaultBranch)
            ClientReadmeEnricher.enrichDto(dto, md, sourceLabel = label)
          }
        }
      }
    }.awaitAll()
  }

  internal fun buildRadarQuery(radar: CustomRadar): String = buildList {
    if (!radar.keyword.isNullOrBlank()) add(radar.keyword.trim())
    if (!radar.topic.isNullOrBlank()) {
      val cleanTopic = radar.topic.trim().lowercase().replace(Regex("\\s+"), "-")
      add("topic:$cleanTopic")
    }
    if (!radar.language.isNullOrBlank()) add("language:\"${radar.language.trim()}\"")
    val starClause = if (radar.maxStars != null) {
      "stars:${radar.minStars}..${radar.maxStars}"
    } else {
      "stars:>=${radar.minStars}"
    }
    add(starClause)
    add("pushed:>${isoDaysAgo(30)}")
  }.joinToString(" ")

  private fun isoDaysAgo(days: Long): String {
    val instant = Instant.ofEpochMilli(nowProvider() - days * 86_400_000L)
    return DateTimeFormatter.ISO_LOCAL_DATE.withZone(ZoneOffset.UTC).format(instant)
  }
}
