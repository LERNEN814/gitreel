package dev.gitreel.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import dev.gitreel.app.data.model.ParticleMode
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.model.ThemeMode
import dev.gitreel.app.data.model.UserPreferences
import dev.gitreel.app.data.repo.AuthState
import dev.gitreel.app.ui.search.SearchRepoRow
import dev.gitreel.app.ui.theme.GitReelTypography
import dev.gitreel.app.ui.theme.LocalGitReelColors
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MeAndSettingsScreen(
  viewModel: SettingsViewModel,
  preferences: UserPreferences,
  authState: AuthState,
  imageLoader: ImageLoader,
  initialSection: Int = 0, // 0 = Library/Account, 1 = Personalization Studio, 2 = System/Network/BYOK
  onOpenLogin: () -> Unit,
  onOpenRepoDetail: (RepoCard) -> Unit,
  onOpenAuthor: (String) -> Unit,
  onOpenRadarChannel: (String) -> Unit,
  onBack: () -> Unit,
) {
  val state by viewModel.uiState.collectAsState()
  val colors = LocalGitReelColors.current
  var mainTab by remember(initialSection) { mutableIntStateOf(initialSection) }
  var libTab by remember { mutableIntStateOf(0) } // 0 = Later, 1 = Stars, 2 = History

  LaunchedEffect(Unit) { viewModel.reload() }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(colors.canvas)
      .statusBarsPadding(),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
      IconButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = colors.textPrimary)
      }
      Text("我的与个性化工作台", style = GitReelTypography.hook, color = colors.textPrimary)
    }

    PrimaryTabRow(selectedTabIndex = mainTab, containerColor = colors.canvas) {
      Tab(selected = mainTab == 0, onClick = { mainTab = 0 }, text = { Text("收藏与历史") })
      Tab(selected = mainTab == 1, onClick = { mainTab = 1 }, text = { Text("推荐与雷达") })
      Tab(selected = mainTab == 2, onClick = { mainTab = 2 }, text = { Text("外观与高级") })
    }

    state.statusMessage?.let { msg ->
      Text(
        text = msg,
        style = GitReelTypography.chip,
        color = if (msg.contains("失败") || msg.contains("必须")) colors.danger else colors.success,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
      )
    }

    Column(
      verticalArrangement = Arrangement.spacedBy(14.dp),
      modifier = Modifier
        .weight(1f)
        .verticalScroll(rememberScrollState())
        .padding(16.dp),
    ) {
      when (mainTab) {
        0 -> {
          // Account card
          SectionCard {
            when (authState) {
              is AuthState.SignedIn -> {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                  AsyncImage(
                    model = authState.user.avatarUrl,
                    imageLoader = imageLoader,
                    contentDescription = authState.user.login,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(46.dp).clip(CircleShape).background(colors.surfaceElevated),
                  )
                  Spacer(Modifier.width(12.dp))
                  Column(modifier = Modifier.weight(1f)) {
                    Text("@${authState.user.login}", style = GitReelTypography.hook, color = colors.textPrimary)
                    Text("已登录（${authState.method}）· 已解锁个人图谱召回", style = GitReelTypography.chip, color = colors.success)
                  }
                  OutlinedButton(onClick = { viewModel.signOut() }) { Text("退出") }
                }
              }
              else -> {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                  Column(modifier = Modifier.weight(1f)) {
                    Text("未登录 GitHub", style = GitReelTypography.hook, color = colors.textPrimary)
                    Text("登录后支持真实 Star/Fork/关注 与个人 Star 图谱召回", style = GitReelTypography.chip, color = colors.textMuted)
                  }
                  Spacer(Modifier.width(8.dp))
                  Button(onClick = onOpenLogin) { Text("登录") }
                }
              }
            }
          }

          // Local Pool & Cloud Sync card
          SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
              Column(modifier = Modifier.weight(1f)) {
                Text("本地缓存项目池：${state.totalPoolCount} 个", style = GitReelTypography.summary.copy(fontWeight = FontWeight.SemiBold), color = colors.textPrimary)
                Text("默认每 2 小时从 LERNEN814/gitreel 云端分片增量同步", style = GitReelTypography.chip, color = colors.textMuted)
              }
              OutlinedButton(
                enabled = !state.isSyncingPool,
                onClick = { viewModel.triggerManualSync() },
              ) {
                if (state.isSyncingPool) {
                  CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                } else {
                  Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(4.dp))
                Text("同步")
              }
            }
          }

          // Library tabs: Watch Later / Stars / 30-day History
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterPill("稍后看 (${state.watchLaterRepos.size})", libTab == 0) { libTab = 0 }
            FilterPill("Stars (${state.starredRepos.size})", libTab == 1) { libTab = 1 }
            FilterPill("30天历史 (${state.historyRepos.size})", libTab == 2) { libTab = 2 }
          }

          val list = when (libTab) {
            0 -> state.watchLaterRepos
            1 -> state.starredRepos
            else -> state.historyRepos
          }
          if (list.isEmpty()) {
            Text("暂无记录，去首页刷几个项目试试吧。", style = GitReelTypography.summary, color = colors.textMuted)
          } else {
            for (repo in list) {
              SearchRepoRow(
                repo = repo,
                preferChinese = preferences.preferChinese,
                onClick = { onOpenRepoDetail(repo) },
                onAuthorClick = { onOpenAuthor(repo.owner) },
              )
            }
          }
        }

        1 -> {
          // Personalization Sliders (live-rebuilds Home feed immediately)
          SectionCard {
            Text("发现策略调节（实时生效）", style = GitReelTypography.hook, color = colors.textPrimary)
            Spacer(Modifier.height(10.dp))

            val tierLabels = listOf("偏经典热门", "稳妥偏多", "均衡 (40/40/20)", "偏爱黑马", "极限挖宝")
            Text(
              "热门稳妥 ↔ 小众挖宝：${tierLabels[preferences.tierBias.coerceIn(0, 4)]}",
              style = GitReelTypography.summary,
              color = colors.textSecondary,
            )
            Slider(
              value = preferences.tierBias.toFloat(),
              onValueChange = { viewModel.setTierBias(it.roundToInt()) },
              valueRange = 0f..4f,
              steps = 3,
            )

            Spacer(Modifier.height(6.dp))
            val expLabels = listOf("严格按口味", "轻度探索", "均衡 (每5张)", "高频探索", "跨界拉满 (每3张)")
            Text(
              "按我口味 ↔ 跨界探索：${expLabels[preferences.exploreBias.coerceIn(0, 4)]}",
              style = GitReelTypography.summary,
              color = colors.textSecondary,
            )
            Slider(
              value = preferences.exploreBias.toFloat(),
              onValueChange = { viewModel.setExploreBias(it.roundToInt()) },
              valueRange = 0f..4f,
              steps = 3,
            )
          }

          // Custom Radar Builder & Editor
          SectionCard {
            var editingId by remember { mutableStateOf<String?>(null) }
            var title by remember { mutableStateOf("") }
            var lang by remember { mutableStateOf("") }
            var topic by remember { mutableStateOf("") }
            var keyword by remember { mutableStateOf("") }
            var minStarsText by remember { mutableStateOf("50") }
            var maxStarsText by remember { mutableStateOf("") }

            Text(
              text = if (editingId == null) "自定义兴趣雷达" else "编辑雷达：$title",
              style = GitReelTypography.hook,
              color = colors.textPrimary,
            )
            Text("雷达会置顶到首页顶栏；未登录秒搜本地大池，登录后自动后台捞取 GitHub 长尾新仓。", style = GitReelTypography.chip, color = colors.textMuted)
            Spacer(Modifier.height(10.dp))

            OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("雷达名称（如 Compose 黑马）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedTextField(value = lang, onValueChange = { lang = it }, label = { Text("语言 (可选)") }, singleLine = true, modifier = Modifier.weight(1f))
              OutlinedTextField(value = topic, onValueChange = { topic = it }, label = { Text("Topic (可选)") }, singleLine = true, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(value = keyword, onValueChange = { keyword = it }, label = { Text("关键词 (可选)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedTextField(
                value = minStarsText,
                onValueChange = { minStarsText = it.filter(Char::isDigit) },
                label = { Text("最低 Star") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.weight(1f),
              )
              OutlinedTextField(
                value = maxStarsText,
                onValueChange = { maxStarsText = it.filter(Char::isDigit) },
                label = { Text("最高 Star (可留空)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.weight(1f),
              )
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Button(
                enabled = title.isNotBlank() && (lang.isNotBlank() || topic.isNotBlank() || keyword.isNotBlank()),
                onClick = {
                  val minS = minStarsText.toIntOrNull() ?: 50
                  val maxS = maxStarsText.toIntOrNull()
                  viewModel.saveCustomRadar(editingId, title, lang, topic, keyword, minStars = minS, maxStars = maxS)
                  editingId = null; title = ""; lang = ""; topic = ""; keyword = ""; minStarsText = "50"; maxStarsText = ""
                },
                shape = RoundedCornerShape(10.dp),
              ) {
                Text(if (editingId == null) "添加自定义雷达" else "保存修改")
              }
              if (editingId != null) {
                OutlinedButton(
                  onClick = {
                    editingId = null; title = ""; lang = ""; topic = ""; keyword = ""; minStarsText = "50"; maxStarsText = ""
                  },
                ) { Text("取消编辑") }
              }
            }

            if (state.radars.isNotEmpty()) {
              Spacer(Modifier.height(12.dp))
              HorizontalDivider(color = colors.hairline)
              for (radar in state.radars) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenRadarChannel(radar.id) }
                    .padding(vertical = 8.dp),
                ) {
                  Column(modifier = Modifier.weight(1f)) {
                    Text(radar.title, style = GitReelTypography.summary.copy(fontWeight = FontWeight.SemiBold), color = colors.textPrimary)
                    val starDesc = if (radar.maxStars != null) "★${radar.minStars}..${radar.maxStars}" else "★≥${radar.minStars}"
                    val desc = listOfNotNull(
                      radar.language?.let { "语言:$it" },
                      radar.topic?.let { "topic:$it" },
                      radar.keyword?.let { "词:$it" },
                      starDesc,
                    ).joinToString(" · ")
                    Text(desc, style = GitReelTypography.chip, color = colors.textMuted)
                  }
                  IconButton(
                    onClick = {
                      editingId = radar.id
                      title = radar.title
                      lang = radar.language.orEmpty()
                      topic = radar.topic.orEmpty()
                      keyword = radar.keyword.orEmpty()
                      minStarsText = radar.minStars.toString()
                      maxStarsText = radar.maxStars?.toString().orEmpty()
                    },
                  ) {
                    Icon(Icons.Rounded.Edit, contentDescription = "编辑", tint = colors.accent)
                  }
                  IconButton(onClick = { viewModel.deleteRadar(radar.id) }) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除", tint = colors.danger)
                  }
                }
              }
            }
          }

          // Learned Top Tastes (individually removable) & Reset
          SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
              Text("本机学到的口味标签", style = GitReelTypography.hook, color = colors.textPrimary)
              OutlinedButton(onClick = { viewModel.resetTaste() }) { Text("一键重置") }
            }
            Text("点击标签右侧 × 可移除单项偏好并立即重排首页。", style = GitReelTypography.chip, color = colors.textMuted)
            Spacer(Modifier.height(8.dp))
            val topTags = (state.taste.langWeights.entries.map { Triple("lang", it.key, "语言:${it.key}" to it.value) } +
              state.taste.topicWeights.entries.map { Triple("topic", it.key, "#${it.key}" to it.value) })
              .filter { it.third.second > 0.2 }
              .sortedByDescending { it.third.second }
              .take(12)
            if (topTags.isEmpty()) {
              Text("多刷几张卡片或 Star 几个仓库，这里会实时展示你的偏好画像（仅存本机）。", style = GitReelTypography.chip, color = colors.textMuted)
            } else {
              FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((kind, rawKey, pair) in topTags) {
                  val (label, weight) = pair
                  RemovableChip("$label +${String.format("%.1f", weight)}") {
                    viewModel.removeTasteTag(kind, rawKey)
                  }
                }
              }
            }
          }

          // Blocked Keywords & Authors
          SectionCard {
            Text("屏蔽管理", style = GitReelTypography.hook, color = colors.textPrimary)
            Spacer(Modifier.height(8.dp))
            var kwInput by remember { mutableStateOf("") }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedTextField(
                value = kwInput,
                onValueChange = { kwInput = it },
                label = { Text("屏蔽关键词") },
                singleLine = true,
                modifier = Modifier.weight(1f),
              )
              Button(
                enabled = kwInput.isNotBlank(),
                onClick = { viewModel.addBlockedKeyword(kwInput); kwInput = "" },
              ) { Text("添加") }
            }
            if (state.blockedKeywords.isNotEmpty() || state.blockedOwners.isNotEmpty()) {
              Spacer(Modifier.height(10.dp))
              FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (kw in state.blockedKeywords) {
                  RemovableChip("词:$kw") { viewModel.removeBlockedKeyword(kw) }
                }
                for (owner in state.blockedOwners) {
                  RemovableChip("@$owner") { viewModel.removeBlockedOwner(owner) }
                }
              }
            }
          }
        }

        2 -> {
          // Appearance & Geek Particle Background
          SectionCard {
            Text("外观与极客粒子背景", style = GitReelTypography.hook, color = colors.textPrimary)
            Spacer(Modifier.height(10.dp))
            Text("主题模式", style = GitReelTypography.chip, color = colors.textMuted)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              FilterPill("深色", preferences.themeMode == ThemeMode.DARK) { viewModel.setThemeMode(ThemeMode.DARK) }
              FilterPill("浅色", preferences.themeMode == ThemeMode.LIGHT) { viewModel.setThemeMode(ThemeMode.LIGHT) }
              FilterPill("跟随系统", preferences.themeMode == ThemeMode.SYSTEM) { viewModel.setThemeMode(ThemeMode.SYSTEM) }
            }

            Spacer(Modifier.height(14.dp))
            Text("极客粒子氛围底（零分配 Canvas，退后台自动暂停）", style = GitReelTypography.chip, color = colors.textMuted)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              FilterPill("关闭", preferences.particleMode == ParticleMode.OFF) { viewModel.setParticleMode(ParticleMode.OFF) }
              FilterPill("克制", preferences.particleMode == ParticleMode.SUBTLE) { viewModel.setParticleMode(ParticleMode.SUBTLE) }
              FilterPill("极客", preferences.particleMode == ParticleMode.GEEK) { viewModel.setParticleMode(ParticleMode.GEEK) }
            }

            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
              Text("优先显示中文钩子与摘要", style = GitReelTypography.summary, color = colors.textPrimary)
              Switch(checked = preferences.preferChinese, onCheckedChange = { viewModel.setPreferChinese(it) })
            }
          }

          // BYOK LLM README Translator with Test Connection
          SectionCard {
            Text("详情页 BYOK 中译（OpenAI 兼容接口）", style = GitReelTypography.hook, color = colors.textPrimary)
            Text("仓库无官方中文 README 时，用于按块翻译英文正文（代码块原样保留，API Key 用 Keystore 加密存储）。", style = GitReelTypography.chip, color = colors.textMuted)
            Spacer(Modifier.height(8.dp))
            var baseUrl by remember(preferences.byokConfig.baseUrl) { mutableStateOf(preferences.byokConfig.baseUrl) }
            var apiKey by remember(preferences.byokConfig.apiKey) { mutableStateOf(preferences.byokConfig.apiKey) }
            var model by remember(preferences.byokConfig.model) { mutableStateOf(preferences.byokConfig.model) }
            OutlinedTextField(value = baseUrl, onValueChange = { baseUrl = it }, label = { Text("API Base URL") }, placeholder = { Text("https://api.deepseek.com/v1") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (baseUrl.isNotBlank() && !baseUrl.trim().startsWith("https://")) {
              Text("提示：Base URL 必须以 https:// 开头", style = GitReelTypography.chip, color = colors.danger)
            }
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(value = apiKey, onValueChange = { apiKey = it }, label = { Text("API Key") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text("Model") }, placeholder = { Text("deepseek-chat / gpt-4o-mini") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Button(onClick = { viewModel.saveByokConfig(baseUrl, apiKey, model) }) { Text("保存配置") }
              OutlinedButton(
                enabled = !state.isTestingByok,
                onClick = { viewModel.testByokConnection(baseUrl, apiKey, model) },
              ) {
                if (state.isTestingByok) {
                  CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                  Spacer(Modifier.width(6.dp))
                }
                Text("测试连接")
              }
            }
          }

          // Network & Optional Self-hosted Cloudflare Worker Accelerator
          SectionCard {
            Text("国内加速代理与分片源（可选）", style = GitReelTypography.hook, color = colors.textPrimary)
            Text("填入你自建的 Cloudflare Worker 地址后，GitHub API / Device 登录 / README / 封面图片自动走白名单加速；留空则直连。", style = GitReelTypography.chip, color = colors.textMuted)
            Spacer(Modifier.height(8.dp))
            var workerUrl by remember(preferences.customWorkerUrl) { mutableStateOf(preferences.customWorkerUrl) }
            var shardUrl by remember(preferences.customShardBaseUrl) { mutableStateOf(preferences.customShardBaseUrl) }
            OutlinedTextField(value = workerUrl, onValueChange = { workerUrl = it }, label = { Text("Cloudflare Worker 加速域名") }, placeholder = { Text("https://gitreel.yourname.workers.dev") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (workerUrl.isNotBlank() && !workerUrl.trim().startsWith("https://")) {
              Text("提示：Worker 地址必须以 https:// 开头，否则不会生效", style = GitReelTypography.chip, color = colors.danger)
            }
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(value = shardUrl, onValueChange = { shardUrl = it }, label = { Text("自定义分片源 Base URL") }, placeholder = { Text("https://fastly.jsdelivr.net/gh/LERNEN814/gitreel@data") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (shardUrl.isNotBlank() && !shardUrl.trim().startsWith("https://")) {
              Text("提示：分片源 URL 必须以 https:// 开头", style = GitReelTypography.chip, color = colors.danger)
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = { viewModel.saveNetworkConfig(workerUrl, shardUrl) }) { Text("保存网络配置") }
          }
        }
      }
    }
  }
}

@Composable
private fun SectionCard(content: @Composable () -> Unit) {
  val colors = LocalGitReelColors.current
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(colors.surface)
      .border(1.dp, colors.hairline, RoundedCornerShape(14.dp))
      .padding(14.dp),
  ) {
    content()
  }
}

@Composable
private fun FilterPill(label: String, selected: Boolean, onClick: () -> Unit) {
  val colors = LocalGitReelColors.current
  Text(
    text = label,
    style = GitReelTypography.chip.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium),
    color = if (selected) colors.textPrimary else colors.textSecondary,
    modifier = Modifier
      .clip(RoundedCornerShape(999.dp))
      .background(if (selected) colors.accent.copy(alpha = 0.24f) else colors.surfaceElevated)
      .border(1.dp, if (selected) colors.accent else colors.hairline, RoundedCornerShape(999.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 12.dp, vertical = 7.dp),
  )
}

@Composable
private fun RemovableChip(label: String, onRemove: () -> Unit) {
  val colors = LocalGitReelColors.current
  Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier
      .clip(RoundedCornerShape(8.dp))
      .background(colors.surfaceElevated)
      .clickable(onClick = onRemove)
      .padding(horizontal = 8.dp, vertical = 4.dp),
  ) {
    Text(label, style = GitReelTypography.chip, color = colors.textSecondary)
    Spacer(Modifier.width(4.dp))
    Icon(Icons.Rounded.Close, contentDescription = "移除", tint = colors.textMuted, modifier = Modifier.size(13.dp))
  }
}
