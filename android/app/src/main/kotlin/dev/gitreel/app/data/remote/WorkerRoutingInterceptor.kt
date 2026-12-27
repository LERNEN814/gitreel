package dev.gitreel.app.data.remote

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import java.net.URLEncoder

class WorkerRoutingInterceptor(
  private val workerBaseUrlProvider: () -> String?,
) : Interceptor {

  override fun intercept(chain: Interceptor.Chain): Response {
    val req = chain.request()
    val worker = workerBaseUrlProvider()?.trim()?.trimEnd('/')
    if (worker.isNullOrBlank()) return chain.proceed(req)

    val rewritten = rewriteUrl(req.url.toString(), worker)
    if (rewritten == req.url.toString()) return chain.proceed(req)

    val newHttpUrl = rewritten.toHttpUrlOrNull() ?: return chain.proceed(req)
    return chain.proceed(req.newBuilder().url(newHttpUrl).build())
  }

  companion object {
    fun rewriteUrl(originalUrl: String, workerBaseUrl: String?): String {
      val base = workerBaseUrl?.trim()?.trimEnd('/')
      if (base.isNullOrBlank() || !base.startsWith("https://")) return originalUrl
      val parsed = originalUrl.toHttpUrlOrNull() ?: return originalUrl
      val host = parsed.host.lowercase()
      val query = parsed.encodedQuery?.let { "?$it" }.orEmpty()

      return when {
        host == "api.github.com" -> "$base/gh${parsed.encodedPath}$query"
        host == "raw.githubusercontent.com" -> mediaProxyUrl(originalUrl, base) ?: originalUrl
        host == "github.com" && parsed.encodedPath == "/login/device/code" ->
          "$base/oauth/device/code$query"
        host == "github.com" && parsed.encodedPath == "/login/oauth/access_token" ->
          "$base/oauth/access_token$query"
        else -> originalUrl
      }
    }

    fun mediaProxyUrl(rawMediaUrl: String, workerBaseUrl: String?): String? {
      val base = workerBaseUrl?.trim()?.trimEnd('/')
      if (base.isNullOrBlank() || !base.startsWith("https://")) return null
      if (!rawMediaUrl.startsWith("https://")) return null
      val encoded = URLEncoder.encode(rawMediaUrl, Charsets.UTF_8.name())
      return "$base/media?u=$encoded"
    }
  }
}
