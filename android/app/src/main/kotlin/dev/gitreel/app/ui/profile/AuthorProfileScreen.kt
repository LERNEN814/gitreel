package dev.gitreel.app.ui.profile

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.media.SharedVideoPlayer
import dev.gitreel.app.ui.components.RepoCardView
import dev.gitreel.app.ui.components.formatCount
import dev.gitreel.app.ui.search.SearchRepoRow
import dev.gitreel.app.ui.theme.GitReelTypography
import dev.gitreel.app.ui.theme.LocalGitReelColors

@Composable
fun AuthorProfileScreen(
  login: String,
  viewModel: AuthorProfileViewModel,
  preferChinese: Boolean,
  isFollowing: Boolean,
  starredIds: Set<Long>,
  watchLaterIds: Set<Long>,
  imageLoader: ImageLoader,
  videoPlayer: SharedVideoPlayer,
  workerBaseUrl: String?,
  isMeteredNetwork: Boolean,
  onFollowToggle: () -> Unit,
  onStarTap: (RepoCard) -> Unit,
  onDoubleTapStar: (RepoCard) -> Unit = onStarTap,
  onForkTap: (RepoCard) -> Unit,
  onWatchLaterTap: (RepoCard) -> Unit,
  onTopicClick: (String) -> Unit = {},
  onOpenDetail: (RepoCard) -> Unit,
  onBack: () -> Unit,
) {
  val state by viewModel.uiState.collectAsState()
  val colors = LocalGitReelColors.current
  val context = LocalContext.current

  LaunchedEffect(login) {
    viewModel.loadAuthor(login)
  }

  // Inline vertical swipe sub-feed when user taps any repo in the author's list
  val startIndex = state.swipeStartIndex
  if (startIndex != null && state.repos.isNotEmpty()) {
    val pagerState = rememberPagerState(initialPage = startIndex.coerceIn(0, state.repos.lastIndex)) { state.repos.size }
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(colors.canvas),
    ) {
      VerticalPager(
        state = pagerState,
        beyondViewportPageCount = 1,
        key = { idx -> state.repos[idx].id },
        modifier = Modifier.fillMaxSize(),
      ) { idx ->
        val repo = state.repos[idx]
        RepoCardView(
          repo = repo,
          isSettled = pagerState.settledPage == idx,
          isDraggingVertically = pagerState.isScrollInProgress,
          isMeteredNetwork = isMeteredNetwork,
          isStarred = repo.id in starredIds,
          isSavedLater = repo.id in watchLaterIds,
          isFollowingAuthor = isFollowing,
          preferChinese = preferChinese,
          imageLoader = imageLoader,
          videoPlayer = videoPlayer,
          workerBaseUrl = workerBaseUrl,
          onOpenDetail = { onOpenDetail(repo) },
          onAuthorClick = { viewModel.closeVerticalSwipe() },
          onFollowClick = onFollowToggle,
          onStarClick = { onStarTap(repo) },
          onDoubleTapStar = { onDoubleTapStar(repo) },
          onForkClick = { onForkTap(repo) },
          onWatchLaterClick = { onWatchLaterTap(repo) },
          onShareClick = {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
              type = "text/plain"
              putExtra(
                Intent.EXTRA_TEXT,
                "${repo.fullName} — ${repo.displayHook(preferChinese)}\nhttps://github.com/${repo.fullName}",
              )
            }
            context.startActivity(Intent.createChooser(shareIntent, "分享项目"))
          },
          onLongPress = { onOpenDetail(repo) },
          onTopicClick = onTopicClick,
          onCarouselCompleted = {},
        )
      }
      IconButton(
        onClick = { viewModel.closeVerticalSwipe() },
        modifier = Modifier
          .align(Alignment.TopStart)
          .statusBarsPadding()
          .padding(8.dp),
      ) {
        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回列表", tint = colors.textPrimary)
      }
    }
    return
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(colors.canvas)
      .statusBarsPadding()
      .padding(horizontal = 16.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
      IconButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = colors.textPrimary)
      }
      Text("@$login", style = GitReelTypography.hook, color = colors.textPrimary)
    }

    // Compact author header
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier
        .fillMaxWidth()
        .padding(vertical = 8.dp),
    ) {
      AsyncImage(
        model = state.user?.avatarUrl ?: "https://github.com/$login.png?size=128",
        imageLoader = imageLoader,
        contentDescription = login,
        contentScale = ContentScale.Crop,
        modifier = Modifier
          .size(60.dp)
          .clip(CircleShape)
          .background(colors.surfaceElevated),
      )
      Spacer(Modifier.width(14.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(state.user?.name ?: login, style = GitReelTypography.hook, color = colors.textPrimary)
        state.user?.bio?.takeIf { it.isNotBlank() }?.let { bio ->
          Spacer(Modifier.height(2.dp))
          Text(bio, style = GitReelTypography.summary, color = colors.textSecondary, maxLines = 2)
        }
        state.user?.let { u ->
          Spacer(Modifier.height(4.dp))
          Text(
            text = "${formatCount(u.followers)} 粉丝 · ${u.publicRepos} 公开仓库",
            style = GitReelTypography.statsMono,
            color = colors.textMuted,
          )
        }
      }
      Spacer(Modifier.width(8.dp))
      Button(onClick = onFollowToggle, shape = RoundedCornerShape(10.dp)) {
        Text(if (isFollowing) "已关注" else "关注")
      }
    }

    if (state.isLoading && state.repos.isEmpty()) {
      Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
        CircularProgressIndicator()
      }
    } else if (state.error != null) {
      Text(state.error!!, style = GitReelTypography.summary, color = colors.danger, modifier = Modifier.padding(16.dp))
    } else {
      LazyColumn(
        contentPadding = PaddingValues(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.weight(1f),
      ) {
        itemsIndexed(state.repos, key = { _, it -> it.id }) { idx, repo ->
          SearchRepoRow(
            repo = repo,
            preferChinese = preferChinese,
            onClick = { viewModel.openVerticalSwipeAt(idx) },
            onAuthorClick = {},
          )
        }
      }
    }
  }
}
