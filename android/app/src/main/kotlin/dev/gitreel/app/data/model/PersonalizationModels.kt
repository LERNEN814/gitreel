package dev.gitreel.app.data.model

import androidx.compose.runtime.Immutable

enum class ThemeMode { SYSTEM, DARK, LIGHT }

enum class ParticleMode { OFF, SUBTLE, GEEK }

@Immutable
data class ByokConfig(
  val baseUrl: String = "",
  val apiKey: String = "",
  val model: String = "gpt-4o-mini",
) {
  val isConfigured: Boolean
    get() = baseUrl.startsWith("https://") && apiKey.isNotBlank() && model.isNotBlank()
}

@Immutable
data class UserPreferences(
  val themeMode: ThemeMode = ThemeMode.DARK,
  val particleMode: ParticleMode = ParticleMode.SUBTLE,
  /** 0 = Classic heavy, 2 = Balanced (40/40/20), 4 = Hidden Gems heavy */
  val tierBias: Int = 2,
  /** 0 = Strict Taste, 2 = Balanced (every 5th), 4 = High Explore (every 3rd) */
  val exploreBias: Int = 2,
  val customWorkerUrl: String = "",
  val customShardBaseUrl: String = "",
  val githubClientId: String = "",
  val byokConfig: ByokConfig = ByokConfig(),
  val onboardingCompleted: Boolean = false,
  val preferChinese: Boolean = true,
)

@Immutable
data class CustomRadar(
  val id: String,
  val title: String,
  val language: String? = null,
  val topic: String? = null,
  val keyword: String? = null,
  val minStars: Int = 50,
  val maxStars: Int? = null,
  val createdAtMs: Long = System.currentTimeMillis(),
)

@Immutable
data class TasteProfile(
  val langWeights: Map<String, Double> = emptyMap(),
  val topicWeights: Map<String, Double> = emptyMap(),
  val ownerWeights: Map<String, Double> = emptyMap(),
  val tierWeights: Map<RepoTier, Double> = emptyMap(),
  val updatedAtMs: Long = 0L,
) {
  val signalCount: Int
    get() = langWeights.size + topicWeights.size + ownerWeights.size
}

@Immutable
data class ChannelTab(
  val id: String,
  val label: String,
  val isCustomRadar: Boolean = false,
)

object DefaultChannels {
  val core: List<ChannelTab> = listOf(
    ChannelTab("recommend", "推荐"),
    ChannelTab("gems", "黑马"),
    ChannelTab("rising", "飙升"),
    ChannelTab("ai", "AI"),
    ChannelTab("tools", "工具"),
    ChannelTab("selfhosted", "自托管"),
    ChannelTab("mobile", "移动端"),
    ChannelTab("systems", "系统"),
    ChannelTab("fun", "好玩"),
    ChannelTab("kotlin", "Kotlin"),
    ChannelTab("rust", "Rust"),
    ChannelTab("python", "Python"),
    ChannelTab("typescript", "TypeScript"),
    ChannelTab("go", "Go"),
  )
}
