package dev.gitreel.app.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.ui.theme.GitReelTypography
import dev.gitreel.app.ui.theme.LocalGitReelColors

@Composable
fun ActionRail(
  repo: RepoCard,
  isStarred: Boolean,
  isSavedLater: Boolean,
  isFollowingAuthor: Boolean,
  imageLoader: ImageLoader,
  onAuthorClick: () -> Unit,
  onFollowClick: () -> Unit,
  onStarClick: () -> Unit,
  onForkClick: () -> Unit,
  onWatchLaterClick: () -> Unit,
  onShareClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = LocalGitReelColors.current
  val haptic = LocalHapticFeedback.current
  val starScale by animateFloatAsState(
    targetValue = if (isStarred) 1.12f else 1.0f,
    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
    label = "starScale",
  )

  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(12.dp),
    modifier = modifier,
  ) {
    // Author avatar with quick + follow badge
    Box(contentAlignment = Alignment.BottomCenter) {
      AsyncImage(
        model = repo.avatarUrl,
        imageLoader = imageLoader,
        contentDescription = repo.owner,
        contentScale = ContentScale.Crop,
        modifier = Modifier
          .size(44.dp)
          .clip(CircleShape)
          .background(colors.surfaceElevated)
          .border(1.5.dp, colors.textPrimary.copy(alpha = 0.7f), CircleShape)
          .clickable { onAuthorClick() },
      )
      Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
          .offset(y = 7.dp)
          .size(20.dp)
          .clip(CircleShape)
          .background(if (isFollowingAuthor) colors.success else colors.accent)
          .clickable {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onFollowClick()
          },
      ) {
        Icon(
          imageVector = if (isFollowingAuthor) Icons.Rounded.Check else Icons.Rounded.Add,
          contentDescription = "关注",
          tint = Color.White,
          modifier = Modifier.size(13.dp),
        )
      }
    }

    Spacer(Modifier.height(2.dp))

    RailButton(
      icon = if (isStarred) Icons.Rounded.Star else Icons.Outlined.StarOutline,
      label = formatCount(repo.stars),
      tint = if (isStarred) colors.starGold else colors.textPrimary,
      iconScale = starScale,
      onClick = {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        onStarClick()
      },
    )

    RailButton(
      icon = Icons.AutoMirrored.Outlined.CallSplit,
      label = formatCount(repo.forks),
      tint = colors.textPrimary,
      onClick = {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onForkClick()
      },
    )

    RailButton(
      icon = if (isSavedLater) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
      label = if (isSavedLater) "已存" else "稍后",
      tint = if (isSavedLater) colors.accent else colors.textPrimary,
      onClick = {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onWatchLaterClick()
      },
    )

    RailButton(
      icon = Icons.Outlined.Share,
      label = "分享",
      tint = colors.textPrimary,
      onClick = onShareClick,
    )
  }
}

@Composable
private fun RailButton(
  icon: ImageVector,
  label: String,
  tint: Color,
  iconScale: Float = 1f,
  onClick: () -> Unit,
) {
  val colors = LocalGitReelColors.current
  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    modifier = Modifier
      .widthIn(min = 48.dp)
      .clip(RoundedCornerShape(12.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 4.dp, vertical = 4.dp),
  ) {
    Icon(
      imageVector = icon,
      contentDescription = label,
      tint = tint,
      modifier = Modifier
        .size(28.dp)
        .scale(iconScale),
    )
    Spacer(Modifier.height(3.dp))
    Text(
      text = label,
      style = GitReelTypography.statsMono.copy(fontSize = 11.5.sp),
      color = colors.textSecondary,
      maxLines = 1,
      softWrap = false,
    )
  }
}

fun formatCount(n: Int): String = when {
  n >= 1_000_000 -> String.format("%.1fM", n / 1_000_000.0)
  n >= 10_000 -> String.format("%.1fk", n / 1_000.0)
  n >= 1_000 -> String.format("%.1fk", n / 1_000.0)
  else -> n.toString()
}
