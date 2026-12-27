package dev.gitreel.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.model.RepoTier
import dev.gitreel.app.media.SharedVideoPlayer
import dev.gitreel.app.ui.theme.GitReelTypography
import dev.gitreel.app.ui.theme.LocalGitReelColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RepoCardView(
  repo: RepoCard,
  isSettled: Boolean,
  isDraggingVertically: Boolean,
  isMeteredNetwork: Boolean,
  isStarred: Boolean,
  isSavedLater: Boolean,
  isFollowingAuthor: Boolean,
  preferChinese: Boolean,
  imageLoader: ImageLoader,
  videoPlayer: SharedVideoPlayer,
  workerBaseUrl: String?,
  onOpenDetail: () -> Unit,
  onAuthorClick: () -> Unit,
  onFollowClick: () -> Unit,
  onStarClick: () -> Unit,
  onDoubleTapStar: () -> Unit = onStarClick,
  onForkClick: () -> Unit,
  onWatchLaterClick: () -> Unit,
  onShareClick: () -> Unit,
  onLongPress: () -> Unit,
  onTopicClick: (String) -> Unit,
  onCarouselCompleted: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = LocalGitReelColors.current
  val accent = Color(repo.accentRgb)

  Box(
    modifier = modifier
      .fillMaxSize()
      .padding(horizontal = 16.dp, vertical = 12.dp),
  ) {
    Column(
      verticalArrangement = Arrangement.Center,
      modifier = Modifier
        .fillMaxSize()
        .padding(top = 64.dp, bottom = 18.dp),
    ) {
      // 3:2 unified media stage
      MediaCarouselStage(
        repo = repo,
        isSettled = isSettled,
        isDraggingVertically = isDraggingVertically,
        isMeteredNetwork = isMeteredNetwork,
        imageLoader = imageLoader,
        videoPlayer = videoPlayer,
        workerBaseUrl = workerBaseUrl,
        preferChinese = preferChinese,
        onDoubleTapStar = onDoubleTapStar,
        onLongPress = onLongPress,
        onTapDetail = onOpenDetail,
        onCarouselCompleted = onCarouselCompleted,
      )

      Spacer(Modifier.height(18.dp))

      // Bottom information stack + right action rail aligned cleanly
      Row(
        verticalAlignment = Alignment.Bottom,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier
            .weight(1f)
            .padding(end = 14.dp),
        ) {
          // Author line
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
              .clip(RoundedCornerShape(8.dp))
              .clickable(onClick = onAuthorClick)
              .padding(vertical = 2.dp),
          ) {
            Text(
              text = "@${repo.owner}",
              style = GitReelTypography.statsMono.copy(fontWeight = FontWeight.SemiBold),
              color = colors.textSecondary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text = " ›",
              style = GitReelTypography.statsMono,
              color = colors.textMuted,
            )
          }

          Spacer(Modifier.height(4.dp))

          // Bold repo name
          Text(
            text = repo.name,
            style = GitReelTypography.repoTitle,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clickable(onClick = onOpenDetail),
          )

          Spacer(Modifier.height(8.dp))

          // Most prominent one-line hook
          Text(
            text = repo.displayHook(preferChinese),
            style = GitReelTypography.hook,
            color = colors.textPrimary.copy(alpha = 0.95f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clickable(onClick = onOpenDetail),
          )

          val summary = repo.displaySummary(preferChinese)
          if (summary.isNotBlank() && summary != repo.displayHook(preferChinese)) {
            Spacer(Modifier.height(6.dp))
            Text(
              text = summary,
              style = GitReelTypography.summary,
              color = colors.textSecondary,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.clickable(onClick = onOpenDetail),
            )
          }

          Spacer(Modifier.height(10.dp))

          // Single-line tabular mono stats row
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = "★ ${formatCount(repo.stars)}",
              style = GitReelTypography.statsMono,
              color = colors.starGold,
            )
            if (!repo.language.isNullOrBlank()) {
              Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                  modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(accent),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                  text = repo.language,
                  style = GitReelTypography.statsMono,
                  color = colors.textSecondary,
                  maxLines = 1,
                )
              }
            }
            val pushedAgo = formatRelativeDays(repo.pushedAtEpochMs)
            if (pushedAgo.isNotBlank()) {
              Text(
                text = "· $pushedAgo",
                style = GitReelTypography.statsMono,
                color = colors.textMuted,
                maxLines = 1,
              )
            }
          }

          Spacer(Modifier.height(10.dp))

          // Up to 3 light tags (including Hidden Gem badge)
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            if (repo.tier == RepoTier.GEM) {
              Text(
                text = "新锐黑马",
                style = GitReelTypography.chip.copy(fontWeight = FontWeight.SemiBold),
                color = colors.gemBadgeFg,
                modifier = Modifier
                  .clip(RoundedCornerShape(8.dp))
                  .background(colors.gemBadgeBg)
                  .padding(horizontal = 8.dp, vertical = 4.dp),
              )
            } else if (!repo.sourceLabel.isNullOrBlank()) {
              Text(
                text = repo.sourceLabel,
                style = GitReelTypography.chip,
                color = colors.accent,
                modifier = Modifier
                  .clip(RoundedCornerShape(8.dp))
                  .background(colors.accent.copy(alpha = 0.14f))
                  .padding(horizontal = 8.dp, vertical = 4.dp),
              )
            }

            val maxTopicChips = if (repo.tier == RepoTier.GEM || !repo.sourceLabel.isNullOrBlank()) 2 else 3
            for (topic in repo.topics.take(maxTopicChips)) {
              Text(
                text = "#$topic",
                style = GitReelTypography.chip,
                color = colors.textSecondary,
                modifier = Modifier
                  .clip(RoundedCornerShape(8.dp))
                  .background(colors.surfaceElevated.copy(alpha = 0.85f))
                  .border(1.dp, colors.hairline, RoundedCornerShape(8.dp))
                  .clickable { onTopicClick(topic) }
                  .padding(horizontal = 8.dp, vertical = 4.dp),
              )
            }
          }
        }

        // Right-side minimalist vertical action rail
        ActionRail(
          repo = repo,
          isStarred = isStarred,
          isSavedLater = isSavedLater,
          isFollowingAuthor = isFollowingAuthor,
          imageLoader = imageLoader,
          onAuthorClick = onAuthorClick,
          onFollowClick = onFollowClick,
          onStarClick = onStarClick,
          onForkClick = onForkClick,
          onWatchLaterClick = onWatchLaterClick,
          onShareClick = onShareClick,
          modifier = Modifier.padding(bottom = 4.dp),
        )
      }
    }
  }
}

private fun formatRelativeDays(epochMs: Long): String {
  if (epochMs <= 0L) return ""
  val days = ((System.currentTimeMillis() - epochMs) / 86_400_000L).coerceAtLeast(0L)
  return when {
    days == 0L -> "今天更新"
    days < 30L -> "${days}天前活跃"
    days < 365L -> "${days / 30}月前"
    else -> "${days / 365}年前"
  }
}
