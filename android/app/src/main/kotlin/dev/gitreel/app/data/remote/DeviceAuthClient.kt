package dev.gitreel.app.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

@Serializable
data class DeviceCodeSession(
  @SerialName("device_code") val deviceCode: String,
  @SerialName("user_code") val userCode: String,
  @SerialName("verification_uri") val verificationUri: String,
  @SerialName("expires_in") val expiresInSec: Int = 900,
  val interval: Int = 5,
  val clientId: String = "",
)

@Serializable
data class DeviceTokenPollResponse(
  @SerialName("access_token") val accessToken: String? = null,
  @SerialName("token_type") val tokenType: String? = null,
  val scope: String? = null,
  val error: String? = null,
  @SerialName("error_description") val errorDescription: String? = null,
  val interval: Int? = null,
)

class DeviceAuthClient(
  private val httpClient: OkHttpClient,
  private val oauthBaseUrl: String = "https://github.com",
) {
  private val json = Json { ignoreUnknownKeys = true }

  suspend fun requestDeviceCode(
    clientId: String,
    scope: String = "public_repo user:follow",
  ): DeviceCodeSession = withContext(Dispatchers.IO) {
    require(clientId.isNotBlank()) { "GitHub OAuth Client ID is required" }
    val form = FormBody.Builder()
      .add("client_id", clientId)
      .add("scope", scope)
      .build()
    val req = Request.Builder()
      .url("$oauthBaseUrl/login/device/code")
      .header("Accept", "application/json")
      .header("User-Agent", "GitReel-Android/1.0")
      .post(form)
      .build()
    httpClient.newCall(req).execute().use { res ->
      if (!res.isSuccessful) throw IOException("Device code HTTP ${res.code}")
      val parsed = json.decodeFromString(DeviceCodeSession.serializer(), res.body?.string().orEmpty())
      parsed.copy(clientId = clientId)
    }
  }

  suspend fun pollAccessToken(clientId: String, deviceCode: String): DeviceTokenPollResponse =
    withContext(Dispatchers.IO) {
      val form = FormBody.Builder()
        .add("client_id", clientId)
        .add("device_code", deviceCode)
        .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
        .build()
      val req = Request.Builder()
        .url("$oauthBaseUrl/login/oauth/access_token")
        .header("Accept", "application/json")
        .header("User-Agent", "GitReel-Android/1.0")
        .post(form)
        .build()
      httpClient.newCall(req).execute().use { res ->
        if (!res.isSuccessful) throw IOException("Device token poll HTTP ${res.code}")
        json.decodeFromString(DeviceTokenPollResponse.serializer(), res.body?.string().orEmpty())
      }
    }
}
