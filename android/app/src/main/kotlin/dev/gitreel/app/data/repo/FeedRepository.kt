package dev.gitreel.app.data.repo

import androidx.compose.runtime.Immutable
import androidx.room.withTransaction
import dev.gitreel.app.data.local.BlockEntity
import dev.gitreel.app.data.local.FeedQueueEntity
import dev.gitreel.app.data.local.GitReelDatabase
import dev.gitreel.app.data.local.SavedRepoEntity
import dev.gitreel.app.data.local.SeenHistoryEntity
import dev.gitreel.app.data.local.TasteWeightEntity
import dev.gitreel.app.data.local.toEntity
import dev.gitreel.app.data.local.toModel
import dev.gitreel.app.data.model.CustomRadar
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.model.RepoTier
import dev.gitreel.app.data.model.TasteProfile
import dev.gitreel.app.data.model.UserPreferences
import dev.gitreel.app.domain.FeedbackSignal
import dev.gitreel.app.domain.LocalRanker
import dev.gitreel.app.domain.RankContext
import dev.gitreel.app.domain.TasteEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

@Immutable
data class ChannelFeedState(
  val channelId: String,
  val cards: List<RepoCard> = emptyList(),
  val isReviewFallback: Boolean = false,
  val isLoading: Boolean = false,
)

data class RefreshResult(
  val updatedCount: Int,
  val isReviewFallback: Boolean,
)

interface FeedStorage {
  suspend fun getAllRepos(): List<RepoCard>
  suspend fun upsertRepos(repos: List<RepoCard>)
  suspend fun searchLocalRepos(query: String, limit: Int = 50): List<RepoCard>
  suspend fun getSeenMap(): Map<Long, Long>
  suspend fun markSeen(repoId: Long, seenAtMs: Long, dwellMs: Long)
  suspend fun getTasteProfile(): TasteProfile
  suspend fun saveTasteProfile(profile: TasteProfile)
  suspend fun clearTasteProfile()
  suspend fun getBlockedRepoIds(): Set<Long>
  suspend fun getBlockedOwners(): Set<String>
  suspend fun getBlockedKeywords(): Set<String>
  suspend fun addBlock(kind: String, value: String, nowMs: Long)
  suspend fun removeBlock(kind: String, value: String)
  suspend fun getCustomRadars(): List<CustomRadar>
  suspend fun getCustomRadar(id: String): CustomRadar?
  suspend fun saveCustomRadar(radar: CustomRadar)
  suspend fun deleteCustomRadar(id: String)
  suspend fun getSavedIds(bucket: String): Set<Long>
  suspend fun setSaved(repoId: Long, bucket: String, saved: Boolean, nowMs: Long)
  suspend fun saveChannelQueue(channelId: String, cards: List<RepoCard>)
  suspend fun loadChannelQueue(channelId: String): List<RepoCard>
}

class RoomFeedStorage(private val db: GitReelDatabase) : FeedStorage {
  override suspend fun getAllRepos(): List<RepoCard> = db.repoDao().getAll().map { it.toModel() }

  override suspend fun upsertRepos(repos: List<RepoCard>) {
    if (repos.isNotEmpty()) db.repoDao().upsertAll(repos.map { it.toEntity() })
  }

  override suspend fun searchLocalRepos(query: String, limit: Int): List<RepoCard> =
    db.repoDao().searchLocal(query, limit).map { it.toModel() }

  override suspend fun getSeenMap(): Map<Long, Long> =
    db.seenDao().getAll().associate { it.repoId to it.seenAt }

  override suspend fun markSeen(repoId: Long, seenAtMs: Long, dwellMs: Long) {
    db.seenDao().upsert(SeenHistoryEntity(repoId = repoId, seenAt = seenAtMs, dwellMs = dwellMs))
  }

  override suspend fun getTasteProfile(): TasteProfile {
    val rows = db.tasteDao().getAll()
    if (rows.isEmpty()) return TasteProfile()
    val langs = mutableMapOf<String, Double>()
    val topics = mutableMapOf<String, Double>()
    val owners = mutableMapOf<String, Double>()
    val tiers = mutableMapOf<RepoTier, Double>()
    var latest = 0L
    for (r in rows) {
      if (r.updatedAt > latest) latest = r.updatedAt
      when (r.kind) {
        "lang" -> langs[r.key] = r.weight
        "topic" -> topics[r.key] = r.weight
        "owner" -> owners[r.key] = r.weight
        "tier" -> runCatching { RepoTier.valueOf(r.key) }.getOrNull()?.let { tiers[it] = r.weight }
      }
    }
    return TasteProfile(langs, topics, owners, tiers, latest)
  }

