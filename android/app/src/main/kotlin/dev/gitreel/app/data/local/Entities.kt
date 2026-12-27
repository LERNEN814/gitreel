package dev.gitreel.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import dev.gitreel.app.data.model.CustomRadar
import dev.gitreel.app.data.model.MediaItem
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.model.RepoTier
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

private val roomJson = Json { ignoreUnknownKeys = true }

@Entity(
  tableName = "repos",
  indices = [
    Index(value = ["tier", "pushed_at_ms"]),
    Index(value = ["full_name"], unique = true),
  ],
)
data class RepoEntity(
  @PrimaryKey val id: Long,
  @ColumnInfo(name = "full_name") val fullName: String,
  val owner: String,
  val name: String,
  @ColumnInfo(name = "avatar_url") val avatarUrl: String,
  val stars: Int,
  val forks: Int,
  val language: String?,
  val license: String?,
  @ColumnInfo(name = "topics_json") val topicsJson: String,
  @ColumnInfo(name = "created_at_ms") val createdAtMs: Long,
  @ColumnInfo(name = "pushed_at_ms") val pushedAtMs: Long,
  val tier: String,
  @ColumnInfo(name = "quality_score") val qualityScore: Double,
  @ColumnInfo(name = "velocity_score") val velocityScore: Double,
  @ColumnInfo(name = "hook_en") val hookEn: String,
  @ColumnInfo(name = "hook_zh") val hookZh: String?,
  @ColumnInfo(name = "summary_en") val summaryEn: String,
  @ColumnInfo(name = "summary_zh") val summaryZh: String?,
  @ColumnInfo(name = "install_cmd") val installCmd: String?,
  @ColumnInfo(name = "media_json") val mediaJson: String,
  @ColumnInfo(name = "accent_rgb") val accentRgb: Int,
  val homepage: String?,
  @ColumnInfo(name = "default_branch") val defaultBranch: String,
  @ColumnInfo(name = "channels_json") val channelsJson: String,
  @ColumnInfo(name = "source_label") val sourceLabel: String?,
  @ColumnInfo(name = "updated_at_ms") val updatedAtMs: Long,
)

fun RepoCard.toEntity(nowMs: Long = System.currentTimeMillis()): RepoEntity = RepoEntity(
  id = id,
  fullName = fullName,
  owner = owner,
  name = name,
  avatarUrl = avatarUrl,
  stars = stars,
  forks = forks,
  language = language,
  license = license,
  topicsJson = roomJson.encodeToString(ListSerializer(String.serializer()), topics),
  createdAtMs = createdAtEpochMs,
  pushedAtMs = pushedAtEpochMs,
  tier = tier.name,
  qualityScore = qualityScore,
  velocityScore = velocityScore,
  hookEn = hookEn,
  hookZh = hookZh,
  summaryEn = summaryEn,
  summaryZh = summaryZh,
  installCmd = installCmd,
  mediaJson = roomJson.encodeToString(ListSerializer(MediaItem.serializer()), media),
  accentRgb = accentRgb,
  homepage = homepage,
  defaultBranch = defaultBranch,
  channelsJson = roomJson.encodeToString(ListSerializer(String.serializer()), channels),
  sourceLabel = sourceLabel,
  updatedAtMs = nowMs,
)

