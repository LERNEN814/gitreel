package dev.gitreel.app.ui.detail

import dev.gitreel.app.data.model.ByokConfig
import dev.gitreel.app.data.model.MediaItem
import dev.gitreel.app.data.model.MediaKind
import dev.gitreel.app.data.model.MediaType
import dev.gitreel.app.data.model.RepoCard
import dev.gitreel.app.data.model.RepoTier
import dev.gitreel.app.data.model.packRgb
import dev.gitreel.app.data.remote.ByokTranslatorClient
import dev.gitreel.app.data.remote.MarkdownBlockTranslator
import dev.gitreel.app.ui.components.MdBlock
import dev.gitreel.app.ui.components.MdSpan
import dev.gitreel.app.ui.components.parseCommonMarkDocument
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RepoDetailViewModelTest {

  private val dispatcher = StandardTestDispatcher()

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun repo(id: Long, fullName: String): RepoCard = RepoCard(
    id = id,
    fullName = fullName,
    owner = fullName.substringBefore('/'),
    name = fullName.substringAfter('/'),
    avatarUrl = "https://avatars.githubusercontent.com/u/$id",
    stars = 800,
    forks = 50,
    language = "Kotlin",
    license = "MIT",
    topics = listOf("android"),
    createdAtEpochMs = 1_796_000_000_000L,
    pushedAtEpochMs = 1_798_300_000_000L,
    tier = RepoTier.GEM,
    qualityScore = 80.0,
    velocityScore = 24.0,
    hookEn = "Fast tool $id",
    hookZh = "极速工具 $id",
    summaryEn = "Summary $id",
    summaryZh = "摘要 $id",
    installCmd = "cargo install tool$id",
    media = listOf(MediaItem(MediaType.IMG, "https://example.com/$id.png", MediaKind.SHOT)),
    accentRgb = packRgb(59, 130, 246),
    homepage = null,
    defaultBranch = "main",
    channels = listOf("recommend"),
  )

  @Test
  fun prefersNativeChineseReadme_withoutCallingByok() = runTest {
    var byokCalls = 0
    val cache = mutableMapOf<Pair<String, String>, String>()
    val vm = RepoDetailViewModel(
      fetchReadme = { _, _, zhOnly ->
        if (zhOnly) "# 中文文档\n\n这是项目自带的官方中文说明。" else "# English Docs\n\nOriginal README."
      },
      readCache = { full, lang -> cache[full to lang] },
      writeCache = { full, lang, content -> cache[full to lang] = content },
      translator = object : MarkdownBlockTranslator {
        override suspend fun translateBlocks(blocks: List<String>, config: ByokConfig): Result<List<String>> {
          byokCalls++
          return Result.success(blocks)
        }
      },
      byokConfigProvider = { ByokConfig("https://api.example.com/v1", "sk-test", "gpt-4o-mini") },
    )

    vm.openRepo(repo(1, "acme/native-zh"))
    advanceUntilIdle()

    vm.toggleChineseReadme()
    advanceUntilIdle()

    assertTrue(vm.uiState.value.showingChinese)
    assertTrue(vm.uiState.value.displayedMarkdown.contains("官方中文说明"))
    assertEquals(0, byokCalls)
  }

  @Test
  fun byok_translatesProseOnly_andPreservesFencedCodeBlocks() = runTest {
    val rawEnglish = """
      # Demo App

      Fast native Android toolkit for GitHub discovery.

      ```kotlin
      val x = 42
      println("keep code untouched")
      ```

      Supports offline Room buffering.
    """.trimIndent()
    val cache = mutableMapOf<Pair<String, String>, String>()

    val vm = RepoDetailViewModel(
      fetchReadme = { _, _, zhOnly -> if (zhOnly) null else rawEnglish },
      readCache = { full, lang -> cache[full to lang] },
      writeCache = { full, lang, content -> cache[full to lang] = content },
      translator = object : MarkdownBlockTranslator {
        override suspend fun translateBlocks(blocks: List<String>, config: ByokConfig): Result<List<String>> {
          assertFalse("Fenced code block must NOT be sent to translator", blocks.any { it.contains("val x = 42") })
          return Result.success(blocks.map { "【译】$it" })
        }
      },
      byokConfigProvider = { ByokConfig("https://api.example.com/v1", "sk-test", "gpt-4o-mini") },
    )

    vm.openRepo(repo(2, "acme/en-only"))
    advanceUntilIdle()

    vm.toggleChineseReadme()
    advanceUntilIdle()

    val md = vm.uiState.value.displayedMarkdown
    assertTrue(vm.uiState.value.showingChinese)
    assertTrue("Translated prose missing", md.contains("【译】Fast native Android toolkit"))
    assertTrue("Fenced code block must remain intact", md.contains("val x = 42\nprintln(\"keep code untouched\")"))
    assertTrue("Translated markdown must be cached", cache.containsKey("acme/en-only" to "zh_byok"))
  }

  @Test
  fun switchingOrDismissingRepo_cancelsInflightByokTranslation_withoutOverwritingNewRepo() = runTest {
    val slowGate = CompletableDeferred<List<String>>()
    val vm = RepoDetailViewModel(
      fetchReadme = { full, _, zhOnly ->
        if (zhOnly) null
        else if (full == "acme/repo-a") "# Repo A\n\nAlpha description."
        else "# Repo B\n\nBeta description."
      },
      readCache = { _, _ -> null },
      writeCache = { _, _, _ -> },
      translator = object : MarkdownBlockTranslator {
        override suspend fun translateBlocks(blocks: List<String>, config: ByokConfig): Result<List<String>> {
          return Result.success(slowGate.await())
        }
      },
      byokConfigProvider = { ByokConfig("https://api.example.com/v1", "sk-test", "gpt-4o-mini") },
    )

    vm.openRepo(repo(10, "acme/repo-a"))
    advanceUntilIdle()
    vm.toggleChineseReadme() // starts slow BYOK translation for repo A
    advanceUntilIdle()

    // User switches to repo B before repo A's BYOK call finishes
    vm.openRepo(repo(20, "acme/repo-b"))
    advanceUntilIdle()

    // Now delayed repo A response resolves
    slowGate.complete(listOf("STALE ALPHA TRANSLATION"))
    advanceUntilIdle()

    assertEquals("acme/repo-b", vm.uiState.value.repo?.fullName)
    assertFalse(vm.uiState.value.showingChinese)
    assertFalse(
      "Stale translation from repo A must never overwrite repo B",
      vm.uiState.value.displayedMarkdown.contains("STALE ALPHA"),
    )
    assertTrue(vm.uiState.value.displayedMarkdown.contains("Beta description"))
  }

  @Test
  fun byokTranslatorClient_cancelsInflightHttpCallPromptlyOnCoroutineCancellation() = runBlocking {
    val server = MockWebServer()
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        return MockResponse()
          .setHeadersDelay(5, TimeUnit.SECONDS)
          .setBody("""{"choices":[{"message":{"content":"{\"blocks\":[\"译文\"]}"}}]}""")
      }
    }
    server.start()
    try {
      val client = ByokTranslatorClient(
        OkHttpClient.Builder()
          .readTimeout(10, TimeUnit.SECONDS)
          .build(),
      )
      val cfg = ByokConfig(
        baseUrl = server.url("/v1").toString().trimEnd('/'),
        apiKey = "sk-test",
        model = "gpt-4o-mini",
      )
      val start = System.currentTimeMillis()
      val job = launch(Dispatchers.IO) {
        client.translateBlocks(listOf("Slow English block"), cfg)
      }
      delay(100)
      job.cancel()
      job.join()
      val elapsed = System.currentTimeMillis() - start
      assertTrue("Cancelling BYOK HTTP call took ${elapsed}ms (expected < 1500ms)", elapsed < 1500L)
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun parseCommonMarkDocument_extractsLinksBoldItalicBlockquotesImagesAndTruncationFlag() {
    val longTail = (1..125).joinToString("\n\n") { "Paragraph number $it for truncation check." }
    val md = """
      # Title

      Read [Docs](https://example.com/docs) with **bold**, *italic*, and `inline()`.

      > Important blockquote note.

      ![Architecture](assets/arch.png)
    """.trimIndent() + "\n\n" + longTail

    val doc = parseCommonMarkDocument(md, repoFullName = "acme/demo", defaultBranch = "main")
    assertTrue("Expected truncated=true for >120 blocks", doc.truncated)
    val para = doc.blocks.filterIsInstance<MdBlock.ParagraphBlock>().first()
    assertTrue("Expected clickable link span", para.spans.any { it is MdSpan.Link && it.url == "https://example.com/docs" })
    assertTrue("Expected bold span", para.spans.any { it is MdSpan.Bold && it.text == "bold" })
    assertTrue("Expected italic span", para.spans.any { it is MdSpan.Italic && it.text == "italic" })
    assertTrue("Expected blockquote block", doc.blocks.any { it is MdBlock.BlockQuoteBlock })
    val img = doc.blocks.filterIsInstance<MdBlock.ImageBlock>().firstOrNull()
    assertEquals("https://raw.githubusercontent.com/acme/demo/main/assets/arch.png", img?.url)
  }
}
