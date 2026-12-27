package dev.gitreel.app.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.ui.components.formatCount
import dev.gitreel.app.ui.theme.GitReelTypography
import dev.gitreel.app.ui.theme.LocalGitReelColors

@Composable
fun SearchScreen(
  viewModel: SearchViewModel,
  preferChinese: Boolean,
  onBack: () -> Unit,
  onOpenRepoDetail: (RepoCard) -> Unit,
  onOpenAuthor: (String) -> Unit,
) {
  val state by viewModel.uiState.collectAsState()
  val colors = LocalGitReelColors.current

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(colors.canvas)
      .statusBarsPadding()
      .padding(horizontal = 14.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier
        .fillMaxWidth()
        .padding(vertical = 8.dp),
    ) {
      IconButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = colors.textPrimary)
      }
      OutlinedTextField(
        value = state.query,
        onValueChange = { viewModel.onQueryChange(it) },
        placeholder = { Text("搜仓库、owner/repo、@作者、topic:、lang:", style = GitReelTypography.summary) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { viewModel.submitRemoteSearch() }),
        trailingIcon = {
          IconButton(onClick = { viewModel.submitRemoteSearch() }) {
            Icon(Icons.Rounded.Search, contentDescription = "在线搜索", tint = colors.accent)
          }
        },
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.weight(1f),
      )
    }

    if (state.query.isNotBlank()) {
      Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(vertical = 4.dp),
      ) {
        OutlinedButton(
          onClick = { viewModel.saveQueryAsRadar() },
          shape = RoundedCornerShape(10.dp),
        ) {
          Icon(Icons.Rounded.Radar, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(5.dp))
          Text("存为自定义雷达")
        }
        OutlinedButton(
          onClick = { viewModel.submitRemoteSearch() },
          shape = RoundedCornerShape(10.dp),
        ) {
          Text("查 GitHub 在线")
        }
      }
    }

    state.notice?.let { msg ->
      Text(msg, style = GitReelTypography.chip, color = colors.success, modifier = Modifier.padding(vertical = 4.dp))
    }
    state.error?.let { err ->
      Text(err, style = GitReelTypography.chip, color = colors.starGold, modifier = Modifier.padding(vertical = 4.dp))
    }

    if (state.isSearchingRemote) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(vertical = 8.dp),
      ) {
        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text("正在查询 GitHub…", style = GitReelTypography.chip, color = colors.textMuted)
      }
    }

    val merged = rememberMerged(state.remoteResults, state.localResults)
    LazyColumn(
      contentPadding = PaddingValues(vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
      modifier = Modifier.weight(1f),
    ) {
      items(merged, key = { it.id }) { repo ->
        SearchRepoRow(
          repo = repo,
          preferChinese = preferChinese,
          onClick = { onOpenRepoDetail(repo) },
          onAuthorClick = { onOpenAuthor(repo.owner) },
        )
      }
    }
  }
}

private fun rememberMerged(remote: List<RepoCard>, local: List<RepoCard>): List<RepoCard> {
  val map = LinkedHashMap<Long, RepoCard>()
  remote.forEach { map[it.id] = it }
  local.forEach { map.putIfAbsent(it.id, it) }
  return map.values.toList()
}

@Composable
fun SearchRepoRow(
  repo: RepoCard,
  preferChinese: Boolean,
  onClick: () -> Unit,
  onAuthorClick: () -> Unit,
) {
  val colors = LocalGitReelColors.current
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(colors.surface)
      .border(1.dp, colors.hairline, RoundedCornerShape(14.dp))
      .clickable(onClick = onClick)
      .padding(14.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Text(
        text = repo.fullName,
        style = GitReelTypography.hook.copy(fontWeight = FontWeight.Bold),
        color = colors.textPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      Spacer(Modifier.width(8.dp))
      Text("★ ${formatCount(repo.stars)}", style = GitReelTypography.statsMono, color = colors.starGold)
    }
    Spacer(Modifier.height(4.dp))
    Text(
      text = repo.displayHook(preferChinese),
      style = GitReelTypography.summary,
      color = colors.textSecondary,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      repo.language?.let { Text(it, style = GitReelTypography.statsMono, color = colors.textMuted) }
      Text(
        text = "@${repo.owner}",
        style = GitReelTypography.statsMono,
        color = colors.accent,
        modifier = Modifier.clickable(onClick = onAuthorClick),
      )
    }
  }
}
