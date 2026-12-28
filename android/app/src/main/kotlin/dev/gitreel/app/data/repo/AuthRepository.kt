package dev.gitreel.app.data.repo

import dev.gitreel.app.data.local.KeystoreTokenStore
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.remote.DeviceAuthClient
import dev.gitreel.app.data.remote.DeviceCodeSession
import dev.gitreel.app.data.remote.DeviceFlowException
import dev.gitreel.app.data.remote.GitHubApiClient
import dev.gitreel.app.data.remote.GitHubHttpException
import dev.gitreel.app.data.remote.GitHubUser
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

sealed interface AuthState {
  data object SignedOut : AuthState
  data class AwaitingDeviceCode(val session: DeviceCodeSession) : AuthState
  data class SignedIn(val user: GitHubUser, val method: String) : AuthState
}

sealed interface PendingGitHubAction {
  data class Star(
    val fullName: String,
    val star: Boolean = true,
    val repoId: Long = 0L,
    val repo: RepoCard? = null,
  ) : PendingGitHubAction

  data class Fork(
    val fullName: String,
    val repoId: Long = 0L,
    val repo: RepoCard? = null,
  ) : PendingGitHubAction

  data class Follow(val login: String, val follow: Boolean = true) : PendingGitHubAction
}

class AuthRepository(
  private val tokenStore: KeystoreTokenStore,
  private val api: GitHubApiClient,
  private val deviceClient: DeviceAuthClient,
) {
  private val _authState = MutableStateFlow<AuthState>(loadInitialState())
  val authState: StateFlow<AuthState> = _authState.asStateFlow()

  @Volatile
  private var pendingAction: PendingGitHubAction? = null

  private fun loadInitialState(): AuthState {
    val token = tokenStore.readToken()
    val login = tokenStore.readCachedLogin()
    if (!token.isNullOrBlank() && !login.isNullOrBlank()) {
      return AuthState.SignedIn(
        user = GitHubUser(login = login, avatarUrl = tokenStore.readCachedAvatar().orEmpty()),
        method = tokenStore.readAuthMethod() ?: "pat",
      )
    }
    return AuthState.SignedOut
  }

  val isSignedIn: Boolean
    get() = _authState.value is AuthState.SignedIn && !tokenStore.readToken().isNullOrBlank()

  suspend fun refreshSession() {
    val token = tokenStore.readToken() ?: run {
      _authState.value = AuthState.SignedOut
      return
    }
    runCatching { api.fetchAuthenticatedUser(token) }
      .onSuccess { user ->
        tokenStore.saveToken(token, tokenStore.readAuthMethod() ?: "pat", user.login, user.avatarUrl)
        _authState.value = AuthState.SignedIn(user, tokenStore.readAuthMethod() ?: "pat")
      }
      .onFailure { err ->
        if (err is GitHubHttpException && err.statusCode == 401) {
          signOut()
        }
      }
  }

  suspend fun startDeviceFlow(clientId: String): DeviceCodeSession {
    val session = deviceClient.requestDeviceCode(clientId)
    _authState.value = AuthState.AwaitingDeviceCode(session)
    return session
  }

  suspend fun pollDeviceToken(
    session: DeviceCodeSession,
    pollDelayMsOverride: Long? = null,
    maxAttempts: Int = 180,
  ): Result<GitHubUser> {
    var intervalMs = pollDelayMsOverride ?: (session.interval.coerceAtLeast(1) * 1000L)
    repeat(maxAttempts) {
      if (intervalMs > 0L) delay(intervalMs)
      val poll = runCatching { deviceClient.pollAccessToken(session.clientId, session.deviceCode) }
        .getOrElse { return Result.failure(it) }

      when {
        !poll.accessToken.isNullOrBlank() -> {
          val user = runCatching { api.fetchAuthenticatedUser(poll.accessToken) }
            .getOrElse { return Result.failure(it) }
          tokenStore.saveToken(poll.accessToken, "device_flow", user.login, user.avatarUrl)
          _authState.value = AuthState.SignedIn(user, "device_flow")
          return Result.success(user)
        }
        poll.error == "authorization_pending" -> Unit
        poll.error == "slow_down" -> {
          intervalMs = pollDelayMsOverride ?: (((poll.interval ?: (session.interval + 5))) * 1000L)
        }
        else -> {
          _authState.value = AuthState.SignedOut
          return Result.failure(
            DeviceFlowException(poll.error ?: "authorization_failed", poll.errorDescription),
          )
        }
      }
    }
    _authState.value = AuthState.SignedOut
    return Result.failure(DeviceFlowException("expired_token", "设备授权已超时，请重新获取授权码"))
  }

  suspend fun signInWithPat(rawToken: String): Result<GitHubUser> {
    val clean = normalizeToken(rawToken)
    if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Token 不能为空"))
    return runCatching {
      val user = api.fetchAuthenticatedUser(clean)
      tokenStore.saveToken(clean, "pat", user.login, user.avatarUrl)
      _authState.value = AuthState.SignedIn(user, "pat")
      user
    }
  }

  companion object {
    fun normalizeToken(raw: String): String {
      val stripped = raw
        .replace("\r", "")
        .replace("\n", "")
        .trim()
      return when {
        stripped.startsWith("Bearer ", ignoreCase = true) -> stripped.substring(7).trim()
        stripped.startsWith("token ", ignoreCase = true) -> stripped.substring(6).trim()
        else -> stripped
      }
    }

    fun formatAuthError(error: Throwable): String {
      return when (error) {
        is DeviceFlowException -> when (error.errorCode) {
          "device_flow_disabled" ->
            "该 OAuth App 未开启设备授权：请到 GitHub Developer Settings 中勾选 Enable Device Flow。"
          "incorrect_client_credentials", "not_found" ->
            "Client ID 无效或不存在，请检查是否完整复制了 OAuth App Client ID（Ov23li...）。"
          "access_denied" ->
            "你取消了 GitHub 授权。"
          "expired_token" ->
            "授权码已过期，请点击重新获取 8 位授权码。"
          else ->
            error.errorDescription?.takeIf { it.isNotBlank() } ?: "设备授权失败（${error.errorCode}）"
        }
        is GitHubHttpException -> when (error.statusCode) {
          401 -> "令牌无效或已过期，请确认完整复制了 GitHub PAT（ghp_ 或 github_pat_）。"
          403 -> "GitHub 拒绝访问（权限不足或频率受限），请确认勾选 public_repo 与 user:follow 权限。"
          404 -> "请求地址未找到（若使用自建 Worker，请检查加速域名是否正确）。"
          else -> "GitHub 接口返回 HTTP ${error.statusCode}，请稍后重试。"
        }
        is SocketTimeoutException, is UnknownHostException, is ConnectException, is SSLException ->
          "无法连接 GitHub（网络超时或受限）。请开启网络代理，或前往「我的 → 外观与高级」填入自建 Cloudflare Worker 加速域名。"
        else -> error.message?.takeIf { it.isNotBlank() } ?: "登录失败，请稍后重试"
      }
    }
  }

  fun signOut() {
    pendingAction = null
    tokenStore.clear()
    _authState.value = AuthState.SignedOut
  }

  fun holdPendingAction(action: PendingGitHubAction) {
    pendingAction = action
  }

  fun cancelPendingAction() {
    pendingAction = null
  }

  suspend fun consumeAndExecutePendingAction(): PendingGitHubAction? {
    if (!isSignedIn) return null
    val action = pendingAction ?: return null
    pendingAction = null
    val ok = when (action) {
      is PendingGitHubAction.Star -> toggleStar(action.fullName, action.star).isSuccess
      is PendingGitHubAction.Fork -> forkRepo(action.fullName).isSuccess
      is PendingGitHubAction.Follow -> toggleFollow(action.login, action.follow).isSuccess
    }
    return if (ok) action else null
  }

  suspend fun consumeAndExecutePending(): Boolean = consumeAndExecutePendingAction() != null

  suspend fun toggleStar(fullName: String, star: Boolean): Result<Unit> =
    runCatching { api.setStarred(fullName, star) }

  suspend fun forkRepo(fullName: String): Result<String> =
    runCatching { api.forkRepo(fullName) }

  suspend fun toggleFollow(login: String, follow: Boolean): Result<Unit> =
    runCatching { api.setFollowing(login, follow) }
}
