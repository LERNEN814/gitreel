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

  suspend fun fetchAuthenticatedUser(explicitToken: String? = null): GitHubUser = withContext(Dispatchers.IO) {
    val token = explicitToken?.trim() ?: tokenProvider()?.trim()
      ?: throw IOException("Missing token")
    val req = Request.Builder()
      .url("$apiBaseUrl/user")
      .header("Accept", "application/vnd.github+json")
      .header("Authorization", "Bearer $token")
      .header("User-Agent", "GitReel-Android/1.0")
      .get()
      .build()
    httpClient.newCall(req).execute().use { res ->
      if (!res.isSuccessful) throw IOException("GitHub /user HTTP ${res.code}")
      val body = res.body?.string() ?: throw IOException("Empty /user body")
      json.decodeFromString(GitHubUser.serializer(), body)
    }
  }

  suspend fun fetchUserProfile(login: String): GitHubUser = withContext(Dispatchers.IO) {
    val req = baseRequest("$apiBaseUrl/users/$login").get().build()
    httpClient.newCall(req).execute().use { res ->
      if (!res.isSuccessful) throw IOException("GitHub user HTTP ${res.code}")
      json.decodeFromString(GitHubUser.serializer(), res.body?.string().orEmpty())
    }
  }

  suspend fun fetchUserRepos(login: String, perPage: Int = 30): List<GitHubRepoDto> = withContext(Dispatchers.IO) {
    val req = baseRequest("$apiBaseUrl/users/$login/repos?sort=updated&per_page=$perPage").get().build()
    httpClient.newCall(req).execute().use { res ->
      if (!res.isSuccessful) throw IOException("GitHub user repos HTTP ${res.code}")
      json.decodeFromString(ListSerializer(GitHubRepoDto.serializer()), res.body?.string().orEmpty())
    }
  }

  suspend fun fetchRepo(fullName: String): GitHubRepoDto = withContext(Dispatchers.IO) {
    val req = baseRequest("$apiBaseUrl/repos/$fullName").get().build()
    httpClient.newCall(req).execute().use { res ->
      if (!res.isSuccessful) throw IOException("GitHub repo HTTP ${res.code}")
      json.decodeFromString(GitHubRepoDto.serializer(), res.body?.string().orEmpty())
    }
  }

  suspend fun searchRepositories(query: String, sort: String = "stars", perPage: Int = 20): List<GitHubRepoDto> =
    withContext(Dispatchers.IO) {
      val url = "$apiBaseUrl/search/repositories".toHttpUrl().newBuilder()
        .addQueryParameter("q", query)
        .addQueryParameter("sort", sort)
        .addQueryParameter("order", "desc")
        .addQueryParameter("per_page", perPage.coerceIn(1, 50).toString())
        .build()
      val req = baseRequest(url.toString()).get().build()
      httpClient.newCall(req).execute().use { res ->
        if (!res.isSuccessful) throw IOException("GitHub search HTTP ${res.code}")
        val body = res.body?.string().orEmpty()
        json.decodeFromString(GitHubSearchResponse.serializer(), body).items
      }
    }

  suspend fun fetchStarredRepos(perPage: Int = 50): List<GitHubRepoDto> = withContext(Dispatchers.IO) {
    val req = baseRequest("$apiBaseUrl/user/starred?per_page=$perPage", requireAuth = true).get().build()
    httpClient.newCall(req).execute().use { res ->
      if (!res.isSuccessful) throw IOException("GitHub starred HTTP ${res.code}")
      json.decodeFromString(ListSerializer(GitHubRepoDto.serializer()), res.body?.string().orEmpty())
    }
  }

  suspend fun fetchFollowing(perPage: Int = 30): List<GitHubUser> = withContext(Dispatchers.IO) {
    val req = baseRequest("$apiBaseUrl/user/following?per_page=$perPage", requireAuth = true).get().build()
    httpClient.newCall(req).execute().use { res ->
      if (!res.isSuccessful) throw IOException("GitHub following HTTP ${res.code}")
      json.decodeFromString(ListSerializer(GitHubUser.serializer()), res.body?.string().orEmpty())
    }
  }

  suspend fun setStarred(fullName: String, star: Boolean) = withContext(Dispatchers.IO) {
    val url = "$apiBaseUrl/user/starred/$fullName"
    val builder = baseRequest(url, requireAuth = true)
    val req = if (star) {
      builder.put(ByteArray(0).toRequestBody(null)).build()
    } else {
      builder.delete().build()
    }
    httpClient.newCall(req).execute().use { res ->
      if (!res.isSuccessful && res.code != 204 && res.code != 304) {
        throw IOException("Star mutation HTTP ${res.code}")
      }
    }
  }

  suspend fun forkRepo(fullName: String): String = withContext(Dispatchers.IO) {
    val req = baseRequest("$apiBaseUrl/repos/$fullName/forks", requireAuth = true)
      .post("{}".toRequestBody("application/json".toMediaType()))
      .build()
    httpClient.newCall(req).execute().use { res ->
      if (!res.isSuccessful && res.code != 202) throw IOException("Fork HTTP ${res.code}")
      val dto = runCatching {
        json.decodeFromString(GitHubRepoDto.serializer(), res.body?.string().orEmpty())
      }.getOrNull()
      dto?.fullName?.ifBlank { fullName } ?: fullName
    }
  }

  suspend fun setFollowing(login: String, follow: Boolean) = withContext(Dispatchers.IO) {
    val url = "$apiBaseUrl/user/following/$login"
    val builder = baseRequest(url, requireAuth = true)
    val req = if (follow) {
      builder.put(ByteArray(0).toRequestBody(null)).build()
    } else {
      builder.delete().build()
    }
    httpClient.newCall(req).execute().use { res ->
      if (!res.isSuccessful && res.code != 204 && res.code != 304) {
        throw IOException("Follow mutation HTTP ${res.code}")
      }
    }
  }

  suspend fun fetchRawFile(fullName: String, branch: String, filePath: String): String? = withContext(Dispatchers.IO) {
    val cleanBranch = branch.ifBlank { "main" }
    val url = "$rawBaseUrl/$fullName/$cleanBranch/$filePath"
    val req = Request.Builder()
      .url(url)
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