  override suspend fun saveTasteProfile(profile: TasteProfile) {
    val entities = buildList {
      profile.langWeights.forEach { (k, v) -> add(TasteWeightEntity("lang", k, v, profile.updatedAtMs)) }
      profile.topicWeights.forEach { (k, v) -> add(TasteWeightEntity("topic", k, v, profile.updatedAtMs)) }
      profile.ownerWeights.forEach { (k, v) -> add(TasteWeightEntity("owner", k, v, profile.updatedAtMs)) }
      profile.tierWeights.forEach { (k, v) -> add(TasteWeightEntity("tier", k.name, v, profile.updatedAtMs)) }
    }
    db.withTransaction {
      db.tasteDao().clearAll()
      if (entities.isNotEmpty()) db.tasteDao().upsertAll(entities)
    }
  }

  override suspend fun clearTasteProfile() {
    db.tasteDao().clearAll()
  }

  override suspend fun getBlockedRepoIds(): Set<Long> =
    db.blockDao().getAll().filter { it.kind == "repo" }.mapNotNull { it.value.toLongOrNull() }.toSet()

  override suspend fun getBlockedOwners(): Set<String> =
    db.blockDao().getAll().filter { it.kind == "owner" }.map { it.value.lowercase() }.toSet()

  override suspend fun getBlockedKeywords(): Set<String> =
    db.blockDao().getAll().filter { it.kind == "keyword" }.map { it.value.lowercase() }.toSet()

  override suspend fun addBlock(kind: String, value: String, nowMs: Long) {
    db.blockDao().upsert(BlockEntity(kind, value.lowercase().trim(), nowMs))
  }

  override suspend fun removeBlock(kind: String, value: String) {
    db.blockDao().delete(kind, value.lowercase().trim())
  }

  override suspend fun getCustomRadars(): List<CustomRadar> =
    db.radarDao().getAll().map { it.toModel() }

  override suspend fun getCustomRadar(id: String): CustomRadar? =
    db.radarDao().getById(id)?.toModel()

  override suspend fun saveCustomRadar(radar: CustomRadar) {
    db.radarDao().upsert(radar.toEntity())
  }

  override suspend fun deleteCustomRadar(id: String) {
    db.radarDao().delete(id)
  }

  override suspend fun getSavedIds(bucket: String): Set<Long> =
    db.savedDao().getIdsInBucket(bucket).toSet()

  override suspend fun setSaved(repoId: Long, bucket: String, saved: Boolean, nowMs: Long) {
    if (saved) db.savedDao().upsert(SavedRepoEntity(repoId, bucket, nowMs))
    else db.savedDao().remove(repoId, bucket)
  }

  override suspend fun saveChannelQueue(channelId: String, cards: List<RepoCard>) {
    val entries = cards.take(80).mapIndexed { index, card ->
      FeedQueueEntity(channelId = channelId, position = index, repoId = card.id, reason = card.recommendReason)
    }
    db.feedQueueDao().replaceChannel(channelId, entries)
  }

  override suspend fun loadChannelQueue(channelId: String): List<RepoCard> {
    val entries = db.feedQueueDao().getForChannel(channelId)
    if (entries.isEmpty()) return emptyList()
    val repos = db.repoDao().getByIds(entries.map { it.repoId }).associateBy { it.id }
    return entries.mapNotNull { entry ->
      repos[entry.repoId]?.toModel()?.copy(recommendReason = entry.reason)
    }
  }
}

class InMemoryFeedStorage(initialRepos: List<RepoCard> = emptyList()) : FeedStorage {
  private val repos = LinkedHashMap<Long, RepoCard>().apply { initialRepos.forEach { put(it.id, it) } }
  private val seen = mutableMapOf<Long, Long>()
  private var taste = TasteProfile()
  private val blocks = mutableSetOf<Pair<String, String>>()
  private val radars = LinkedHashMap<String, CustomRadar>()
  private val saved = mutableMapOf<String, MutableSet<Long>>()
  private val queues = mutableMapOf<String, List<RepoCard>>()

