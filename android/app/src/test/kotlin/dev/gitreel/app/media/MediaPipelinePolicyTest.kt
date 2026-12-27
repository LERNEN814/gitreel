package dev.gitreel.app.media

import dev.gitreel.app.data.model.MediaItem
import dev.gitreel.app.data.model.MediaKind
import dev.gitreel.app.data.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaPipelinePolicyTest {

  @Test
  fun heavyGif_disablesAnimationOnMeteredNetwork_andAnimatesOnUnmetered() {
    val heavyGif = MediaItem(
      type = MediaType.GIF,
      url = "https://raw.githubusercontent.com/a/b/main/big.gif",
      kind = MediaKind.DEMO,
      bytes = 8_000_000L,
      heavy = true,
    )
    val meteredPlan = resolveMediaPlan(heavyGif, repoFullName = "a/b", isMetered = true, workerBaseUrl = null)
    assertFalse("Heavy GIF must not animate on metered networks", meteredPlan.animateGif)
    assertEquals("https://opengraph.githubassets.com/1/a/b", meteredPlan.staticFallbackUrl)

    val wifiPlan = resolveMediaPlan(heavyGif, repoFullName = "a/b", isMetered = false, workerBaseUrl = null)
    assertTrue("Heavy GIF may animate on unmetered Wi-Fi", wifiPlan.animateGif)
  }

  @Test
  fun prewarmIndices_selectsExactlyNextTwoCardsWithinBounds() {
    assertEquals(listOf(4, 5), upcomingPrewarmIndices(settledIndex = 3, totalSize = 10))
    assertEquals(listOf(9), upcomingPrewarmIndices(settledIndex = 8, totalSize = 10))
    assertEquals(emptyList<Int>(), upcomingPrewarmIndices(settledIndex = 9, totalSize = 10))
    assertEquals(emptyList<Int>(), upcomingPrewarmIndices(settledIndex = 0, totalSize = 0))
  }

  @Test
  fun mediaPlan_buildsWorkerFallbackOnlyWhenConfigured() {
    val item = MediaItem(
      type = MediaType.IMG,
      url = "https://raw.githubusercontent.com/a/b/main/shot.png",
      kind = MediaKind.SHOT,
    )
    val noWorker = resolveMediaPlan(item, repoFullName = "a/b", isMetered = false, workerBaseUrl = "")
    assertNull(noWorker.proxyFallbackUrl)

    val withWorker = resolveMediaPlan(
      item,
      repoFullName = "a/b",
      isMetered = false,
      workerBaseUrl = "https://acc.workers.dev/",
    )
    assertTrue(withWorker.proxyFallbackUrl!!.startsWith("https://acc.workers.dev/media?u="))
  }

  @Test
  fun resolveVideoUrl_usesWorkerProxyWhenConfigured() {
    val raw = "https://user-attachments.githubusercontent.com/assets/demo.mp4"
    assertEquals(raw, resolveVideoUrl(raw, null))
    assertEquals(raw, resolveVideoUrl(raw, ""))
    val proxied = resolveVideoUrl(raw, "https://acc.workers.dev/")
    assertTrue(proxied.startsWith("https://acc.workers.dev/media?u="))
  }

  @Test
  fun videoSessionCoordinator_pauseIfUrl_onlyPausesMatchingActiveUrl() {
    val coord = VideoSessionCoordinator()
    coord.onBound("https://example.com/a.mp4", playWhenReady = true)
    coord.onBound("https://example.com/b.mp4", playWhenReady = true)
    // Stale dispose from card A must NOT pause newly active card B
    assertFalse(coord.shouldPauseFor("https://example.com/a.mp4"))
    assertTrue(coord.isPlaying)
    // Dispose from active card B pauses cleanly
    assertTrue(coord.shouldPauseFor("https://example.com/b.mp4"))
    assertFalse(coord.isPlaying)
  }
}
