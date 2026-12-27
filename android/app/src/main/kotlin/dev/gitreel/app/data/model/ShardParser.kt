package dev.gitreel.app.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.time.Instant

class InvalidShardException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

data class ParsedShard(
  val revision: Long,
  val generatedAtEpochMs: Long,
  val repos: List<RepoCard>,
)

@Serializable
private data class WireManifest(
  @SerialName("schema_version") val schemaVersion: Int = 0,
  val revision: Long = 0,
  @SerialName("generated_at") val generatedAt: String = "",
  @SerialName("total_repos") val totalRepos: Int = 0,
  val shards: Map<String, WireShardMeta> = emptyMap(),
)

@Serializable
private data class WireShardMeta(
  val path: String = "",
  val sha256: String = "",
  val count: Int = 0,
  val bytes: Int = 0,
)

@Serializable
private data class WireShard(
  @SerialName("schema_version") val schemaVersion: Int = 0,
  val channel: String = "",
  val revision: Long = 0,
  @SerialName("generated_at") val generatedAt: String = "",
  val items: List<WireRepoItem> = emptyList(),
)

@Serializable
private data class WireMediaItem(
  val type: String = "",
  val url: String = "",
  val kind: String = "shot",
  val w: Int? = null,
  val h: Int? = null,
  val bytes: Long? = null,
  val heavy: Boolean = false,
)

@Serializable
private data class WireRepoItem(
  val id: Long = 0,
  @SerialName("full_name") val fullName: String = "",
  val owner: String = "",
  val name: String = "",
  @SerialName("avatar_url") val avatarUrl: String = "",
  val stars: Int = -1,
  val forks: Int = -1,
  val language: String? = null,
  val license: String? = null,
  val topics: List<String> = emptyList(),
  @SerialName("created_at") val createdAt: String = "",
  @SerialName("pushed_at") val pushedAt: String = "",
  val tier: String = "",
  @SerialName("quality_score") val qualityScore: Double = 0.0,
  @SerialName("velocity_score") val velocityScore: Double = 0.0,
  @SerialName("hook_en") val hookEn: String = "",
  @SerialName("hook_zh") val hookZh: String? = null,
  @SerialName("summary_en") val summaryEn: String = "",
  @SerialName("summary_zh") val summaryZh: String? = null,
  @SerialName("install_cmd") val installCmd: String? = null,
  val media: List<WireMediaItem> = emptyList(),
  @SerialName("accent_rgb") val accentRgb: List<Int> = emptyList(),
  val homepage: String? = null,
  @SerialName("default_branch") val defaultBranch: String = "main",
  val channels: List<String> = listOf("recommend"),
)

object ShardParser {
  private val json = Json {
    ignoreUnknownKeys = true
    isLenient = false
    coerceInputValues = true
  }

  private val fullNameRe = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
  private val traversalRe = Regex("""(^|/)\.\.(/|$)|\\|%(2e|2f|5c)""", RegexOption.IGNORE_CASE)
  private val privateIpv4Re = Regex("""^(127\.|10\.|0\.|169\.254\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)""")

  fun parseManifest(raw: String): FeedManifest {
    val wire = try {
      json.decodeFromString(WireManifest.serializer(), raw)
    } catch (e: Exception) {
      throw InvalidShardException("Malformed manifest JSON", e)
    }
    if (wire.schemaVersion != 1) {
      throw InvalidShardException("Unsupported manifest schema_version=${wire.schemaVersion}")
    }
    val genMs = parseIsoEpoch(wire.generatedAt)
      ?: throw InvalidShardException("Invalid manifest generated_at=${wire.generatedAt}")
    if (wire.shards.isEmpty()) {
      throw InvalidShardException("Manifest contains no shards")
    }
    val mapped = wire.shards.mapValues { (channel, m) ->
      if (m.path.isBlank() || traversalRe.containsMatchIn(m.path)) {
        throw InvalidShardException("Unsafe shard path=${m.path}")
      }
      ShardMeta(channel = channel, path = m.path, sha256 = m.sha256, count = m.count, bytes = m.bytes)
    }
    return FeedManifest(
      schemaVersion = wire.schemaVersion,
      revision = wire.revision,
      generatedAtEpochMs = genMs,
      totalRepos = wire.totalRepos,
      shards = mapped,
    )
  }

  fun parseShard(raw: String): List<RepoCard> = parseShardWithMeta(raw).repos