  override suspend fun getAllRepos(): List<RepoCard> = repos.values.toList()
  override suspend fun upsertRepos(repos: List<RepoCard>) { repos.forEach { this.repos[it.id] = it } }
  override suspend fun searchLocalRepos(query: String, limit: Int): List<RepoCard> {
    val q = query.lowercase()
    return repos.values.filter {
      it.fullName.lowercase().contains(q) || it.hookEn.lowercase().contains(q) ||
        (it.hookZh ?: "").lowercase().contains(q) || it.topics.any { t -> t.lowercase().contains(q) }
    }.take(limit)
  }
  override suspend fun getSeenMap(): Map<Long, Long> = seen.toMap()
  override suspend fun markSeen(repoId: Long, seenAtMs: Long, dwellMs: Long) { seen[repoId] = seenAtMs }
  override suspend fun getTasteProfile(): TasteProfile = taste
  override suspend fun saveTasteProfile(profile: TasteProfile) { taste = profile }
  override suspend fun clearTasteProfile() { taste = TasteProfile() }
  override suspend fun getBlockedRepoIds(): Set<Long> = blocks.filter { it.first == "repo" }.mapNotNull { it.second.toLongOrNull() }.toSet()
  override suspend fun getBlockedOwners(): Set<String> = blocks.filter { it.first == "owner" }.map { it.second }.toSet()
  override suspend fun getBlockedKeywords(): Set<String> = blocks.filter { it.first == "keyword" }.map { it.second }.toSet()
  override suspend fun addBlock(kind: String, value: String, nowMs: Long) { blocks.add(kind to value.lowercase()) }
  override suspend fun removeBlock(kind: String, value: String) { blocks.remove(kind to value.lowercase()) }
  override suspend fun getCustomRadars(): List<CustomRadar> = radars.values.toList()
  override suspend fun getCustomRadar(id: String): CustomRadar? = radars[id]
  override suspend fun saveCustomRadar(radar: CustomRadar) { radars[radar.id] = radar }
  override suspend fun deleteCustomRadar(id: String) { radars.remove(id) }
  override suspend fun getSavedIds(bucket: String): Set<Long> = saved[bucket]?.toSet() ?: emptySet()
  override suspend fun setSaved(repoId: Long, bucket: String, saved: Boolean, nowMs: Long) {
    val set = this.saved.getOrPut(bucket) { mutableSetOf() }
    if (saved) set.add(repoId) else set.remove(repoId)
  }
  override suspend fun saveChannelQueue(channelId: String, cards: List<RepoCard>) { queues[channelId] = cards }
  override suspend fun loadChannelQueue(channelId: String): List<RepoCard> = queues[channelId] ?: emptyList()
}

