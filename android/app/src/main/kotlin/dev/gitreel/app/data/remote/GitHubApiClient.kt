package dev.gitreel.app.data.remote

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

class GitHubHttpException(
  val statusCode: Int,
  message: String,
) : IOException(message)

@Immutable
@Serializable
data class GitHubUser(
  val id: Long = 0,
  val login: String = "",
  @SerialName("avatar_url") val avatarUrl: String = "",
  val name: String? = null,
  val bio: String? = null,
  val followers: Int = 0,
  val following: Int = 0,
  @SerialName("public_repos") val publicRepos: Int = 0,
)

@Serializable
data class GitHubLicenseDto(
  @SerialName("spdx_id") val spdxId: String? = null,
)

@Serializable
data class GitHubRepoDto(
  val id: Long = 0,
  @SerialName("full_name") val fullName: String = "",
  val name: String = "",
  val owner: GitHubUser = GitHubUser(),
  val description: String? = null,
  @SerialName("stargazers_count") val stargazersCount: Int = 0,
  @SerialName("forks_count") val forksCount: Int = 0,
  val language: String? = null,
  val topics: List<String> = emptyList(),
  val license: GitHubLicenseDto? = null,
  @SerialName("created_at") val createdAt: String? = null,
  @SerialName("pushed_at") val pushedAt: String? = null,
  @SerialName("default_branch") val defaultBranch: String = "main",
  val homepage: String? = null,
  val fork: Boolean = false,
  val archived: Boolean = false,
  val disabled: Boolean = false,
  val private: Boolean = false,
)

@Serializable
private data class GitHubSearchResponse(
  val items: List<GitHubRepoDto> = emptyList(),
)