  fun parseShardWithMeta(raw: String): ParsedShard {
    val wire = try {
      json.decodeFromString(WireShard.serializer(), raw)
    } catch (e: Exception) {
      throw InvalidShardException("Malformed shard JSON", e)
    }
    if (wire.schemaVersion != 1) {
      throw InvalidShardException("Unsupported shard schema_version=${wire.schemaVersion}")
    }
    if (wire.items.isEmpty()) {
      throw InvalidShardException("Shard has no items")
    }
    val seenIds = HashSet<Long>(wire.items.size)
    val repos = wire.items.map { item ->
      if (item.id <= 0 || !seenIds.add(item.id)) {
        throw InvalidShardException("Invalid or duplicate repo id=${item.id}")
      }
      if (!fullNameRe.matches(item.fullName)) {
        throw InvalidShardException("Invalid full_name=${item.fullName}")
      }
      if (item.stars < 0 || item.forks < 0) {
        throw InvalidShardException("Negative counts for ${item.fullName}")
      }
      val tier = when (item.tier.lowercase()) {
        "gem" -> RepoTier.GEM
        "rising" -> RepoTier.RISING
        "classic" -> RepoTier.CLASSIC
        else -> throw InvalidShardException("Invalid tier=${item.tier}")
      }
      val branch = item.defaultBranch.ifBlank { "main" }
      val expandedMedia = item.media.take(5).map { m ->
        val url = expandAndValidateMediaUrl(m.url, item.fullName, branch)
          ?: throw InvalidShardException("Unsafe media url=${m.url}")
        val type = when (m.type.lowercase()) {
          "video" -> MediaType.VIDEO
          "gif" -> MediaType.GIF
          "img" -> MediaType.IMG
          else -> throw InvalidShardException("Unknown media type=${m.type}")
        }
        val kind = when (m.kind.lowercase()) {
          "demo" -> MediaKind.DEMO
          "shot" -> MediaKind.SHOT
          "arch" -> MediaKind.ARCH
          "og" -> MediaKind.OG
          else -> MediaKind.SHOT
        }
        MediaItem(
          type = type,
          url = url,
          kind = kind,
          width = m.w,
          height = m.h,
          bytes = m.bytes,
          heavy = m.heavy,
        )
      }
      val rgb = if (item.accentRgb.size == 3) {
        packRgb(item.accentRgb[0], item.accentRgb[1], item.accentRgb[2])
      } else {
        packRgb(59, 130, 246)
      }
      val safeHomepage = item.homepage?.let { validatePublicHttpsUrl(it) }
      val owner = item.owner.ifBlank { item.fullName.substringBefore('/') }
      val repoName = item.name.ifBlank { item.fullName.substringAfter('/') }
      val safeAvatar = validatePublicHttpsUrl(item.avatarUrl) ?: "https://github.com/$owner.png?size=96"
      RepoCard(
        id = item.id,
        fullName = item.fullName,
        owner = owner,
        name = repoName,
        avatarUrl = safeAvatar,
        stars = item.stars,
        forks = item.forks,
        language = item.language?.takeIf { it.isNotBlank() },
        license = item.license?.takeIf { it.isNotBlank() },
        topics = item.topics.take(6),
        createdAtEpochMs = parseIsoEpoch(item.createdAt) ?: 0L,
        pushedAtEpochMs = parseIsoEpoch(item.pushedAt) ?: 0L,
        tier = tier,
        qualityScore = item.qualityScore,
        velocityScore = item.velocityScore,
        hookEn = item.hookEn.ifBlank { item.fullName },
        hookZh = item.hookZh?.takeIf { it.isNotBlank() },
        summaryEn = item.summaryEn,
        summaryZh = item.summaryZh?.takeIf { it.isNotBlank() },
        installCmd = item.installCmd?.takeIf { it.isNotBlank() },
        media = expandedMedia.ifEmpty {
          listOf(
            MediaItem(
              type = MediaType.IMG,
              url = "https://opengraph.githubassets.com/1/${item.fullName}",
              kind = MediaKind.OG,
            )
          )
        },
        accentRgb = rgb,
        homepage = safeHomepage,
        defaultBranch = branch,
        channels = item.channels.ifEmpty { listOf("recommend") },
      )
    }
    return ParsedShard(
      revision = wire.revision,
      generatedAtEpochMs = parseIsoEpoch(wire.generatedAt) ?: 0L,
      repos = repos,
    )
  }

  fun validatePublicHttpsUrl(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.length > 2048 || trimmed.any { it.isWhitespace() }) return null
    val parsed = trimmed.toHttpUrlOrNull() ?: return null
    if (parsed.scheme != "https") return null
    if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null
    if (parsed.port != 443) return null
    val host = parsed.host.lowercase()
    if (
      host.isBlank() ||
      host == "localhost" ||
      host.endsWith(".local") ||
      host.contains(':') ||
      privateIpv4Re.containsMatchIn(host)
    ) {
      return null
    }
    return trimmed
  }

  fun expandAndValidateMediaUrl(raw: String, fullName: String, branch: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.length > 2048) return null
    if (trimmed.startsWith("@")) {
      val rel = trimmed.drop(1)
      if (rel.isEmpty() || rel.startsWith("/") || traversalRe.containsMatchIn(rel)) return null
      return "https://raw.githubusercontent.com/$fullName/$branch/$rel"
    }
    return validatePublicHttpsUrl(trimmed)
  }

  fun parseIsoEpoch(iso: String?): Long? {
    if (iso.isNullOrBlank()) return null
    return try {
      Instant.parse(iso).toEpochMilli()
    } catch (_: Exception) {
      null
    }
  }
}
