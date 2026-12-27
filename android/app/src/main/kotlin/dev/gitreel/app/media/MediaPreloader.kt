package dev.gitreel.app.media

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.size.Precision
import dev.gitreel.app.data.model.MediaItem
import dev.gitreel.app.data.model.MediaType
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.remote.WorkerRoutingInterceptor
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath
import java.io.File

data class MediaLoadPlan(
  val primaryUrl: String,
  val proxyFallbackUrl: String?,
  val staticFallbackUrl: String,
  val animateGif: Boolean,
)

fun upcomingPrewarmIndices(settledIndex: Int, totalSize: Int): List<Int> {
  if (totalSize <= 0 || settledIndex < 0) return emptyList()
  return buildList(2) {
    if (settledIndex + 1 in 0 until totalSize) add(settledIndex + 1)
    if (settledIndex + 2 in 0 until totalSize) add(settledIndex + 2)
  }
}

fun resolveMediaPlan(
  item: MediaItem,
  repoFullName: String,
  isMetered: Boolean,
  workerBaseUrl: String?,
): MediaLoadPlan {
  val animateGif = item.type == MediaType.GIF && !(item.heavy && isMetered)
  val staticOg = "https://opengraph.githubassets.com/1/$repoFullName"
  val primary = if (item.type == MediaType.GIF && !animateGif) staticOg else item.url
  val proxy = WorkerRoutingInterceptor.mediaProxyUrl(primary, workerBaseUrl)
  return MediaLoadPlan(
    primaryUrl = primary,
    proxyFallbackUrl = proxy,
    staticFallbackUrl = staticOg,
    animateGif = animateGif,
  )
}

fun resolveVideoUrl(rawVideoUrl: String, workerBaseUrl: String?): String =
  WorkerRoutingInterceptor.mediaProxyUrl(rawVideoUrl, workerBaseUrl) ?: rawVideoUrl

class MediaPreloader(
  private val context: Context,
  val imageLoader: ImageLoader,
) {
  companion object {
    fun buildImageLoader(context: Context, okHttpClient: OkHttpClient): ImageLoader {
      val appCtx = context.applicationContext
      return ImageLoader.Builder(appCtx)
        .components {
          add(OkHttpNetworkFetcherFactory(callFactory = { okHttpClient }))
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            add(AnimatedImageDecoder.Factory())
          } else {
            add(GifDecoder.Factory())
          }
        }
        .memoryCache {
          MemoryCache.Builder()
            .maxSizePercent(appCtx, 0.22)
            .build()
        }
        .diskCache {
          DiskCache.Builder()
            .directory(File(appCtx.cacheDir, "gitreel_img_cache").toOkioPath())
            .maxSizeBytes(150L * 1024L * 1024L)
            .build()
        }
        .build()
    }
  }

  fun isMeteredNetwork(): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    return runCatching { cm?.isActiveNetworkMetered ?: false }.getOrDefault(false)
  }

  /**
   * Pre-decodes the next 2 cards' cover images + avatars into Coil memory/disk cache
   * bounded to viewport width so vertical swipes land on ready pixels.
   */
  fun prewarmUpcoming(
    items: List<RepoCard>,
    settledIndex: Int,
    workerBaseUrl: String?,
    targetWidthPx: Int = 1080,
  ) {
    val metered = isMeteredNetwork()
    val targetHeightPx = (targetWidthPx * 2) / 3
    for (idx in upcomingPrewarmIndices(settledIndex, items.size)) {
      val repo = items[idx]
      val cover = repo.media.firstOrNull()
      if (cover != null && cover.type != MediaType.VIDEO) {
        val plan = resolveMediaPlan(cover, repo.fullName, metered, workerBaseUrl)
        val req = ImageRequest.Builder(context)
          .data(plan.primaryUrl)
          .size(targetWidthPx, targetHeightPx)
          .precision(Precision.INEXACT)
          .memoryCachePolicy(CachePolicy.ENABLED)
          .diskCachePolicy(CachePolicy.ENABLED)
          .build()
        imageLoader.enqueue(req)
      }
      val avatarReq = ImageRequest.Builder(context)
        .data(repo.avatarUrl)
        .size(96, 96)
        .memoryCachePolicy(CachePolicy.ENABLED)
        .diskCachePolicy(CachePolicy.ENABLED)
        .build()
      imageLoader.enqueue(avatarReq)
    }
  }
}
