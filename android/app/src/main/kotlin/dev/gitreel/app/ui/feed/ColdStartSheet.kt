package dev.gitreel.app.ui.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gitreel.app.ui.theme.GitReelTypography
import dev.gitreel.app.ui.theme.LocalGitReelColors

private val ONBOARDING_INTERESTS = listOf(
  "ai" to "AI / Agent",
  "kotlin" to "Android / Kotlin",
  "rust" to "Rust",
  "python" to "Python",
  "typescript" to "TypeScript",
  "go" to "Go",
  "cli" to "终端 / CLI 工具",
  "self-hosted" to "自托管 / Homelab",
  "game" to "好玩 / 游戏引擎",
  "security" to "安全 / 逆向",
  "database" to "数据库 / 内核",
  "docker" to "DevOps / 容器",
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ColdStartSheet(
  onComplete: (List<String>) -> Unit,
  onSkip: () -> Unit,
) {
  val colors = LocalGitReelColors.current
  val selected = remember { mutableStateListOf<String>() }

  ModalBottomSheet(
    onDismissRequest = onSkip,
    containerColor = colors.surface,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 20.dp)
        .padding(bottom = 28.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          text = "定制你的 GitHub 口味",
          style = GitReelTypography.repoTitle.copy(fontSize = 20.sp),
          color = colors.textPrimary,
        )
        TextButton(onClick = onSkip) {
          Text("跳过", color = colors.textMuted)
        }
      }
      Spacer(Modifier.height(6.dp))
      Text(
        text = "挑几个感兴趣的方向（推荐 3 个），首屏即刻按你的口味优先推送黑马项目，拒绝千篇一律。",
        style = GitReelTypography.summary,
        color = colors.textSecondary,
      )
      Spacer(Modifier.height(16.dp))

      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        for ((key, label) in ONBOARDING_INTERESTS) {
          val isOn = key in selected
          Text(
            text = label,
            style = GitReelTypography.chip.copy(
              fontSize = 13.5.sp,
              fontWeight = if (isOn) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = if (isOn) colors.textPrimary else colors.textSecondary,
            modifier = Modifier
              .clip(RoundedCornerShape(10.dp))
              .background(if (isOn) colors.accent.copy(alpha = 0.22f) else colors.surfaceElevated)
              .border(
                width = 1.dp,
                color = if (isOn) colors.accent else colors.hairline,
                shape = RoundedCornerShape(10.dp),
              )
              .clickable {
                if (isOn) selected.remove(key) else selected.add(key)
              }
              .padding(horizontal = 13.dp, vertical = 9.dp),
          )
        }
      }

      Spacer(Modifier.height(22.dp))
      Button(
        onClick = { onComplete(selected.toList()) },
        colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
          .fillMaxWidth()
          .height(48.dp),
      ) {
        Text(
          text = if (selected.isEmpty()) "直接开始刷" else "按已选 ${selected.size} 项开始刷",
          fontWeight = FontWeight.SemiBold,
        )
      }
    }
  }
}
