package dev.gitreel.app.ui.feed

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import dev.gitreel.app.data.model.ChannelTab
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.model.UserPreferences
import dev.gitreel.app.data.model.packRgb
import dev.gitreel.app.data.repo.AuthState
import dev.gitreel.app.media.SharedVideoPlayer
import dev.gitreel.app.ui.components.GeekParticleBackground
import dev.gitreel.app.ui.components.RepoCardView
import dev.gitreel.app.ui.components.lerpAccentRgb
import dev.gitreel.app.ui.theme.GitReelTypography
import dev.gitreel.app.ui.theme.LocalGitReelColors
import kotlinx.coroutines.delay
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeFeedScreen(
  viewModel: HomeFeedViewModel,
  preferences: UserPreferences,
  authState: AuthState,
  isMeteredNetwork: Boolean,
  imageLoader: ImageLoader,
  videoPlayer: SharedVideoPlayer,
  onOpenSearch: () -> Unit,
  onOpenMe: () -> Unit,
  onOpenAuthor: (String) -> Unit,
  onOpenAddRadar: () -> Unit,
  detailSheetContent: @Composable (RepoCard, () -> Unit) -> Unit,
  loginSheetContent: @Composable ((Boolean) -> Unit) -> Unit,
) {
  val state by viewModel.uiState.collectAsState()
  val colors = LocalGitReelColors.current
  val context = LocalContext.current

  val pagerState = rememberPagerState(pageCount = { state.cards.size })

  // Snap back to index 0 when channel switches or user pulls instant refresh
  LaunchedEffect(state.scrollResetToken) {
    if (state.cards.isNotEmpty() && pagerState.currentPage != 0) {
      pagerState.scrollToPage(0)
    }
  }

  // Track settled page for dwell learning, seen cooldown, buffer watermark & next-2-card prewarm
  LaunchedEffect(pagerState.settledPage, state.cards.size) {
    if (state.cards.isNotEmpty() && pagerState.settledPage in state.cards.indices) {
      viewModel.onPageSettled(pagerState.settledPage)
    }
  }

  // Pause video immediately when dragging vertically or opening modal sheet
  LaunchedEffect(pagerState.isScrollInProgress, state.detailRepo, state.showLoginSheet) {
    if (pagerState.isScrollInProgress || state.detailRepo != null || state.showLoginSheet) {
      videoPlayer.pause()
    }
  }

  // Auto-dismiss non-blocking toast pill
  LaunchedEffect(state.toastMessage) {
    if (state.toastMessage != null) {
      delay(2000)
      viewModel.clearToast()
    }
  }

  val defaultAccent = packRgb(59, 130, 246)
  val flingBehavior = PagerDefaults.flingBehavior(
    state = pagerState,
    pagerSnapDistance = PagerSnapDistance.atMost(1),
    snapPositionalThreshold = 0.28f,
    snapAnimationSpec = spring(
      dampingRatio = Spring.DampingRatioNoBouncy,
      stiffness = Spring.StiffnessMediumLow,
    ),
  )

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(colors.canvas),
  ) {
    // Layer 1: Zero-allocation Geek Particle Ambient Background (reads pager offset in draw scope only)
    GeekParticleBackground(
      accentRgbProvider = {
        val cards = state.cards
        if (cards.isEmpty()) defaultAccent
        else {
          val cur = pagerState.currentPage.coerceIn(0, cards.lastIndex)
          val offset = pagerState.currentPageOffsetFraction
          val next = if (offset >= 0f) (cur + 1).coerceAtMost(cards.lastIndex) else (cur - 1).coerceAtLeast(0)
          lerpAccentRgb(cards[cur].accentRgb, cards[next].accentRgb, abs(offset))
        }
      },
      mode = preferences.particleMode,
      isDark = colors.isDark,
      paused = state.detailRepo != null || state.showLoginSheet,
    )

    // Layer 2: Vertical Short-Video Feed wrapped in 0ms Pull-to-Refresh
    PullToRefreshBox(
      isRefreshing = false, // instant 0ms hot-buffer swap never leaves a hanging spinner
      onRefresh = { viewModel.instantRefresh() },
      modifier = Modifier.fillMaxSize(),
    ) {
      if (state.cards.isEmpty() && !state.isLoading) {
        EmptyFeedView(
          onRefresh = { viewModel.instantRefresh() },
          onOpenSearch = onOpenSearch,
        )
      } else if (state.cards.isNotEmpty()) {
        VerticalPager(
          state = pagerState,
          beyondViewportPageCount = 1,
          key = { idx -> state.cards[idx].id },
          flingBehavior = flingBehavior,
          modifier = Modifier.fillMaxSize(),
        ) { pageIdx ->
          val repo = state.cards[pageIdx]
          RepoCardView(
            repo = repo,
            isSettled = pagerState.settledPage == pageIdx && state.detailRepo == null && !state.showLoginSheet,
            isDraggingVertically = pagerState.isScrollInProgress,
            isMeteredNetwork = isMeteredNetwork,
            isStarred = repo.id in state.starredIds,
            isSavedLater = repo.id in state.watchLaterIds,
            isFollowingAuthor = repo.owner.lowercase() in state.followedOwners,
            preferChinese = preferences.preferChinese,
            imageLoader = imageLoader,
            videoPlayer = videoPlayer,
            workerBaseUrl = preferences.customWorkerUrl.ifBlank { null },
            onOpenDetail = { viewModel.openDetail(repo) },
            onAuthorClick = { onOpenAuthor(repo.owner) },
            onFollowClick = { viewModel.onFollowTap(repo.owner) },
            onStarClick = { viewModel.onStarTap(repo) },
            onForkClick = { viewModel.onForkTap(repo) },
            onWatchLaterClick = { viewModel.onWatchLaterTap(repo) },
            onShareClick = {
              val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(
                  Intent.EXTRA_TEXT,
                  "${repo.fullName} — ${repo.displayHook(preferences.preferChinese)}\nhttps://github.com/${repo.fullName}",
                )
              }
              context.startActivity(Intent.createChooser(shareIntent, "分享项目"))
            },
            onLongPress = { viewModel.openQuickActions(repo) },
            onTopicClick = { topic -> viewModel.addQuickRadarFromTopic(topic) },
            onCarouselCompleted = { viewModel.onCarouselCompleted(repo) },
          )
        }
      }
    }

    // Layer 3: Minimalist transparent top bar (Channel strip + +Radar + Search + Me)
    TopChannelBar(
      channels = state.channels,
      activeChannelId = state.activeChannelId,
      authState = authState,
      imageLoader = imageLoader,
      onSelectChannel = { viewModel.selectChannel(it) },
      onAddRadar = onOpenAddRadar,
      onSearch = onOpenSearch,
      onMe = onOpenMe,
      modifier = Modifier
        .align(Alignment.TopCenter)
        .statusBarsPadding(),
    )

    // Review fallback subtle pill when tiny custom radar wraps around
    if (state.isReviewFallback) {
      Text(
        text = "该雷达近期项目已刷完 · 回顾模式",
        style = GitReelTypography.chip,
        color = colors.textSecondary,
        modifier = Modifier
          .align(Alignment.TopCenter)
          .statusBarsPadding()
          .padding(top = 52.dp)
          .clip(RoundedCornerShape(999.dp))
          .background(colors.surfaceElevated.copy(alpha = 0.9f))
          .padding(horizontal = 12.dp, vertical = 5.dp),
      )
    }

    // Non-blocking refresh / action toast pill
    AnimatedVisibility(
      visible = state.toastMessage != null,
      enter = fadeIn(),
      exit = fadeOut(),
      modifier = Modifier
        .align(Alignment.TopCenter)
        .statusBarsPadding()
        .padding(top = 56.dp),
    ) {
      state.toastMessage?.let { msg ->
        Text(
          text = msg,
          style = GitReelTypography.chip.copy(fontWeight = FontWeight.Medium),
          color = colors.textPrimary,
          modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(colors.surfaceElevated.copy(alpha = 0.94f))
            .padding(horizontal = 14.dp, vertical = 7.dp),
        )
      }
    }
  }

  // Cold-start 3-interest onboarding
  if (state.showOnboarding) {
    ColdStartSheet(
      onComplete = { viewModel.completeOnboarding(it) },
      onSkip = { viewModel.completeOnboarding(emptyList()) },
    )
  }

  // Long-press quick actions sheet
  state.quickActionRepo?.let { repo ->
    QuickActionsSheet(
      repo = repo,
      isSavedLater = repo.id in state.watchLaterIds,
      onNotInterested = { viewModel.onNotInterested(repo) },
      onBlockAuthor = { viewModel.onBlockAuthor(repo.owner) },
      onWatchLater = {
        viewModel.onWatchLaterTap(repo)
        viewModel.dismissQuickActions()
      },
      onDismiss = { viewModel.dismissQuickActions() },
    )
  }

  // Detail BottomSheet
  state.detailRepo?.let { repo ->
    detailSheetContent(repo) { viewModel.dismissDetail() }
  }

  // GitHub Login Sheet (triggered by logged-out Star / Fork / Follow)
  if (state.showLoginSheet) {
    loginSheetContent { success -> viewModel.dismissLoginSheet(success) }
  }
}