fun RepoEntity.toModel(): RepoCard = RepoCard(
  id = id,
  fullName = fullName,
  owner = owner,
  name = name,
  avatarUrl = avatarUrl,
  stars = stars,
  forks = forks,
  language = language,
  license = license,
  topics = runCatching { roomJson.decodeFromString(ListSerializer(String.serializer()), topicsJson) }.getOrDefault(emptyList()),
  createdAtEpochMs = createdAtMs,
  pushedAtEpochMs = pushedAtMs,
  tier = runCatching { RepoTier.valueOf(tier) }.getOrDefault(RepoTier.GEM),
  qualityScore = qualityScore,
  velocityScore = velocityScore,
  hookEn = hookEn,
  hookZh = hookZh,
  summaryEn = summaryEn,
  summaryZh = summaryZh,
  installCmd = installCmd,
  media = runCatching { roomJson.decodeFromString(ListSerializer(MediaItem.serializer()), mediaJson) }.getOrDefault(emptyList()),
  accentRgb = accentRgb,
  homepage = homepage,
  defaultBranch = defaultBranch,
  channels = runCatching { roomJson.decodeFromString(ListSerializer(String.serializer()), channelsJson) }.getOrDefault(listOf("recommend")),
  sourceLabel = sourceLabel,
)

@Entity(
  tableName = "seen_history",
  indices = [Index(value = ["seen_at"])],
)
data class SeenHistoryEntity(
  @PrimaryKey @ColumnInfo(name = "repo_id") val repoId: Long,
  @ColumnInfo(name = "seen_at") val seenAt: Long,
  @ColumnInfo(name = "dwell_ms") val dwellMs: Long = 0L,
)

@Entity(tableName = "taste_weights", primaryKeys = ["kind", "key"])
data class TasteWeightEntity(
  val kind: String, // "lang" | "topic" | "owner" | "tier"
  val key: String,
  val weight: Double,
  @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Entity(tableName = "custom_radars")
data class CustomRadarEntity(
  @PrimaryKey val id: String,
  val title: String,
  val language: String?,
  val topic: String?,
  val keyword: String?,
  @ColumnInfo(name = "min_stars") val minStars: Int,
  @ColumnInfo(name = "max_stars") val maxStars: Int?,
  @ColumnInfo(name = "created_at") val createdAt: Long,
)

fun CustomRadar.toEntity(): CustomRadarEntity = CustomRadarEntity(
  id = id,
  title = title,
  language = language,
  topic = topic,
  keyword = keyword,
  minStars = minStars,
  maxStars = maxStars,
  createdAt = createdAtMs,
)

fun CustomRadarEntity.toModel(): CustomRadar = CustomRadar(
  id = id,
  title = title,
  language = language,
  topic = topic,
  keyword = keyword,
  minStars = minStars,
  maxStars = maxStars,
  createdAtMs = createdAt,
)

@Entity(tableName = "saved_repos", primaryKeys = ["repo_id", "bucket"])
data class SavedRepoEntity(
  @ColumnInfo(name = "repo_id") val repoId: Long,
  val bucket: String, // "later" | "starred"
  @ColumnInfo(name = "saved_at") val savedAt: Long,
)

@Entity(tableName = "blocks", primaryKeys = ["kind", "value"])
data class BlockEntity(
  val kind: String, // "repo" | "owner" | "keyword"
  val value: String,
  @ColumnInfo(name = "created_at") val createdAt: Long,
)

@Entity(tableName = "feed_queue", primaryKeys = ["channel_id", "position"])
data class FeedQueueEntity(
  @ColumnInfo(name = "channel_id") val channelId: String,
  val position: Int,
  @ColumnInfo(name = "repo_id") val repoId: Long,
  @ColumnInfo(name = "reason") val reason: String?,
)

@Entity(tableName = "shard_sync_meta")
data class ShardSyncMetaEntity(
  @PrimaryKey val channel: String,
  val revision: Long,
  @ColumnInfo(name = "generated_at_ms") val generatedAtMs: Long,
  val sha256: String,
  @ColumnInfo(name = "synced_at_ms") val syncedAtMs: Long,
)

@Entity(tableName = "readme_cache", primaryKeys = ["full_name", "lang"])
data class ReadmeCacheEntity(
  @ColumnInfo(name = "full_name") val fullName: String,
  val lang: String, // "orig" | "zh_native" | "zh_byok"
  val content: String,
  @ColumnInfo(name = "cached_at_ms") val cachedAtMs: Long,
)
