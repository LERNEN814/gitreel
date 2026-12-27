package dev.gitreel.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import coil3.ImageLoader
import coil3.compose.SubcomposeAsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.gitreel.app.data.model.MediaItem
import dev.gitreel.app.data.model.MediaKind
import dev.gitreel.app.data.model.MediaType
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.media.SharedVideoPlayer
import dev.gitreel.app.media.resolveMediaPlan
import dev.gitreel.app.media.resolveVideoUrl
import dev.gitreel.app.ui.theme.GitReelTypography
import dev.gitreel.app.ui.theme.LocalGitReelColors

@Composable
fun MediaCarouselStage(
  repo: RepoCard,
  isSettled: Boolean,
  isDraggingVertically: Boolean,
  isMeteredNetwork: Boolean,
  imageLoader: ImageLoader,
  videoPlayer: SharedVideoPlayer,
  workerBaseUrl: String?,
  preferChinese: Boolean,
  onDoubleTapStar: () -> Unit,
  onLongPress: () -> Unit,
  onTapDetail: () -> Unit,
  onCarouselCompleted: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val colors = LocalGitReelColors.current
  val slides = repo.media
  val shape = RoundedCornerShape(16.dp)
  val accent = Color(repo.accentRgb)

  Box(
    modifier = modifier
      .fillMaxWidth()
      .aspectRatio(3f / 2f)
      .clip(shape)
      .background(colors.surface)
      .border(1.dp, colors.hairline, shape)
      .pointerInput(repo.id) {
        detectTapGestures(
          onTap = { onTapDetail() },
          onDoubleTap = { onDoubleTapStar() },
          onLongPress = { onLongPress() },
        )
      },
  ) {
    if (slides.size <= 1) {
      val single = slides.firstOrNull()
      if (single != null) {
        MediaSlideContent(
          repo = repo,
          item = single,
          isActiveSlide = isSettled && !isDraggingVertically,
          isMeteredNetwork = isMeteredNetwork,
          imageLoader = imageLoader,
          videoPlayer = videoPlayer,
          workerBaseUrl = workerBaseUrl,
          preferChinese = preferChinese,
          accent = accent,
        )
      } else {
        TypographicCoverFallback(repo = repo, accent = accent, preferChinese = preferChinese)
      }
    } else {
      val pagerState = rememberPagerState(pageCount = { slides.size })
      LaunchedEffect(pagerState.currentPage, slides.size) {
        if (slides.size > 1 && pagerState.currentPage == slides.lastIndex) {
          onCarouselCompleted()
        }
      }

      HorizontalPager(
        state = pagerState,
        beyondViewportPageCount = 1,
        modifier = Modifier.fillMaxSize(),
      ) { slideIndex ->
        MediaSlideContent(
          repo = repo,
          item = slides[slideIndex],
          isActiveSlide = isSettled && !isDraggingVertically && pagerState.currentPage == slideIndex,
          isMeteredNetwork = isMeteredNetwork,
          imageLoader = imageLoader,
          videoPlayer = videoPlayer,
          workerBaseUrl = workerBaseUrl,
          preferChinese = preferChinese,
          accent = accent,
        )
      }

      // Slide kind pill top-left
      val currentItem = slides[pagerState.currentPage]
      val badgeLabel = when {
        currentItem.type == MediaType.VIDEO -> "DEMO"
        currentItem.type == MediaType.GIF -> "GIF"
        currentItem.kind == MediaKind.ARCH -> "ARCH"
        currentItem.kind == MediaKind.OG -> "CARD"
        else -> null
      }
      if (badgeLabel != null) {
        Text(
          text = badgeLabel,
          style = GitReelTypography.statsMono.copy(fontSize = 10.sp),
          color = Color.White.copy(alpha = 0.92f),
          modifier = Modifier
            .align(Alignment.TopStart)
            .padding(10.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = 0.56f))
            .padding(horizontal = 7.dp, vertical = 3.dp),
        )
      }

      // Bare indicator dots at bottom-center
      Row(
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .padding(bottom = 8.dp),
      ) {
        repeat(slides.size) { idx ->
          val active = idx == pagerState.currentPage
          Box(
            modifier = Modifier
              .size(if (active) 6.dp else 5.dp)
              .clip(CircleShape)
              .background(if (active) Color.White else Color.White.copy(alpha = 0.42f)),
          )
        }
      }
    }
  }
}