@Composable
private fun TopChannelBar(
  channels: List<ChannelTab>,
  activeChannelId: String,
  authState: AuthState,
  imageLoader: ImageLoader,
  onSelectChannel: (String) -> Unit,
  onAddRadar: () -> Unit,
  onSearch: () -> Unit,
  onMe: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = LocalGitReelColors.current
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = modifier
      .fillMaxWidth()
      .height(52.dp)
      .padding(horizontal = 10.dp),
  ) {
    LazyRow(
      horizontalArrangement = Arrangement.spacedBy(4.dp),
      contentPadding = PaddingValues(end = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.weight(1f),
    ) {
      items(channels, key = { it.id }) { tab ->
        val selected = tab.id == activeChannelId
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable { onSelectChannel(tab.id) }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
          Text(
            text = tab.label,
            style = GitReelTypography.summary.copy(
              fontSize = if (selected) 16.sp else 14.5.sp,
              fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            ),
            color = if (selected) colors.textPrimary else colors.textMuted,
          )
          Spacer(Modifier.height(3.dp))
          Box(
            modifier = Modifier
              .width(if (selected) 16.dp else 0.dp)
              .height(2.5.dp)
              .clip(RoundedCornerShape(999.dp))
              .background(if (selected) colors.accent else Color.Transparent),
          )
        }
      }
      item(key = "add_radar") {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(colors.surfaceElevated.copy(alpha = 0.72f))
            .clickable(onClick = onAddRadar)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.Add,
            contentDescription = "新增雷达",
            tint = colors.accent,
            modifier = Modifier.size(15.dp),
          )
          Spacer(Modifier.width(2.dp))
          Text("雷达", style = GitReelTypography.chip, color = colors.textPrimary)
        }
      }
    }

    IconButton(onClick = onSearch, modifier = Modifier.size(40.dp)) {
      Icon(Icons.Rounded.Search, contentDescription = "搜索", tint = colors.textPrimary)
    }

    IconButton(onClick = onMe, modifier = Modifier.size(40.dp)) {
      if (authState is AuthState.SignedIn && authState.user.avatarUrl.isNotBlank()) {
        AsyncImage(
          model = authState.user.avatarUrl,
          imageLoader = imageLoader,
          contentDescription = authState.user.login,
          contentScale = ContentScale.Crop,
          modifier = Modifier
            .size(30.dp)
            .clip(CircleShape),
        )
      } else {
        Icon(Icons.Rounded.Person, contentDescription = "我的", tint = colors.textPrimary)
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickActionsSheet(
  repo: RepoCard,
  isSavedLater: Boolean,
  onNotInterested: () -> Unit,
  onBlockAuthor: () -> Unit,
  onWatchLater: () -> Unit,
  onDismiss: () -> Unit,
) {
  val colors = LocalGitReelColors.current
  ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.surface) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 20.dp)
        .padding(bottom = 28.dp),
    ) {
      Text(repo.fullName, style = GitReelTypography.hook, color = colors.textPrimary)
      Spacer(Modifier.height(6.dp))
      Text(
        text = "推荐原因：${repo.recommendReason ?: "综合质量与活跃度推荐"}",
        style = GitReelTypography.summary,
        color = colors.accent,
      )
      Spacer(Modifier.height(14.dp))
      HorizontalDivider(color = colors.hairline)
      QuickActionRow(if (isSavedLater) "移出稍后看" else "加入稍后看", colors.textPrimary, onWatchLater)
      QuickActionRow("不感兴趣 / 减少此类推荐", colors.textPrimary, onNotInterested)
      QuickActionRow("屏蔽作者 @${repo.owner}", colors.danger, onBlockAuthor)
    }
  }
}

@Composable
private fun QuickActionRow(label: String, color: Color, onClick: () -> Unit) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick)
      .padding(vertical = 14.dp),
  ) {
    Text(text = label, style = GitReelTypography.summary.copy(fontSize = 15.5.sp), color = color)
  }
}

@Composable
private fun EmptyFeedView(onRefresh: () -> Unit, onOpenSearch: () -> Unit) {
  val colors = LocalGitReelColors.current
  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
    modifier = Modifier
      .fillMaxSize()
      .padding(32.dp),
  ) {
    Text("当前频道已全部刷完", style = GitReelTypography.hook, color = colors.textPrimary)
    Spacer(Modifier.height(8.dp))
    Text(
      text = "已刷过的项目会在 30 天内自动冷却，你可以切换其他频道或用搜索创建自定义雷达。",
      style = GitReelTypography.summary,
      color = colors.textSecondary,
    )
    Spacer(Modifier.height(18.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Button(onClick = onRefresh) { Text("刷新") }
      Button(onClick = onOpenSearch) { Text("去搜索/建雷达") }
    }
  }
}
