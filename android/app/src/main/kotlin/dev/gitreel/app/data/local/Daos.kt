package dev.gitreel.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface RepoDao {
  @Query("SELECT COUNT(*) FROM repos")
  suspend fun count(): Int

  @Query("SELECT * FROM repos ORDER BY quality_score DESC")
  suspend fun getAll(): List<RepoEntity>

  @Query("SELECT * FROM repos WHERE id IN (:ids)")
  suspend fun getByIds(ids: List<Long>): List<RepoEntity>

  @Query("SELECT * FROM repos WHERE full_name = :fullName LIMIT 1")
  suspend fun getByFullName(fullName: String): RepoEntity?

  @Query(
    """
    SELECT * FROM repos
    WHERE lower(full_name) LIKE '%' || lower(:query) || '%'
       OR lower(hook_en) LIKE '%' || lower(:query) || '%'
       OR lower(COALESCE(hook_zh, '')) LIKE '%' || lower(:query) || '%'
       OR lower(topics_json) LIKE '%' || lower(:query) || '%'
       OR lower(COALESCE(language, '')) LIKE '%' || lower(:query) || '%'
    ORDER BY quality_score DESC
    LIMIT :limit
    """,
  )
  suspend fun searchLocal(query: String, limit: Int = 50): List<RepoEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAll(items: List<RepoEntity>)
}

@Dao
interface SeenHistoryDao {
  @Query("SELECT * FROM seen_history")
  suspend fun getAll(): List<SeenHistoryEntity>

  @Query("SELECT * FROM seen_history ORDER BY seen_at DESC LIMIT :limit")
  fun observeRecent(limit: Int = 150): Flow<List<SeenHistoryEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entry: SeenHistoryEntity)

  @Query("DELETE FROM seen_history WHERE seen_at < :cutoffMs")
  suspend fun pruneOlderThan(cutoffMs: Long)
}

@Dao
interface TasteDao {
  @Query("SELECT * FROM taste_weights")
  suspend fun getAll(): List<TasteWeightEntity>

  @Query("SELECT * FROM taste_weights")
  fun observeAll(): Flow<List<TasteWeightEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAll(entries: List<TasteWeightEntity>)

  @Query("DELETE FROM taste_weights")
  suspend fun clearAll()
}

@Dao
interface CustomRadarDao {
  @Query("SELECT * FROM custom_radars ORDER BY created_at ASC")
  fun observeAll(): Flow<List<CustomRadarEntity>>

  @Query("SELECT * FROM custom_radars ORDER BY created_at ASC")
  suspend fun getAll(): List<CustomRadarEntity>

  @Query("SELECT * FROM custom_radars WHERE id = :id LIMIT 1")
  suspend fun getById(id: String): CustomRadarEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(radar: CustomRadarEntity)

  @Query("DELETE FROM custom_radars WHERE id = :id")
  suspend fun delete(id: String)
}

@Dao
interface SavedRepoDao {
  @Query("SELECT * FROM saved_repos WHERE bucket = :bucket ORDER BY saved_at DESC")
  fun observeBucket(bucket: String): Flow<List<SavedRepoEntity>>

  @Query("SELECT repo_id FROM saved_repos WHERE bucket = :bucket")
  suspend fun getIdsInBucket(bucket: String): List<Long>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entry: SavedRepoEntity)

  @Query("DELETE FROM saved_repos WHERE repo_id = :repoId AND bucket = :bucket")
  suspend fun remove(repoId: Long, bucket: String)

  @Query("DELETE FROM saved_repos WHERE bucket = :bucket")
  suspend fun clearBucket(bucket: String)
}

@Dao
interface BlockDao {
  @Query("SELECT * FROM blocks")
  suspend fun getAll(): List<BlockEntity>

  @Query("SELECT * FROM blocks ORDER BY created_at DESC")
  fun observeAll(): Flow<List<BlockEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(block: BlockEntity)

  @Query("DELETE FROM blocks WHERE kind = :kind AND value = :value")
  suspend fun delete(kind: String, value: String)
}

@Dao
interface FeedQueueDao {
  @Query("SELECT * FROM feed_queue WHERE channel_id = :channelId ORDER BY position ASC")
  suspend fun getForChannel(channelId: String): List<FeedQueueEntity>

  @Query("DELETE FROM feed_queue WHERE channel_id = :channelId")
  suspend fun clearChannel(channelId: String)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertAll(entries: List<FeedQueueEntity>)

  @Transaction
  suspend fun replaceChannel(channelId: String, entries: List<FeedQueueEntity>) {
    clearChannel(channelId)
    if (entries.isNotEmpty()) insertAll(entries)
  }
}

@Dao
interface ShardSyncMetaDao {
  @Query("SELECT * FROM shard_sync_meta WHERE channel = :channel LIMIT 1")
  suspend fun get(channel: String): ShardSyncMetaEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(meta: ShardSyncMetaEntity)
}

@Dao
interface ReadmeCacheDao {
  @Query("SELECT * FROM readme_cache WHERE full_name = :fullName AND lang = :lang LIMIT 1")
  suspend fun get(fullName: String, lang: String): ReadmeCacheEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entry: ReadmeCacheEntity)
}
