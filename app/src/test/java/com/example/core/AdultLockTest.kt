package com.example.core

import androidx.test.core.app.ApplicationProvider
import com.example.core.AdultLock.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AdultLockTest {
  private var time = 1_000_000L
  private fun lock(preset: AdultLock.Preset? = null) = AdultLock(ApplicationProvider.getApplicationContext(), preset) { time }

  @Test
  fun `the first code counts and survives a restart`() {
    assertFalse(lock().isUnlocked)
    assertEquals(Result.TOO_SHORT, lock().unlock("123"))
    assertFalse(lock().hasCode)
    assertEquals(Result.UNLOCKED, lock().unlock("4711"))
    assertTrue(lock().isUnlocked)
    lock().lock()
    assertFalse(lock().isUnlocked)
    assertEquals(Result.WRONG, lock().unlock("1234"))
    assertFalse(lock().isUnlocked)
    assertEquals(Result.UNLOCKED, lock().unlock("4711"))
  }

  @Test
  fun `a preset code cannot be replaced`() {
    // "2468" with the salt "salt"
    val preset = AdultLock.Preset("c2FsdA==", "pKSwbdYNIJNCkh1cdWzu2q9OvHo=")
    assertTrue(lock(preset).hasCode)
    assertTrue(lock(preset).closesItself)
    assertEquals(Result.WRONG, lock(preset).unlock("1111"))
    assertFalse(lock(preset).isUnlocked)
    assertEquals(Result.UNLOCKED, lock(preset).unlock("2468"))
    assertTrue(lock(preset).isUnlocked)
  }

  @Test
  fun `letters work and capitals or spaces do not matter`() {
    assertEquals(Result.UNLOCKED, lock().unlock("7 oder Acht"))
    lock().lock()
    assertEquals(Result.WRONG, lock().unlock("78"))
    assertEquals(Result.UNLOCKED, lock().unlock("7oderacht"))
  }

  @Test
  fun `guessing is slowed down`() {
    lock().unlock("4711")
    lock().lock()
    repeat(5) { assertEquals(Result.WRONG, lock().unlock("0000")) }
    assertEquals(Result.WAIT, lock().unlock("4711"))
    time += 5 * 60_000L
    assertEquals(Result.UNLOCKED, lock().unlock("4711"))
  }

  @Test
  fun `the phone check chooses a fitting model`() {
    assertEquals(DeviceCheck.Fit.LARGE, DeviceCheck(12, 100, true).fit)
    assertEquals(DeviceCheck.Fit.SMALL, DeviceCheck(8, 100, true).fit)
    assertEquals(DeviceCheck.Fit.SMALL, DeviceCheck(6, 100, true).fit)
    assertEquals(DeviceCheck.Fit.NONE, DeviceCheck(4, 100, true).fit)
    assertEquals(DeviceCheck.Fit.NONE, DeviceCheck(8, 100, false).fit)
  }
}
