package dev.gitreel.app

import android.app.Application
import dev.gitreel.app.data.local.GitReelDatabase
import dev.gitreel.app.data.local.KeystoreTokenStore
import dev.gitreel.app.data.local.PreferencesStore
import dev.gitreel.app.data.local.SeedImporter
import dev.gitreel.app.data.local.ShardSyncMetaEntity
import dev.gitreel.app.data.remote.ByokTranslatorClient
import dev.gitreel.app.data.remote.DeviceAuthClient
import dev.gitreel.app.data.remote.GitHubApiClient
import dev.gitreel.app.data.remote.MirrorSyncClient
import dev.gitreel.app.data.remote.WorkerRoutingInterceptor
import dev.gitreel.app.data.repo.AuthRepository
import dev.gitreel.app.data.repo.FeedRepository
import dev.gitreel.app.data.repo.PersonalRecallService
import dev.gitreel.app.data.repo.RoomFeedStorage
import dev.gitreel.app.data.repo.SyncEngine
import dev.gitreel.app.media.MediaPreloader
import dev.gitreel.app.media.SharedVideoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class GitReelApp : Application() {
  lateinit var container: AppContainer
    private set

  override fun onCreate() {
    super.onCreate()
    container = AppContainer(this)
  }
}

class AppContainer(private val app: Application) {
  val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  val database: GitReelDatabase = GitReelDatabase.build(app)
  val tokenStore: KeystoreTokenStore = KeystoreTokenStore.create(app)
  val preferencesStore = PreferencesStore(app, tokenStore)
  val preferencesState: StateFlow<dev.gitreel.app.data.model.UserPreferences> =
    preferencesStore.preferences.stateIn(
      scope = appScope,
      started = SharingStarted.Eagerly,
      initialValue = dev.gitreel.app.data.model.UserPreferences(),
    )

  val okHttpClient: OkHttpClient = OkHttpClient.Builder()
    .addInterceptor(WorkerRoutingInterceptor { preferencesState.value.customWorkerUrl.ifBlank { null } })
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .writeTimeout(15, TimeUnit.SECONDS)
    .build()

  val imageLoader = MediaPreloader.buildImageLoader(app, okHttpClient)
  val mediaPreloader = MediaPreloader(app, imageLoader)
  val sharedVideoPlayer = SharedVideoPlayer(app)

  val apiClient = GitHubApiClient(
    httpClient = okHttpClient,
    tokenProvider = { tokenStore.readToken() },
  )
  val deviceAuthClient = DeviceAuthClient(okHttpClient)
  val byokTranslatorClient = ByokTranslatorClient(okHttpClient)
  val mirrorSyncClient = MirrorSyncClient(okHttpClient)

  val feedStorage = RoomFeedStorage(database)
  val authRepository = AuthRepository(tokenStore, apiClient, deviceAuthClient)
  val personalRecallService = PersonalRecallService(apiClient, feedStorage)

  val syncEngine = SyncEngine(
    mirrorClient = mirrorSyncClient,
    upsertRepos = { feedStorage.upsertRepos(it) },
    getLastGeneratedAtMs = { ch -> database.shardSyncMetaDao().get(ch)?.generatedAtMs ?: 0L },
    saveSyncMeta = { ch, rev, genMs, sha ->
      database.shardSyncMetaDao().upsert(ShardSyncMetaEntity(ch, rev, genMs, sha, System.currentTimeMillis()))
    },
    mirrorBasesProvider = {
      val prefs = preferencesStore.current()
      buildList {
        if (prefs.customWorkerUrl.isNotBlank()) add("${prefs.customWorkerUrl}/shards")
        if (prefs.customShardBaseUrl.isNotBlank()) add(prefs.customShardBaseUrl)
        if (BuildConfig.DEFAULT_JSDELIVR_BASE_URL.isNotBlank() && !BuildConfig.DEFAULT_JSDELIVR_BASE_URL.contains("your-org")) {
          add(BuildConfig.DEFAULT_JSDELIVR_BASE_URL)
        }
        if (BuildConfig.DEFAULT_SHARD_BASE_URL.isNotBlank() && !BuildConfig.DEFAULT_SHARD_BASE_URL.contains("your-org")) {
          add(BuildConfig.DEFAULT_SHARD_BASE_URL)
        }
      }
    },
  )

  val feedRepository = FeedRepository(
    storage = feedStorage,
    preferencesProvider = { preferencesStore.current() },
    triggerBackgroundSync = { channelId ->
      appScope.launch {
        syncEngine.syncManifestAndChannel(channelId)
        if (authRepository.isSignedIn) {
          if (channelId.startsWith("radar:")) {
            feedStorage.getCustomRadar(channelId)?.let { personalRecallService.fetchLiveRadarAndEnrich(it) }
          } else {
            personalRecallService.enrichAndIngestForSignedInUser()
          }
        }
      }
    },
  )

  val seedImporter = SeedImporter(
    countRepos = { database.repoDao().count() },
    upsertRepos = { feedStorage.upsertRepos(it) },
  )

  suspend fun ensureSeeded() {
    runCatching {
      seedImporter.importIfEmpty { rel -> app.assets.open("seed/$rel") }
    }
  }
}
