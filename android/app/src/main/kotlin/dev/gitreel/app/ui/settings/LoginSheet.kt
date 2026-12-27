package dev.gitreel.app.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gitreel.app.BuildConfig
import dev.gitreel.app.data.remote.DeviceCodeSession
import dev.gitreel.app.data.repo.AuthRepository
import dev.gitreel.app.ui.theme.GitReelTypography
import dev.gitreel.app.ui.theme.LocalGitReelColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginSheet(
  authRepository: AuthRepository,
  savedClientId: String,
  onSaveClientId: (String) -> Unit,
  onFinished: (Boolean) -> Unit,
) {
  val colors = LocalGitReelColors.current
  val context = LocalContext.current
  val scope = rememberCoroutineScope()

  var selectedTab by remember { mutableIntStateOf(0) } // 0 = Device Flow, 1 = PAT
  var clientId by remember { mutableStateOf(savedClientId.ifBlank { BuildConfig.DEFAULT_GITHUB_CLIENT_ID }) }
  var deviceSession by remember { mutableStateOf<DeviceCodeSession?>(null) }
  var patInput by remember { mutableStateOf("") }
  var busy by remember { mutableStateOf(false) }
  var errorText by remember { mutableStateOf<String?>(null) }
  var pollJob by remember { mutableStateOf<Job?>(null) }

  ModalBottomSheet(
    onDismissRequest = {
      pollJob?.cancel()
      onFinished(false)
    },
    containerColor = colors.surface,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 20.dp)
        .padding(bottom = 32.dp),
    ) {
      Text("登录 GitHub", style = GitReelTypography.repoTitle.copy(fontSize = 20.sp), color = colors.textPrimary)
      Spacer(Modifier.height(4.dp))
      Text(
        text = "解锁真实 Star / Fork / 关注，并用你的 5,000 次/小时个人额度开启 Star 图谱个性化召回。令牌仅加密保存在本机 Android Keystore。",
        style = GitReelTypography.summary,
        color = colors.textSecondary,
      )
      Spacer(Modifier.height(12.dp))

      PrimaryTabRow(selectedTabIndex = selectedTab, containerColor = colors.surface) {
        Tab(selected = selectedTab == 0, onClick = { selectedTab = 0; errorText = null }, text = { Text("Device Flow 授权") })
        Tab(selected = selectedTab == 1, onClick = { selectedTab = 1; errorText = null }, text = { Text("PAT 快捷登录") })
      }
      Spacer(Modifier.height(14.dp))

      if (selectedTab == 0) {
        OutlinedTextField(
          value = clientId,
          onValueChange = { clientId = it },
          label = { Text("GitHub OAuth App Client ID") },
          placeholder = { Text("Ov23li...") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))

        val session = deviceSession
        if (session == null) {
          Button(
            enabled = !busy && clientId.isNotBlank(),
            onClick = {
              onSaveClientId(clientId.trim())
              busy = true
              errorText = null
              pollJob?.cancel()
              pollJob = scope.launch {
                runCatching { authRepository.startDeviceFlow(clientId.trim()) }
                  .onSuccess { s ->
                    deviceSession = s
                    val res = authRepository.pollDeviceToken(s)
                    busy = false
                    res.onSuccess { onFinished(true) }
                      .onFailure { errorText = it.message ?: "授权未完成" }
                  }
                  .onFailure {
                    busy = false
                    errorText = it.message ?: "无法发起设备授权，请检查网络或 Client ID"
                  }
              }
            },
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth().height(46.dp),
          ) {
            if (busy) CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
            else Text("获取 8 位授权码")
          }
        } else {
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(12.dp))
              .background(colors.canvas)
              .border(1.dp, colors.hairline, RoundedCornerShape(12.dp))
              .padding(16.dp),
          ) {
            Text("在 GitHub 验证页面输入以下授权码", style = GitReelTypography.chip, color = colors.textMuted)
            Spacer(Modifier.height(6.dp))
            Text(
              text = session.userCode,
              style = GitReelTypography.repoTitle.copy(fontSize = 26.sp, fontWeight = FontWeight.Bold),
              color = colors.accent,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              Button(
                onClick = {
                  val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                  cm.setPrimaryClip(ClipData.newPlainText("github_code", session.userCode))
                  runCatching {
                    CustomTabsIntent.Builder().build().launchUrl(context, Uri.parse(session.verificationUri))
                  }
                },
                shape = RoundedCornerShape(10.dp),
              ) {
                Text("复制并打开 GitHub 验证")
              }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
              CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
              Spacer(Modifier.width(8.dp))
              Text("等待你在浏览器确认授权…", style = GitReelTypography.chip, color = colors.textSecondary)
            }
          }
        }
      } else {
        OutlinedTextField(
          value = patInput,
          onValueChange = { patInput = it },
          label = { Text("GitHub Personal Access Token (PAT)") },
          placeholder = { Text("ghp_... 或 github_pat_...") },
          visualTransformation = PasswordVisualTransformation(),
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        Button(
          enabled = !busy && patInput.isNotBlank(),
          onClick = {
            busy = true
            errorText = null
            scope.launch {
              val res = authRepository.signInWithPat(patInput)
              busy = false
              res.onSuccess { onFinished(true) }
                .onFailure { errorText = it.message ?: "PAT 校验失败" }
            }
          },
          shape = RoundedCornerShape(10.dp),
          modifier = Modifier.fillMaxWidth().height(46.dp),
        ) {
          if (busy) CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
          else Text("验证并加密登录")
        }
      }

      if (errorText != null) {
        Spacer(Modifier.height(10.dp))
        Text(errorText!!, style = GitReelTypography.chip, color = colors.danger)
      }

      Spacer(Modifier.height(8.dp))
      OutlinedButton(
        onClick = {
          pollJob?.cancel()
          onFinished(false)
        },
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text("暂不登录")
      }
    }
  }
}
