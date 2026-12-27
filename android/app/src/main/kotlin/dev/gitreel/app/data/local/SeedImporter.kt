package dev.gitreel.app.data.local

import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.model.ShardParser
import java.io.InputStream

class SeedImporter(
  private val countRepos: suspend () -> Int,
  private val upsertRepos: suspend (List<RepoCard>) -> Unit,
) {
  suspend fun importIfEmpty(assetOpener: (String) -> InputStream): Int {
    if (countRepos() > 0) return 0
    val manifestText = assetOpener("manifest.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
    val manifest = ShardParser.parseManifest(manifestText)
    val allRepos = LinkedHashMap<Long, RepoCard>()
    for (meta in manifest.shards.values) {
      val shardText = assetOpener(meta.path).bufferedReader(Charsets.UTF_8).use { it.readText() }
      val items = ShardParser.parseShard(shardText)
      for (repo in items) {
        allRepos[repo.id] = repo
      }
    }
    val list = allRepos.values.toList()
    if (list.isNotEmpty()) {
      upsertRepos(list)
    }
    return list.size
  }
}
