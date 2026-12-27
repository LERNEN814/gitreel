package dev.gitreel.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
  entities = [
    RepoEntity::class,
    SeenHistoryEntity::class,
    TasteWeightEntity::class,
    CustomRadarEntity::class,
    SavedRepoEntity::class,
    BlockEntity::class,
    FeedQueueEntity::class,
    ShardSyncMetaEntity::class,
    ReadmeCacheEntity::class,
  ],
  version = 1,
  exportSchema = false,
)
abstract class GitReelDatabase : RoomDatabase() {
  abstract fun repoDao(): RepoDao
  abstract fun seenDao(): SeenHistoryDao
  abstract fun tasteDao(): TasteDao
  abstract fun radarDao(): CustomRadarDao
  abstract fun savedDao(): SavedRepoDao
  abstract fun blockDao(): BlockDao
  abstract fun feedQueueDao(): FeedQueueDao
  abstract fun shardSyncMetaDao(): ShardSyncMetaDao
  abstract fun readmeCacheDao(): ReadmeCacheDao

  companion object {
    fun build(context: Context): GitReelDatabase = Room.databaseBuilder(
      context.applicationContext,
      GitReelDatabase::class.java,
      "gitreel.db",
    )
      .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
      .fallbackToDestructiveMigration(dropAllTables = true)
      .build()
  }
}