class GitHubApiClient(
  private val httpClient: OkHttpClient,
  private val apiBaseUrl: String = "https://api.github.com",
  private val rawBaseUrl: String = "https://raw.githubusercontent.com",
  private val tokenProvider: () -> String?,
) {
  private val json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
  }

  private fun baseRequest(url: String, requireAuth: Boolean = false): Request.Builder {
    val builder = Request.Builder()
      .url(url)
      .header("Accept", "application/vnd.github+json")
      .header("X-GitHub-Api-Version", "2022-11-28")
      .header("User-Agent", "GitReel-Android/1.0")
    val token = tokenProvider()?.trim()
    if (!token.isNullOrEmpty()) {
      builder.header("Authorization", "Bearer $token")
    } else if (requireAuth) {
      throw IOException("GitHub sign-in required")
    }
    return builder
  }

  private fun apiUrl(vararg segments: String, query: Map<String, String> = emptyMap()): String {
    val builder = apiBaseUrl.toHttpUrl().newBuilder()
    for (seg in segments) {
      if (seg.isNotEmpty()) builder.addPathSegment(seg)
    }
    for ((k, v) in query) {
      builder.addQueryParameter(k, v)
    }
    return builder.build().toString()
  }

  private fun splitRepo(fullName: String): Pair<String, String> {
    val owner = fullName.substringBefore('/').trim()
    val repo = fullName.substringAfter('/', "").trim()
    require(owner.isNotEmpty() && repo.isNotEmpty() && !repo.contains('/')) { "Invalid repo full_name: $fullName" }
    return owner to repo
  }

  suspend fun fetchAuthenticatedUser(explicitToken: String? = null): GitHubUser = withContext(Dispatchers.IO) {
    val token = explicitToken?.trim() ?: tokenProvider()?.trim()
      ?: throw IOException("Missing token")
    val req = Request.Builder()
      .url(apiUrl("user"))
      .header("Accept", "application/vnd.github+json")
      .header("X-GitHub-Api-Version", "2022-11-28")
      .header("Authorization", "Bearer $token")
      .header("User-Agent", "GitReel-Android/1.0")
      .get()
      .build()
    httpClient.newCall(req).execute().use { res ->
      if (!res.isSuccessful) throw GitHubHttpException(res.code, "GitHub /user HTTP ${res.code}")
      val body = res.body?.string() ?: throw IOException("Empty /user body")
      json.decodeFromString(GitHubUser.serializer(), body)
    }
  }

  suspend fun fetchUserProfile(login: String): GitHubUser = withContext(Dispatchers.IO) {
    val req = baseRequest(apiUrl("users", login.trim())).get().build()
    httpClient.newCall(req).execute().use { res ->
      if (!res.isSuccessful) throw GitHubHttpException(res.code, "GitHub user HTTP ${res.code}")
      json.decodeFromString(GitHubUser.serializer(), res.body?.string().orEmpty())
    }
  }

  suspend fun fetchUserRepos(login: String, perPage: Int = 30): List<GitHubRepoDto> = withContext(Dispatchers.IO) {
    val req = baseRequest(
      apiUrl("users", login.trim(), "repos", query = mapOf("sort" to "updated", "per_page" to perPage.toString())),
    ).get().build()
    httpClient.newCall(req).execute().use { res ->
      if (!res.isSuccessful) throw GitHubHttpException(res.code, "GitHub user repos HTTP ${res.code}")
      json.decodeFromString(ListSerializer(GitHubRepoDto.serializer()), res.body?.string().orEmpty())
    }
  }

  suspend fun fetchRepo(fullName: String): GitHubRepoDto = withContext(Dispatchers.IO) {
    val (owner, repo) = splitRepo(fullName)
    val req = baseRequest(apiUrl("repos", owner, repo)).get().build()
    httpClient.newCall(req).execute().use { res ->
      if (!res.isSuccessful) throw GitHubHttpException(res.code, "GitHub repo HTTP ${res.code}")
      json.decodeFromString(GitHubRepoDto.serializer(), res.body?.string().orEmpty())
    }
  }

  suspend fun searchRepositories(query: String, sort: String = "stars", perPage: Int = 20): List<GitHubRepoDto> =
    withContext(Dispatchers.IO) {
      val url = apiUrl(
        "search",
        "repositories",
        query = mapOf(
          "q" to query,
          "sort" to sort,
          "order" to "desc",
          "per_page" to perPage.coerceIn(1, 50).toString(),
        ),
      )
      val req = baseRequest(url).get().build()
      httpClient.newCall(req).execute().use { res ->
        if (!res.isSuccessful) throw GitHubHttpException(res.code, "GitHub search HTTP ${res.code}")
        val body = res.body?.string().orEmpty()
        json.decodeFromString(GitHubSearchResponse.serializer(), body).items
      }
    }

  suspend fun fetchStarredRepos(perPage: Int = 50): List<GitHubRepoDto> = withContext(Dispatchers.IO) {
    val req = baseRequest(
      apiUrl("user", "starred", query = mapOf("per_page" to perPage.toString())),
      requireAuth = true,
    ).get().build()
    httpClient.newCall(req).execute().use { res ->
      if (!res.isSuccessful) throw GitHubHttpException(res.code, "GitHub starred HTTP ${res.code}")
      json.decodeFromString(ListSerializer(GitHubRepoDto.serializer()), res.body?.string().orEmpty())
    }
  }

  suspend fun fetchFollowing(perPage: Int = 30): List<GitHubUser> = withContext(Dispatchers.IO) {
    val req = baseRequest(
      apiUrl("user", "following", query = mapOf("per_page" to perPage.toString())),
      requireAuth = true,
    ).get().build()
    httpClient.newCall(req).execute().use { res ->
      if (!res.isSuccessful) throw GitHubHttpException(res.code, "GitHub following HTTP ${res.code}")
      json.decodeFromString(ListSerializer(GitHubUser.serializer()), res.body?.string().orEmpty())
    }
  }

  suspend fun setStarred(fullName: String, star: Boolean) = withContext(Dispatchers.IO) {
    val (owner, repo) = splitRepo(fullName)
    val builder = baseRequest(apiUrl("user", "starred", owner, repo), requireAuth = true)
    val req = if (star) {
      builder.put(ByteArray(0).toRequestBody(null)).build()
    } else {
      builder.delete().build()
    }
    httpClient.newCall(req).execute().use { res ->
      if (!res.isSuccessful && res.code != 204 && res.code != 304) {
        throw GitHubHttpException(res.code, "Star mutation HTTP ${res.code}")
      }
    }
  }

  suspend fun forkRepo(fullName: String): String = withContext(Dispatchers.IO) {
    val (owner, repo) = splitRepo(fullName)
    val req = baseRequest(apiUrl("repos", owner, repo, "forks"), requireAuth = true)
      .post("{}".toRequestBody("application/json".toMediaType()))
      .build()
    httpClient.newCall(req).execute().use { res ->
      if (!res.isSuccessful && res.code != 202) throw GitHubHttpException(res.code, "Fork HTTP ${res.code}")
      val dto = runCatching {
        json.decodeFromString(GitHubRepoDto.serializer(), res.body?.string().orEmpty())
      }.getOrNull()
      dto?.fullName?.ifBlank { fullName } ?: fullName
    }
  }

  suspend fun setFollowing(login: String, follow: Boolean) = withContext(Dispatchers.IO) {
    val builder = baseRequest(apiUrl("user", "following", login.trim()), requireAuth = true)
    val req = if (follow) {
      builder.put(ByteArray(0).toRequestBody(null)).build()
    } else {
      builder.delete().build()
    }
    httpClient.newCall(req).execute().use { res ->
      if (!res.isSuccessful && res.code != 204 && res.code != 304) {
        throw GitHubHttpException(res.code, "Follow mutation HTTP ${res.code}")
      }
    }
  }

  suspend fun fetchRawFile(fullName: String, branch: String, filePath: String): String? = withContext(Dispatchers.IO) {
    val (owner, repo) = runCatching { splitRepo(fullName) }.getOrElse { return@withContext null }
    val cleanBranch = branch.ifBlank { "main" }
    val urlBuilder = rawBaseUrl.toHttpUrl().newBuilder()
      .addPathSegment(owner)
      .addPathSegment(repo)
    cleanBranch.split('/').filter { it.isNotBlank() }.forEach { urlBuilder.addPathSegment(it) }
    filePath.split('/').filter { it.isNotBlank() }.forEach { urlBuilder.addPathSegment(it) }
    val req = Request.Builder()
      .url(urlBuilder.build())
      .header("User-Agent", "GitReel-Android/1.0")
      .get()
      .build()
    runCatching {
      httpClient.newCall(req).execute().use { res ->
        if (!res.isSuccessful) return@use null
        res.body?.string()?.take(250_000)
      }
    }.getOrNull()
  }

  suspend fun fetchReadme(fullName: String, branch: String, chineseOnly: Boolean = false): String? {
    val names = if (chineseOnly) {
      listOf("README.zh-CN.md", "README_CN.md", "README-zh-CN.md", "README-zh.md", "README.zh.md")
    } else {
      listOf("README.md", "readme.md", "README.markdown", "README.rst")
    }
    for (name in names) {
      val content = fetchRawFile(fullName, branch, name)
      if (!content.isNullOrBlank()) return content
    }
    return null
  }
}
