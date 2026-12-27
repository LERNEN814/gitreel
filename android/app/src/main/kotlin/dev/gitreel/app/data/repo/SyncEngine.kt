package dev.gitreel.app.data.repo

import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.model.ShardParser
import dev.gitreel.app.data.remote.MirrorSyncClient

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
        val repos = ShardParser.parseShard(shardRaw)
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
}
