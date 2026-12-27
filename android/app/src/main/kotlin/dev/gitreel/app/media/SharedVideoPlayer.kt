package dev.gitreel.app.media

import android.content.Context
import androidx.media3.common.MediaItem as ExoMediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer

/**
 * Pure JVM-testable coordination state ensuring an outgoing video card's onDispose
 * never pauses a newly settled video card sharing the singleton ExoPlayer.
 */
class VideoSessionCoordinator {
  var activeUrl: String? = null
    private set
  var isPlaying: Boolean = false
    private set

  fun onBound(url: String, playWhenReady: Boolean) {
    activeUrl = url
    isPlaying = playWhenReady
  }

  fun shouldPauseFor(url: String): Boolean {
    if (activeUrl == url) {
      isPlaying = false
      return true
    }
    return false
  }

  fun onPauseAll() {
    isPlaying = false
  }

  fun onRelease() {
    activeUrl = null
    isPlaying = false
  }
}

/**
 * Single reusable Media3 ExoPlayer pool: at most ONE hardware video decoder is alive
 * across the entire feed, bound strictly to the settled page's active video slide.
 */
class SharedVideoPlayer(private val context: Context) {
  private var player: ExoPlayer? = null
  private val coordinator = VideoSessionCoordinator()

  fun acquire(): ExoPlayer {
    return player ?: ExoPlayer.Builder(context.applicationContext).build().also { exo ->
      exo.repeatMode = Player.REPEAT_MODE_ONE
      exo.volume = 0f // muted autoplay like short-video feeds
      player = exo
    }
  }

  fun bind(videoUrl: String, playWhenReady: Boolean) {
    val exo = acquire()
    val urlChanged = coordinator.activeUrl != videoUrl
    coordinator.onBound(videoUrl, playWhenReady)
    if (urlChanged) {
      exo.setMediaItem(ExoMediaItem.fromUri(videoUrl))
      exo.prepare()
    }
    exo.playWhenReady = playWhenReady
  }

  fun pauseIfUrl(videoUrl: String) {
    if (coordinator.shouldPauseFor(videoUrl)) {
      player?.playWhenReady = false
    }
  }

  fun pause() {
    coordinator.onPauseAll()
    player?.playWhenReady = false
  }

  fun release() {
    coordinator.onRelease()
    player?.release()
    player = null
  }
}
