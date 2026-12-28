package dev.gitreel.app.ui.components

import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.gitreel.app.data.model.ParticleMode
import dev.gitreel.app.data.model.packRgb
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Zero-allocation particle simulation backed by primitive FloatArrays.
 * All coordinates remain normalized inside [0f, 1f].
 */
class ParticleFieldEngine(
  val count: Int = 36,
  seed: Long = 20261227L,
) {
  val x = FloatArray(count)
  val y = FloatArray(count)
  val vx = FloatArray(count)
  val vy = FloatArray(count)
  val radiusDp = FloatArray(count)

  init {
    val rng = Random(seed)
    for (i in 0 until count) {
      x[i] = rng.nextFloat()
      y[i] = rng.nextFloat()
      val angle = rng.nextFloat() * 6.2831855f
      val speed = 0.008f + rng.nextFloat() * 0.016f
      vx[i] = kotlin.math.cos(angle) * speed
      vy[i] = kotlin.math.sin(angle) * speed
      radiusDp[i] = 1.2f + rng.nextFloat() * 1.4f
    }
  }

  fun step(dtSec: Float) {
    val dt = dtSec.coerceIn(0f, 0.05f)
    for (i in 0 until count) {
      var nx = x[i] + vx[i] * dt
      var ny = y[i] + vy[i] * dt
      if (nx < 0f) nx += 1f else if (nx > 1f) nx -= 1f
      if (ny < 0f) ny += 1f else if (ny > 1f) ny -= 1f
      x[i] = nx.coerceIn(0f, 1f)
      y[i] = ny.coerceIn(0f, 1f)
    }
  }
}

fun particleMaxAlpha(isDark: Boolean, mode: ParticleMode): Float = when (mode) {
  ParticleMode.OFF -> 0f
  ParticleMode.SUBTLE -> if (isDark) 0.13f else 0.08f
  ParticleMode.GEEK -> if (isDark) 0.18f else 0.12f
}

fun lerpAccentRgb(rgbA: Int, rgbB: Int, fraction: Float): Int {
  val t = fraction.coerceIn(0f, 1f)
  val ar = (rgbA ushr 16) and 0xFF
  val ag = (rgbA ushr 8) and 0xFF
  val ab = rgbA and 0xFF
  val br = (rgbB ushr 16) and 0xFF
  val bg = (rgbB ushr 8) and 0xFF
  val bb = rgbB and 0xFF
  return packRgb(
    r = (ar + (br - ar) * t + 0.5f).toInt(),
    g = (ag + (bg - ag) * t + 0.5f).toInt(),
    b = (ab + (bb - ab) * t + 0.5f).toInt(),
  )
}

@Composable
fun GeekParticleBackground(
  accentRgbProvider: () -> Int,
  mode: ParticleMode,
  isDark: Boolean,
  paused: Boolean = false,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  var inForeground by remember { mutableStateOf(true) }

  var reducedMotion by remember(context) {
    mutableStateOf(
      runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
      }.getOrDefault(false),
    )
  }

  DisposableEffect(lifecycleOwner) {
    val obs = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_RESUME -> {
          inForeground = true
          reducedMotion = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
          }.getOrDefault(false)
        }
        Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> inForeground = false
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(obs)
    onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
  }

  val count = if (mode == ParticleMode.GEEK) 42 else 32
  val engine = remember(count) { ParticleFieldEngine(count = count) }
  var frameTick by remember { mutableLongStateOf(0L) }

  // Cached ambient glow brush so frame ticks allocate zero Brush / List objects
  var cachedAccentRgb by remember { mutableStateOf(Int.MIN_VALUE) }
  var cachedDark by remember { mutableStateOf(isDark) }
  var cachedW by remember { mutableStateOf(-1f) }
  var cachedH by remember { mutableStateOf(-1f) }
  var cachedGlowBrush by remember { mutableStateOf<Brush?>(null) }

  val shouldAnimate = mode != ParticleMode.OFF && !paused && inForeground && !reducedMotion
  LaunchedEffect(shouldAnimate, engine) {
    if (!shouldAnimate) return@LaunchedEffect
    var lastNs = 0L
    while (true) {
      withFrameNanos { nowNs ->
        if (lastNs != 0L) {
          val dtSec = (nowNs - lastNs) / 1_000_000_000f
          engine.step(dtSec)
          frameTick = nowNs
        }
        lastNs = nowNs
      }
    }
  }

  Canvas(
    modifier = modifier
      .fillMaxSize()
      .graphicsLayer(),
  ) {
    // Read tick inside draw scope so animation never triggers Compose recomposition
    @Suppress("UNUSED_VARIABLE")
    val tick = frameTick
    val rgbInt = accentRgbProvider()
    val accentColor = Color(rgbInt)
    val w = size.width
    val h = size.height

    // Subtle top ambient wash keyed to current card language/cover color (cached across frames)
    val glowBrush = if (
      cachedGlowBrush != null &&
      cachedAccentRgb == rgbInt &&
      cachedDark == isDark &&
      cachedW == w &&
      cachedH == h
    ) {
      cachedGlowBrush!!
    } else {
      val glowAlpha = if (isDark) 0.14f else 0.08f
      Brush.radialGradient(
        colors = listOf(accentColor.copy(alpha = glowAlpha), Color.Transparent),
        center = Offset(w * 0.5f, h * 0.14f),
        radius = maxOf(w, h) * 0.65f,
      ).also {
        cachedAccentRgb = rgbInt
        cachedDark = isDark
        cachedW = w
        cachedH = h
        cachedGlowBrush = it
      }
    }
    drawRect(brush = glowBrush)

    if (mode == ParticleMode.OFF) return@Canvas

    val maxAlpha = particleMaxAlpha(isDark = isDark, mode = mode)
    val linkDist = minOf(w, h) * (if (mode == ParticleMode.GEEK) 0.23f else 0.18f)
    val linkDistSq = linkDist * linkDist
    val n = engine.count

    // Draw subtle constellation connections first
    val strokePx = 0.8f * density
    for (i in 0 until n) {
      val xi = engine.x[i] * w
      val yi = engine.y[i] * h
      for (j in i + 1 until n) {
        val dx = engine.x[j] * w - xi
        val dy = engine.y[j] * h - yi
        val dSq = dx * dx + dy * dy
        if (dSq < linkDistSq) {
          val proximity = 1f - (sqrt(dSq) / linkDist)
          val lineAlpha = (maxAlpha * 0.52f * proximity).coerceIn(0f, maxAlpha)
          drawLine(
            color = accentColor.copy(alpha = lineAlpha),
            start = Offset(xi, yi),
            end = Offset(xi + dx, yi + dy),
            strokeWidth = strokePx,
          )
        }
      }
    }

    // Draw nodes
    val dotColor = accentColor.copy(alpha = maxAlpha)
    for (i in 0 until n) {
      drawCircle(
        color = dotColor,
        radius = engine.radiusDp[i] * density,
        center = Offset(engine.x[i] * w, engine.y[i] * h),
      )
    }
  }
}
