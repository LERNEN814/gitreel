package dev.gitreel.app.ui.detail

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.ui.components.MarkdownReadmeView
import dev.gitreel.app.ui.components.formatCount
import dev.gitreel.app.ui.theme.GitReelTypography
import dev.gitreel.app.ui.theme.LocalGitReelColors
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepoDetailSheet(
  repo: RepoCard,
  viewModel: RepoDetailViewModel,
  imageLoader: ImageLoader? = null,
  isStarred: Boolean,
  isSavedLater: Boolean,
  preferChinese: Boolean,
  onStarClick: () -> Unit,
  onForkClick: () -> Unit,
  onWatchLaterClick: () -> Unit,
  onCopyInstall: () -> Unit,
  onDismiss: () -> Unit,
) {
  val state by viewModel.uiState.collectAsState()
  val colors = LocalGitReelColors.current
  val context = LocalContext.current
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
  var copiedInstall by remember { mutableStateOf(false) }

  LaunchedEffect(repo.id) {
    viewModel.openRepo(repo)
  }
  DisposableEffect(repo.id) {
    onDispose { viewModel.dismiss() }
  }
  LaunchedEffect(copiedInstall) {
    if (copiedInstall) {
      delay(1800)
      copiedInstall = false
    }
  }

  ModalBottomSheet(
    onDismissRequest = {
      viewModel.dismiss()
      onDismiss()
    },
    sheetState = sheetState,
    containerColor = colors.surface,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp)
        .padding(bottom = 36.dp),
    ) {
      // Title + owner + recommendation reason
      Text(repo.fullName, style = GitReelTypography.statsMono, color = colors.textMuted)
      Spacer(Modifier.height(4.dp))
      Text(repo.name, style = GitReelTypography.repoTitle, color = colors.textPrimary)
      Spacer(Modifier.height(8.dp))
      Text(repo.displayHook(preferChinese), style = GitReelTypography.hook, color = colors.textPrimary)

      if (!repo.recommendReason.isNullOrBlank()) {
        Spacer(Modifier.height(8.dp))
        Text(
          text = "推荐理由：${repo.recommendReason}",
          style = GitReelTypography.chip,
          color = colors.accent,
          modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(colors.accent.copy(alpha = 0.14f))
            .padding(horizontal = 9.dp, vertical = 4.dp),
        )
      }

      val summary = repo.displaySummary(preferChinese)
      if (summary.isNotBlank()) {
        Spacer(Modifier.height(10.dp))
        Text(summary, style = GitReelTypography.summary, color = colors.textSecondary)
      }

      Spacer(Modifier.height(14.dp))

      // Primary action row
      Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Button(
          onClick = onStarClick,
          colors = ButtonDefaults.buttonColors(
            containerColor = if (isStarred) colors.starGold else colors.accent,
          ),
          shape = RoundedCornerShape(10.dp),
          modifier = Modifier.weight(1f),
        ) {
          Icon(
            if (isStarred) Icons.Rounded.Star else Icons.Outlined.StarOutline,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(5.dp))
          Text(if (isStarred) "已 Star" else "Star ${formatCount(repo.stars)}")
        }
        OutlinedButton(
          onClick = onForkClick,
          shape = RoundedCornerShape(10.dp),
        ) {
          Icon(Icons.AutoMirrored.Outlined.CallSplit, contentDescription = null, modifier = Modifier.size(17.dp))
          Spacer(Modifier.width(4.dp))
          Text("Fork")
        }
        OutlinedButton(
          onClick = onWatchLaterClick,
          shape = RoundedCornerShape(10.dp),
        ) {
          Icon(
            if (isSavedLater) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
            contentDescription = null,
            modifier = Modifier.size(17.dp),
          )
        }
      }

      Spacer(Modifier.height(10.dp))

      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
          onClick = { openInBrowser(context, "https://github.com/${repo.fullName}") },
          shape = RoundedCornerShape(10.dp),
        ) {
          Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(5.dp))
          Text("GitHub 主页")
        }
        if (!repo.homepage.isNullOrBlank()) {
          OutlinedButton(
            onClick = { openInBrowser(context, repo.homepage) },
            shape = RoundedCornerShape(10.dp),
          ) {
            Text("官网/演示")
          }
        }
      }

      // One-tap copy install command
      if (!repo.installCmd.isNullOrBlank()) {
        Spacer(Modifier.height(16.dp))
        Text("快速安装", style = GitReelTypography.chip, color = colors.textMuted)
        Spacer(Modifier.height(6.dp))
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.canvas)
            .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
            .clickable {
              val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
              cm.setPrimaryClip(ClipData.newPlainText("install", repo.installCmd))
              copiedInstall = true
              onCopyInstall()
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
          Text(
            text = repo.installCmd,
            style = GitReelTypography.code,
            color = colors.textPrimary,
            modifier = Modifier
              .weight(1f)
              .horizontalScroll(rememberScrollState()),
          )
          Spacer(Modifier.width(8.dp))
          Icon(
            imageVector = if (copiedInstall) Icons.Rounded.Check else Icons.Outlined.ContentCopy,
            contentDescription = "复制",
            tint = if (copiedInstall) colors.success else colors.accent,
            modifier = Modifier.size(18.dp),
          )
        }
      }

      Spacer(Modifier.height(18.dp))
      HorizontalDivider(color = colors.hairline)
      Spacer(Modifier.height(14.dp))

      // README header + Native/BYOK Chinese toggle
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column {
          Text("README", style = GitReelTypography.hook.copy(fontSize = 15.sp), color = colors.textPrimary)
          if (state.showingChinese && !state.chineseSourceLabel.isNullOrBlank()) {
            Text(state.chineseSourceLabel!!, style = GitReelTypography.chip, color = colors.accent)
          }
        }
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(colors.surfaceElevated)
            .clickable(enabled = !state.isTranslating) { viewModel.toggleChineseReadme() }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
          if (state.isTranslating) {
            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
          } else {
            Icon(Icons.Rounded.Translate, contentDescription = null, tint = colors.accent, modifier = Modifier.size(15.dp))
          }
          Spacer(Modifier.width(5.dp))
          Text(
            text = if (state.showingChinese) "切回原文" else "切换中文",
            style = GitReelTypography.chip.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary,
          )
        }
      }

      if (!state.notice.isNullOrBlank()) {
        Spacer(Modifier.height(8.dp))
        Text(state.notice!!, style = GitReelTypography.chip, color = colors.starGold)
      }

      Spacer(Modifier.height(12.dp))
      if (state.isLoadingReadme) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth().padding(24.dp)) {
          CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
        }
      } else if (state.displayedMarkdown.isNotBlank()) {
        MarkdownReadmeView(
          markdown = state.displayedMarkdown,
          repoFullName = repo.fullName,
          defaultBranch = repo.defaultBranch,
          imageLoader = imageLoader,
          onOpenUrl = { url -> openInBrowser(context, url) },
          onOpenFullGithub = { openInBrowser(context, "https://github.com/${repo.fullName}") },
        )
      } else {
        Text("未能加载完整 README，可点击上方按钮直达 GitHub 查看。", style = GitReelTypography.summary, color = colors.textMuted)
      }
    }
  }
}

private fun openInBrowser(context: Context, url: String) {
  runCatching {
    CustomTabsIntent.Builder().build().launchUrl(context, Uri.parse(url))
  }
}
