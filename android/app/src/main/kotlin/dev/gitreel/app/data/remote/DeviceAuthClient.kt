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

class DeviceFlowException(
  val errorCode: String,
  val errorDescription: String? = null,
) : IOException(errorDescription?.takeIf { it.isNotBlank() } ?: errorCode)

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
private data class DeviceCodeWireResponse(
  @SerialName("device_code") val deviceCode: String? = null,
  @SerialName("user_code") val userCode: String? = null,
  @SerialName("verification_uri") val verificationUri: String? = null,
  @SerialName("expires_in") val expiresInSec: Int = 900,
  val interval: Int = 5,
  val error: String? = null,
  @SerialName("error_description") val errorDescription: String? = null,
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
    val cleanId = clientId.trim()
    require(cleanId.isNotBlank()) { "GitHub OAuth Client ID is required" }
    val form = FormBody.Builder()
      .add("client_id", cleanId)
      .add("scope", scope)
      .build()
    val req = Request.Builder()
      .url("$oauthBaseUrl/login/device/code")
      .header("Accept", "application/json")
      .header("User-Agent", "GitReel-Android/1.0")
      .post(form)
      .build()
    httpClient.newCall(req).execute().use { res ->
      val body = res.body?.string().orEmpty()
      val parsed = runCatching {
        json.decodeFromString(DeviceCodeWireResponse.serializer(), body)
      }.getOrNull()

      val errorCode = parsed?.error
      if (!errorCode.isNullOrBlank()) {
        throw DeviceFlowException(errorCode, parsed.errorDescription)
      }
      if (!res.isSuccessful) {
        throw GitHubHttpException(res.code, "Device code HTTP ${res.code}")
      }
      if (parsed == null || parsed.deviceCode.isNullOrBlank() || parsed.userCode.isNullOrBlank() || parsed.verificationUri.isNullOrBlank()) {
        throw DeviceFlowException("invalid_device_response", "GitHub 未返回有效的设备授权码")
      }
      DeviceCodeSession(
        deviceCode = parsed.deviceCode,
        userCode = parsed.userCode,
        verificationUri = parsed.verificationUri,
        expiresInSec = parsed.expiresInSec,
        interval = parsed.interval,
        clientId = cleanId,
      )
    }
  }

  suspend fun pollAccessToken(clientId: String, deviceCode: String): DeviceTokenPollResponse =
    withContext(Dispatchers.IO) {
      val form = FormBody.Builder()
        .add("client_id", clientId.trim())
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
        val body = res.body?.string().orEmpty()
        val parsed = runCatching {
          json.decodeFromString(DeviceTokenPollResponse.serializer(), body)
        }.getOrNull()
        if (parsed != null) return@use parsed
        if (!res.isSuccessful) throw GitHubHttpException(res.code, "Device token poll HTTP ${res.code}")
        throw IOException("无法解析 GitHub 授权响应")
      }
    }
}