@Composable
private fun MediaSlideContent(
  repo: RepoCard,
  item: MediaItem,
  isActiveSlide: Boolean,
  isMeteredNetwork: Boolean,
  imageLoader: ImageLoader,
  videoPlayer: SharedVideoPlayer,
  workerBaseUrl: String?,
  preferChinese: Boolean,
  accent: Color,
) {
  if (item.type == MediaType.VIDEO) {
    val videoUrl = remember(item.url, workerBaseUrl) { resolveVideoUrl(item.url, workerBaseUrl) }
    if (isActiveSlide) {
      LaunchedEffect(videoUrl, isActiveSlide) {
        videoPlayer.bind(videoUrl, playWhenReady = true)
      }
      DisposableEffect(videoUrl) {
        onDispose { videoPlayer.pauseIfUrl(videoUrl) }
      }
      AndroidView(
        factory = { ctx ->
          PlayerView(ctx).apply {
            useController = false
            player = videoPlayer.acquire()
          }
        },
        update = { view ->
          if (view.player == null) view.player = videoPlayer.acquire()
        },
        onRelease = { view ->
          view.player = null
        },
        modifier = Modifier.fillMaxSize(),
      )
    } else {
      TypographicCoverFallback(repo = repo, accent = accent, preferChinese = preferChinese, badge = "▶ 演示视频")
    }
    return
  }

  val context = LocalContext.current
  val plan = remember(item.url, repo.fullName, isMeteredNetwork, workerBaseUrl) {
    resolveMediaPlan(item, repo.fullName, isMeteredNetwork, workerBaseUrl)
  }
  // Fallback chain: 0 = primary, 1 = optional worker proxy, 2 = GitHub OG card, 3 = typographic cover
  var attempt by remember(item.url, workerBaseUrl) { mutableIntStateOf(0) }
  val activeUrl = when (attempt) {
    0 -> plan.primaryUrl
    1 -> plan.proxyFallbackUrl ?: plan.staticFallbackUrl
    2 -> plan.staticFallbackUrl
    else -> null
  }

  if (activeUrl == null) {
    TypographicCoverFallback(repo = repo, accent = accent, preferChinese = preferChinese)
    return
  }

  val request = remember(activeUrl) {
    ImageRequest.Builder(context)
      .data(activeUrl)
      .crossfade(160)
      .build()
  }

  SubcomposeAsyncImage(
    model = request,
    imageLoader = imageLoader,
    contentDescription = repo.fullName,
    contentScale = if (item.kind == MediaKind.OG) ContentScale.Fit else ContentScale.Crop,
    modifier = Modifier.fillMaxSize(),
    loading = {
      TypographicCoverFallback(repo = repo, accent = accent, preferChinese = preferChinese)
    },
    error = {
      LaunchedEffect(attempt) {
        val next = when {
          attempt == 0 && plan.proxyFallbackUrl != null -> 1
          attempt <= 1 && activeUrl != plan.staticFallbackUrl -> 2
          else -> 3
        }
        attempt = next
      }
      TypographicCoverFallback(repo = repo, accent = accent, preferChinese = preferChinese)
    },
  )
}

@Composable
fun TypographicCoverFallback(
  repo: RepoCard,
  accent: Color,
  preferChinese: Boolean,
  badge: String? = null,
) {
  val colors = LocalGitReelColors.current
  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(
        Brush.linearGradient(
          colors = listOf(
            accent.copy(alpha = if (colors.isDark) 0.28f else 0.16f),
            colors.surface,
          ),
        ),
      )
      .padding(20.dp),
  ) {
    Column(
      verticalArrangement = Arrangement.Center,
      modifier = Modifier.align(Alignment.CenterStart),
    ) {
      if (badge != null) {
        Text(
          text = badge,
          style = GitReelTypography.statsMono,
          color = accent,
        )
        Spacer(Modifier.height(6.dp))
      }
      Text(
        text = repo.owner,
        style = GitReelTypography.statsMono,
        color = colors.textMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.height(4.dp))
      Text(
        text = repo.name,
        style = GitReelTypography.repoTitle.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold),
        color = colors.textPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.height(8.dp))
      Text(
        text = repo.displayHook(preferChinese),
        style = GitReelTypography.summary,
        color = colors.textSecondary,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}
