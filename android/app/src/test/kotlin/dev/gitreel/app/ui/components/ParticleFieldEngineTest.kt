package dev.gitreel.app.ui.components

import dev.gitreel.app.data.model.ParticleMode
import dev.gitreel.app.data.model.packRgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParticleFieldEngineTest {

  @Test
  fun particleField_keepsAllCoordinatesInUnitBoundsOver1000Steps() {
    val engine = ParticleFieldEngine(count = 36, seed = 42L)
    assertEquals(36, engine.count)
    repeat(1000) {
      engine.step(0.016f)
    }
    for (i in 0 until engine.count) {
      val x = engine.x[i]
      val y = engine.y[i]
      assertFalse("x[$i] is NaN", x.isNaN())
      assertFalse("y[$i] is NaN", y.isNaN())
      assertTrue("x[$i]=$x out of [0,1]", x in 0f..1f)
      assertTrue("y[$i]=$y out of [0,1]", y in 0f..1f)
    }
  }

  @Test
  fun opacityCap_respectsContrastGuardrailsForDarkAndLightModes() {
    assertEquals(0f, particleMaxAlpha(isDark = true, mode = ParticleMode.OFF), 0.0001f)
    assertTrue(particleMaxAlpha(isDark = true, mode = ParticleMode.SUBTLE) <= 0.14f)
    assertTrue(particleMaxAlpha(isDark = true, mode = ParticleMode.GEEK) <= 0.18f)
    assertTrue(particleMaxAlpha(isDark = false, mode = ParticleMode.SUBTLE) <= 0.09f)
    assertTrue(particleMaxAlpha(isDark = false, mode = ParticleMode.GEEK) <= 0.12f)
  }

  @Test
  fun accentColorLerp_hitsExactEndpointsAndMidpoint() {
    val a = packRgb(20, 100, 200)
    val b = packRgb(220, 200, 40)
    assertEquals(a, lerpAccentRgb(a, b, 0f))
    assertEquals(b, lerpAccentRgb(a, b, 1f))
    assertEquals(packRgb(120, 150, 120), lerpAccentRgb(a, b, 0.5f))
  }
}
