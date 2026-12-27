package dev.gitreel.app.data.repo

import dev.gitreel.app.data.model.InvalidShardException
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.model.ShardParser
import dev.gitreel.app.data.remote.MirrorSyncClient
import java.security.MessageDigest

sealed interface SyncOutcome {
  data class Updated(val channel: String, val count: Int, val revision: Long) : SyncOutcome
  data class Skipped(val reason: String) : SyncOutcome
  data class Failed(val reason: String) : SyncOutcome
}

class SyncEngine(
  private val mirrorClient: MirrorSyncClient,
  private val upsertRepos: suspend (List<RepoCard>) -> Unit,
  private val getLastGeneratedAtMs: suspend (String) -> Long,
  private val saveSyncMeta: suspend (channel: String, revision: Long, generatedAtMs: Long, sha256: String) -> Unit,
  private val mirrorBasesProvider: suspend () -> List<String>,
) {
  /**
   * Sequentially / failover fetches manifest + shard across configured mirrors.
   * Any malformed JSON, invalid schema_version, unsafe URL, or stale timestamp is rejected
   * BEFORE touching Room so existing hot buffers stay intact.
   */
  suspend fun syncManifestAndChannel(channelId: String): SyncOutcome {
    val mirrors = mirrorBasesProvider().map { it.trim().trimEnd('/') }.filter { it.isNotBlank() }
    if (mirrors.isEmpty()) return SyncOutcome.Skipped("no_mirrors")

    val lastKnownGen = getLastGeneratedAtMs(channelId)
    var lastError = "all_mirrors_failed"
    var sawStaleOnly = true

    for (base in mirrors) {
      try {
        val manifestRaw = mirrorClient.fetchText("$base/manifest.json")
        val manifest = ShardParser.parseManifest(manifestRaw)
        if (manifest.generatedAtEpochMs <= lastKnownGen) {
          lastError = "stale_manifest"
          continue
        }
        sawStaleOnly = false

        val shardMeta = manifest.shards[channelId] ?: manifest.shards["recommend"] ?: continue
        val shardRaw = mirrorClient.fetchText("$base/${shardMeta.path}")
        if (shardMeta.sha256.isNotBlank()) {
          val actualSha = sha256Hex(shardRaw)
          if (!actualSha.equals(shardMeta.sha256.trim(), ignoreCase = true)) {
            throw InvalidShardException("Shard SHA-256 mismatch for $channelId")
          }
        }
        val parsed = ShardParser.parseShardWithMeta(shardRaw)
        if (manifest.revision > 0L && parsed.revision > 0L && parsed.revision != manifest.revision) {
          throw InvalidShardException("Shard revision ${parsed.revision} != manifest ${manifest.revision}")
        }
        if (parsed.generatedAtEpochMs > 0L && parsed.generatedAtEpochMs < manifest.generatedAtEpochMs) {
          throw InvalidShardException("Shard timestamp older than manifest")
        }
        val repos = parsed.repos
        if (repos.isEmpty()) {
          lastError = "empty_shard"
          continue
        }

        upsertRepos(repos)
        saveSyncMeta(channelId, manifest.revision, manifest.generatedAtEpochMs, shardMeta.sha256)
        return SyncOutcome.Updated(channel = channelId, count = repos.size, revision = manifest.revision)
      } catch (e: Exception) {
        sawStaleOnly = false
        lastError = e.message ?: "sync_error"
      }
    }

    return if (sawStaleOnly && lastError == "stale_manifest") {
      SyncOutcome.Skipped("up_to_date")
    } else {
      SyncOutcome.Failed(lastError)
    }
  }

  private fun sha256Hex(raw: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
  }
}
