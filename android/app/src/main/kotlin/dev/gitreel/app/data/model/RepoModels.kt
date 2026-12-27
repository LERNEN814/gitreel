package dev.gitreel.app.data.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class RepoTier {
  @SerialName("gem") GEM,
  @SerialName("rising") RISING,
  @SerialName("classic") CLASSIC,
}

@Serializable
enum class MediaType {
  @SerialName("video") VIDEO,
  @SerialName("gif") GIF,
  @SerialName("img") IMG,
}

@Serializable
enum class MediaKind {
  @SerialName("demo") DEMO,
  @SerialName("shot") SHOT,
  @SerialName("arch") ARCH,
  @SerialName("og") OG,
}

@Immutable
@Serializable
data class MediaItem(
  val type: MediaType,
  val url: String,
  val kind: MediaKind = MediaKind.SHOT,
  val width: Int? = null,
  val height: Int? = null,
  val bytes: Long? = null,
  val heavy: Boolean = false,
)

@Immutable
data class RepoCard(
  val id: Long,
  val fullName: String,
  val owner: String,
  val name: String,
  val avatarUrl: String,
  val stars: Int,
  val forks: Int,
  val language: String?,
  val license: String?,
  val topics: List<String>,
  val createdAtEpochMs: Long,
  val pushedAtEpochMs: Long,
  val tier: RepoTier,
  val qualityScore: Double,
  val velocityScore: Double,
  val hookEn: String,
  val hookZh: String?,
  val summaryEn: String,
  val summaryZh: String?,
  val installCmd: String?,
  val media: List<MediaItem>,
  val accentRgb: Int,
  val homepage: String?,
  val defaultBranch: String,
  val channels: List<String>,
  val sourceLabel: String? = null,
  val recommendReason: String? = null,
) {
  fun displayHook(preferChinese: Boolean = true): String =
    if (preferChinese && !hookZh.isNullOrBlank()) hookZh else hookEn

  fun displaySummary(preferChinese: Boolean = true): String =
    if (preferChinese && !summaryZh.isNullOrBlank()) summaryZh else summaryEn
}

@Immutable
data class ShardMeta(
  val channel: String,
  val path: String,
  val sha256: String,
  val count: Int,
  val bytes: Int,
)

@Immutable
data class FeedManifest(
  val schemaVersion: Int,
  val revision: Long,
  val generatedAtEpochMs: Long,
  val totalRepos: Int,
  val shards: Map<String, ShardMeta>,
)

fun packRgb(r: Int, g: Int, b: Int): Int {
  val rc = r.coerceIn(0, 255)
  val gc = g.coerceIn(0, 255)
  val bc = b.coerceIn(0, 255)
  return (0xFF shl 24) or (rc shl 16) or (gc shl 8) or bc
}
