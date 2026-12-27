package dev.gitreel.app.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

class MirrorSyncClient(
  private val httpClient: OkHttpClient,
) {
  suspend fun fetchText(url: String): String = withContext(Dispatchers.IO) {
    val req = Request.Builder()
      .url(url)
      .header("Accept", "application/json")
      .header("User-Agent", "GitReel-Android/1.0")
      .get()
      .build()
    httpClient.newCall(req).execute().use { res ->
      if (!res.isSuccessful) throw IOException("Mirror HTTP ${res.code} for $url")
      res.body?.string() ?: throw IOException("Empty mirror body for $url")
    }
  }
}
