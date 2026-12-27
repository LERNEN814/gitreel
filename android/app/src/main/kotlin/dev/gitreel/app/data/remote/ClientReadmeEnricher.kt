package dev.gitreel.app.data.remote

import dev.gitreel.app.data.model.MediaItem
import dev.gitreel.app.data.model.MediaKind
import dev.gitreel.app.data.model.MediaType
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.model.RepoTier
import dev.gitreel.app.data.model.ShardParser
import dev.gitreel.app.data.model.packRgb
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

object ClientReadmeEnricher {
  private val badMediaRe = Regex(
    "(shields\\.io|badgen\\.net|codecov|travis-ci|circleci|opencollective|star-history|sponsor|badge|favicon|\\.svg([?#].*)?\$)",
    RegexOption.IGNORE_CASE,
  )
  private val mdImgRe = Regex("""!\[([^\]]*)\]\(([^)\s]+)(?:\s+"[^"]*")?\)""")
  private val htmlMediaRe = Regex("""<(?:img|video|source)\b[^>]*?\bsrc=["']([^"']+)["'][^>]*>""", RegexOption.IGNORE_CASE)
  private val codeFenceRe = Regex("""```[a-zA-Z0-9_-]*\n([\s\S]*?)```""")
  private val safePkgRe = Regex("""^(npm|pnpm|yarn|bun|pip|uv|brew|cargo|go|docker|git|gradle|winget)\b""", RegexOption.IGNORE_CASE)
  private val unsafeInstallRe = Regex(
    """(\|\s*(sudo\s+)?((ba|z|fi)?sh|python\d*|perl|ruby|node)\b|^\s*sudo\b|\b(curl|wget)\b[^|]*\|\s*|--privileged|\s-v\s+/:/|\brm\s+-rf\b|<[^>\s]+>|YOUR_)""",
    RegexOption.IGNORE_CASE,
  )

  private val langRgbMap = mapOf(
    "rust" to packRgb(222, 114, 71),
    "kotlin" to packRgb(169, 123, 255),
    "typescript" to packRgb(49, 120, 198),
    "javascript" to packRgb(241, 224, 90),
    "python" to packRgb(53, 114, 165),
    "go" to packRgb(0, 173, 216),
    "c++" to packRgb(243, 75, 125),
    "swift" to packRgb(240, 81, 56),
  )

  fun enrichDto(dto: GitHubRepoDto, readmeMd: String?, sourceLabel: String? = null): RepoCard {
    val branch = dto.defaultBranch.ifBlank { "main" }
    val media = extractMedia(readmeMd.orEmpty(), dto.fullName, branch)
    val installCmd = extractInstall(readmeMd.orEmpty())
    val desc = dto.description?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
    val hookEn = (desc.ifBlank { dto.fullName }).take(80)
    val summaryEn = extractSummary(readmeMd.orEmpty(), desc).take(220)

    val createdMs = ShardParser.parseIsoEpoch(dto.createdAt) ?: 0L
    val pushedMs = ShardParser.parseIsoEpoch(dto.pushedAt) ?: createdMs
    val tier = when {
      dto.stargazersCount < 2000 -> RepoTier.GEM
      dto.stargazersCount < 10000 -> RepoTier.RISING
      else -> RepoTier.CLASSIC
    }
    val ageDays = if (createdMs > 0L) max(1.0, (System.currentTimeMillis() - createdMs) / 86_400_000.0) else 90.0
    val velocity = min(100.0, log10(dto.stargazersCount / ageDays + 1.0) * 38.0)
    val quality = log10(dto.stargazersCount + 1.0) * 12.0 + velocity * 0.45 + if (media.any { it.kind != MediaKind.OG }) 12.0 else 0.0

    val channels = buildList {
      add("recommend")
      if (tier == RepoTier.GEM) add("gems")
      if (tier == RepoTier.RISING) add("rising")
      dto.language?.lowercase()?.let { add(it) }
    }

    return RepoCard(
      id = dto.id,
      fullName = dto.fullName,
      owner = dto.owner.login.ifBlank { dto.fullName.substringBefore('/') },
      name = dto.name.ifBlank { dto.fullName.substringAfter('/') },
      avatarUrl = ShardParser.validatePublicHttpsUrl(dto.owner.avatarUrl)
        ?: "https://github.com/${dto.owner.login}.png?size=96",
      stars = dto.stargazersCount.coerceAtLeast(0),
      forks = dto.forksCount.coerceAtLeast(0),
      language = dto.language,
      license = dto.license?.spdxId?.takeIf { it != "NOASSERTION" },
      topics = dto.topics.take(6),
      createdAtEpochMs = createdMs,
      pushedAtEpochMs = pushedMs,
      tier = tier,
      qualityScore = quality,
      velocityScore = velocity,
      hookEn = hookEn,
      hookZh = null,
      summaryEn = summaryEn,
      summaryZh = null,
      installCmd = installCmd,
      media = media,
      accentRgb = langRgbMap[dto.language?.lowercase()] ?: packRgb(59, 130, 246),
      homepage = dto.homepage?.let { ShardParser.validatePublicHttpsUrl(it) },
      defaultBranch = branch,
      channels = channels,
      sourceLabel = sourceLabel,
    )
  }