class FeedRepository(
  val storage: FeedStorage,
  private val preferencesProvider: suspend () -> UserPreferences,
  private val triggerBackgroundSync: (String) -> Unit = {},
  private val nowProvider: () -> Long = { System.currentTimeMillis() },
) {
  companion object {
    const val HOT_BUFFER_TARGET = 20
    const val REFILL_WATERMARK = 8
    const val MIN_HOT_BUFFER = 15
  }

  private val mutex = Mutex()
  private val channelFlows = mutableMapOf<String, MutableStateFlow<ChannelFeedState>>()
  private val sessionSeedByChannel = mutableMapOf<String, String>()

  private fun flowFor(channelId: String): MutableStateFlow<ChannelFeedState> =
    synchronized(channelFlows) {
      channelFlows.getOrPut(channelId) {
        MutableStateFlow(ChannelFeedState(channelId = channelId, isLoading = true))
      }
    }

  fun observeChannelFeed(channelId: String): Flow<ChannelFeedState> = flowFor(channelId).asStateFlow()

  suspend fun ensureChannelReady(channelId: String) {
    val flow = flowFor(channelId)
    if (flow.value.cards.isNotEmpty()) return
    mutex.withLock {
      if (flow.value.cards.isNotEmpty()) return
      // Fast cold-start path: load persisted hot queue first if still valid
      val cachedQueue = storage.loadChannelQueue(channelId)
      val seen = storage.getSeenMap()
      val cutoff = nowProvider() - LocalRanker.COOLDOWN_MS
      val blockedRepos = storage.getBlockedRepoIds()
      val blockedOwners = storage.getBlockedOwners()
      val blockedKeywords = storage.getBlockedKeywords()
      val starredIds = storage.getSavedIds("starred")
      val validCached = cachedQueue.filter { card ->
        val haystack = "${card.fullName} ${card.hookEn} ${card.hookZh.orEmpty()} ${card.topics.joinToString(" ")}".lowercase()
        card.id !in blockedRepos &&
          card.id !in starredIds &&
          card.owner.lowercase() !in blockedOwners &&
          blockedKeywords.none { kw -> kw.isNotBlank() && haystack.contains(kw) } &&
          (seen[card.id] == null || seen[card.id]!! < cutoff)
      }
      if (validCached.size >= MIN_HOT_BUFFER) {
        flow.value = ChannelFeedState(channelId = channelId, cards = validCached, isLoading = false)
        return
      }
      val ranked = buildRankedBatch(channelId, freshSeed = false)
      flow.value = ChannelFeedState(
        channelId = channelId,
        cards = ranked.items,
        isReviewFallback = ranked.isReviewFallback,
        isLoading = false,
      )
      storage.saveChannelQueue(channelId, ranked.items)
    }
  }

  /**
   * 0ms pull-to-refresh / active-channel re-tap:
   * Immediately swaps from locally ready unseen pool (zero network wait) and fires silent background sync.
   */
  suspend fun instantRefresh(channelId: String): RefreshResult {
    val result = mutex.withLock {
      val flow = flowFor(channelId)
      val previousHead = flow.value.cards.firstOrNull()?.id
      val ranked = buildRankedBatch(channelId, freshSeed = true)
      val nextCards = if (ranked.items.size > 1 && ranked.items.first().id == previousHead) {
        ranked.items.drop(1) + ranked.items.first()
      } else {
        ranked.items
      }
      flow.value = ChannelFeedState(
        channelId = channelId,
        cards = nextCards,
        isReviewFallback = ranked.isReviewFallback,
        isLoading = false,
      )
      storage.saveChannelQueue(channelId, nextCards)
      RefreshResult(
        updatedCount = minOf(12, nextCards.size),
        isReviewFallback = ranked.isReviewFallback,
      )
    }
    triggerBackgroundSync(channelId)
    return result
  }

  suspend fun onCardSettled(channelId: String, index: Int, repo: RepoCard) {
    val flow = flowFor(channelId)
    val currentCards = flow.value.cards
    val ahead = (currentCards.size - 1 - index).coerceAtLeast(0)
    if (ahead < REFILL_WATERMARK) {
      topUpHotBuffer(channelId)
    }
  }

  suspend fun topUpHotBuffer(channelId: String) {
    mutex.withLock {
      val flow = flowFor(channelId)
      val current = flow.value.cards
      val existingIds = current.map { it.id }.toSet()
      val ranked = buildRankedBatch(channelId, freshSeed = false, excludeIds = existingIds, limit = HOT_BUFFER_TARGET)
      if (ranked.items.isNotEmpty()) {
        val merged = current + ranked.items
        flow.value = flow.value.copy(cards = merged, isLoading = false)
        storage.saveChannelQueue(channelId, merged)
      }
    }
  }

  suspend fun markSeen(repoId: Long, dwellMs: Long) {
    storage.markSeen(repoId, nowProvider(), dwellMs)
  }

  suspend fun recordSignal(repo: RepoCard, signal: FeedbackSignal) {
    val now = nowProvider()
    val current = storage.getTasteProfile()
    val next = TasteEngine.applySignal(current, repo, signal, now)
    storage.saveTasteProfile(next)
    if (signal == FeedbackSignal.NOT_INTERESTED) {
      storage.addBlock("repo", repo.id.toString(), now)
      purgeFromLiveQueues { it.id == repo.id }
    }
  }

  suspend fun blockOwner(owner: String) {
    val lower = owner.lowercase().trim()
    if (lower.isEmpty()) return
    storage.addBlock("owner", lower, nowProvider())
    purgeFromLiveQueues { it.owner.lowercase() == lower }
  }

  suspend fun blockKeyword(keyword: String) {
    val lower = keyword.lowercase().trim()
    if (lower.isEmpty()) return
    storage.addBlock("keyword", lower, nowProvider())
    purgeFromLiveQueues {
      "${it.fullName} ${it.hookEn} ${it.hookZh.orEmpty()}".lowercase().contains(lower)
    }
  }

  suspend fun seedColdStartTopics(topics: List<String>) {
    val current = storage.getTasteProfile()
    val seeded = TasteEngine.seedInterests(current, topics, nowProvider())
    storage.saveTasteProfile(seeded)
    rebuildLoadedChannels()
  }

  /**
   * Immediately re-ranks all loaded in-memory channels and persists their queues
   * (called after preference slider changes, taste resets, tag edits, or cloud sync).
   */
  suspend fun rebuildLoadedChannels() {
    mutex.withLock {
      val loadedChannels = synchronized(channelFlows) { channelFlows.keys.toList() }
      for (ch in loadedChannels) {
        val ranked = buildRankedBatch(ch, freshSeed = true)
        flowFor(ch).value = ChannelFeedState(ch, ranked.items, ranked.isReviewFallback, false)
        storage.saveChannelQueue(ch, ranked.items)
      }
    }
  }

  suspend fun removeTasteTag(kind: String, key: String) {
    val cur = storage.getTasteProfile()
    val updated = when (kind) {
      "lang" -> cur.copy(langWeights = cur.langWeights - key, updatedAtMs = nowProvider())
      "topic" -> cur.copy(topicWeights = cur.topicWeights - key, updatedAtMs = nowProvider())
      "owner" -> cur.copy(ownerWeights = cur.ownerWeights - key, updatedAtMs = nowProvider())
      else -> cur
    }
    storage.saveTasteProfile(updated)
    rebuildLoadedChannels()
  }

  suspend fun queryLocalRadar(radar: CustomRadar): List<RepoCard> {
    val all = storage.getAllRepos()
    val prefs = preferencesProvider()
    val ranked = LocalRanker.rank(
      candidates = all,
      context = RankContext(
        channelId = radar.id,
        customRadar = radar,
        taste = storage.getTasteProfile(),
        seenAtByRepoId = storage.getSeenMap(),
        blockedRepoIds = storage.getBlockedRepoIds(),
        blockedOwners = storage.getBlockedOwners(),
        blockedKeywords = storage.getBlockedKeywords(),
        tierBias = prefs.tierBias,
        exploreBias = prefs.exploreBias,
        nowMs = nowProvider(),
        sessionSeed = sessionSeedByChannel.getOrPut(radar.id) { UUID.randomUUID().toString() },
      ),
    )
    return ranked.items
  }

  private suspend fun buildRankedBatch(
    channelId: String,
    freshSeed: Boolean,
    excludeIds: Set<Long> = emptySet(),
    limit: Int = 40,
  ) = run {
    val prefs = preferencesProvider()
    val seed = if (freshSeed) {
      UUID.randomUUID().toString().also { sessionSeedByChannel[channelId] = it }
    } else {
      sessionSeedByChannel.getOrPut(channelId) { UUID.randomUUID().toString() }
    }
    val radar = if (channelId.startsWith("radar:")) storage.getCustomRadar(channelId) else null
    val allRepos = storage.getAllRepos().filter { it.id !in excludeIds }
    LocalRanker.rank(
      candidates = allRepos,
      context = RankContext(
        channelId = channelId,
        customRadar = radar,
        taste = storage.getTasteProfile(),
        seenAtByRepoId = storage.getSeenMap(),
        blockedRepoIds = storage.getBlockedRepoIds(),
        blockedOwners = storage.getBlockedOwners(),
        blockedKeywords = storage.getBlockedKeywords(),
        starredRepoIds = storage.getSavedIds("starred"),
        tierBias = prefs.tierBias,
        exploreBias = prefs.exploreBias,
        nowMs = nowProvider(),
        sessionSeed = seed,
        limit = limit,
      ),
    )
  }

  private fun purgeFromLiveQueues(predicate: (RepoCard) -> Boolean) {
    synchronized(channelFlows) {
      for (flow in channelFlows.values) {
        val filtered = flow.value.cards.filterNot(predicate)
        if (filtered.size != flow.value.cards.size) {
          flow.value = flow.value.copy(cards = filtered)
        }
      }
    }
  }
}
