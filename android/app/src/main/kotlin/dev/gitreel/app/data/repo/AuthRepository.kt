package dev.gitreel.app.data.repo

import dev.gitreel.app.data.local.KeystoreTokenStore
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.remote.DeviceAuthClient
import dev.gitreel.app.data.remote.DeviceCodeSession
import dev.gitreel.app.data.remote.GitHubApiClient
import dev.gitreel.app.data.remote.GitHubUser
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
        if (err.message?.contains("401") == true) {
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
          return Result.failure(IllegalStateException(poll.errorDescription ?: poll.error ?: "Authorization failed"))
        }
      }
    }
    _authState.value = AuthState.SignedOut
    return Result.failure(IllegalStateException("Device flow timed out"))
  }

  suspend fun signInWithPat(rawToken: String): Result<GitHubUser> {
    val clean = rawToken.trim()
    if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Token cannot be empty"))
    return runCatching {
      val user = api.fetchAuthenticatedUser(clean)
      tokenStore.saveToken(clean, "pat", user.login, user.avatarUrl)
      _authState.value = AuthState.SignedIn(user, "pat")
      user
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