  private fun extractMedia(md: String, fullName: String, branch: String): List<MediaItem> {
    val noCode = md.replace(codeFenceRe, "\n")
    val found = mutableListOf<MediaItem>()
    val seen = mutableSetOf<String>()

    fun tryAdd(rawUrl: String, alt: String) {
      if (found.size >= 4) return
      val raw = rawUrl.trim()
      val normalized = if (raw.startsWith("https://")) {
        ShardParser.expandAndValidateMediaUrl(raw, fullName, branch)
      } else if (!raw.startsWith("http:") && !raw.startsWith("data:") && !raw.startsWith("javascript:") && !raw.startsWith("/")) {
        ShardParser.expandAndValidateMediaUrl("@${raw.removePrefix("./")}", fullName, branch)
      } else null
      if (normalized == null || !seen.add(normalized) || badMediaRe.containsMatchIn(normalized)) return
      val lower = normalized.substringBefore('?').substringBefore('#').lowercase()
      val type = when {
        lower.endsWith(".mp4") || lower.endsWith(".webm") -> MediaType.VIDEO
        lower.endsWith(".gif") -> MediaType.GIF
        lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".webp") -> MediaType.IMG
        else -> return
      }
      val kind = if ("demo" in alt.lowercase() || "demo" in lower) MediaKind.DEMO else MediaKind.SHOT
      found.add(MediaItem(type = type, url = normalized, kind = kind))
    }

    for (match in mdImgRe.findAll(noCode)) {
      tryAdd(match.groupValues[2], match.groupValues[1])
      if (found.size >= 4) break
    }
    if (found.size < 4) {
      for (match in htmlMediaRe.findAll(noCode)) {
        tryAdd(match.groupValues[1], "")
        if (found.size >= 4) break
      }
    }
    if (found.isEmpty()) {
      found.add(
        MediaItem(
          type = MediaType.IMG,
          url = "https://opengraph.githubassets.com/1/$fullName",
          kind = MediaKind.OG,
        ),
      )
    }
    return found
  }

  private fun extractInstall(md: String): String? {
    for (match in codeFenceRe.findAll(md)) {
      for (raw in match.groupValues[1].lines()) {
        val line = raw.trim().removePrefix("$ ").trim()
        if (line.isBlank() || line.startsWith("#") || line.length > 140) continue
        if (unsafeInstallRe.containsMatchIn(line)) continue
        if (safePkgRe.containsMatchIn(line)) return line
      }
    }
    return null
  }

  private fun extractSummary(md: String, fallback: String): String {
    val cleaned = md
      .replace(codeFenceRe, "\n\n")
      .replace(mdImgRe, " ")
      .replace(Regex("<[^>]+>"), " ")
    for (para in cleaned.split(Regex("\\n\\s*\\n"))) {
      val text = para.lines().filterNot { it.trim().startsWith("#") }.joinToString(" ")
        .replace(Regex("[*`~>#]"), "")
        .replace(Regex("\\s+"), " ")
        .trim()
      if (text.length >= 35 && !text.contains("License", ignoreCase = true)) return text
    }
    return fallback
  }
}
