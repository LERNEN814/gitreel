package dev.gitreel.app.media

import android.content.Context
import androidx.media3.common.MediaItem as ExoMediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer

/**
 * Single reusable Media3 ExoPlayer pool: at most ONE hardware video decoder is alive
 * across the entire feed, bound strictly to the settled page's active video slide.
 */
class SharedVideoPlayer(private val context: Context) {
  private var player: ExoPlayer? = null
  private var currentUrl: String? = null

  fun acquire(): ExoPlayer {
    return player ?: ExoPlayer.Builder(context.applicationContext).build().also { exo ->
      exo.repeatMode = Player.REPEAT_MODE_ONE
      exo.volume = 0f // muted autoplay like short-video feeds
      player = exo
    }
  }

  fun bind(videoUrl: String, playWhenReady: Boolean) {
    val exo = acquire()
    if (currentUrl != videoUrl) {
      currentUrl = videoUrl
      exo.setMediaItem(ExoMediaItem.fromUri(videoUrl))
      exo.prepare()
    }
    exo.playWhenReady = playWhenReady
  }

  fun pause() {
    player?.playWhenReady = false
  }

  fun release() {
    currentUrl = null
    player?.release()
    player = null
  }
}
