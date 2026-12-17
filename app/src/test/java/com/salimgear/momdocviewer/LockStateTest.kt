package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.7.2 optional fingerprint lock: ask once on first run, default off, lock on launch/background. */
class LockStateTest {

    private val fresh = LockState()

    @Test
    fun firstRunAsksOnceAndDefaultOffNeverLocks() {
        assertFalse(fresh.prompted)
        val skipped = fresh.afterFirstPrompt(enable = false)
        assertTrue(skipped.prompted)
        assertFalse(skipped.enabled)
        assertFalse(skipped.needsAuth(deviceSecure = true))

        // Going to the background and coming back still does not lock when OFF.
        val back = skipped.afterBackground()
        assertFalse(back.needsAuth(deviceSecure = true))
        assertEquals(back, back.afterUnlocked())
    }

    @Test
    fun enabledLockAsksOnColdStartAndAfterBackground() {
        val enabled = fresh.afterFirstPrompt(enable = true)
        assertTrue(enabled.prompted)
        assertTrue(enabled.enabled)
        // Responding to the first-run question happens inside the app: the first open is not locked.
        assertFalse(enabled.needsAuth(deviceSecure = true))

        // Next cold start: session starts locked.
        val cold = enabled.copy(unlocked = false)
        assertTrue(cold.needsAuth(deviceSecure = true))

        // Unlocked in-app, then the whole app goes to background and returns.
        val unlocked = cold.afterUnlocked()
        assertFalse(unlocked.needsAuth(deviceSecure = true))
        val afterBg = unlocked.afterBackground()
        assertTrue(afterBg.needsAuth(deviceSecure = true))
        assertEquals(afterBg, afterBg.afterBackground())
    }

    @Test
    fun noDeviceLockMeansNoLockScreenTrap() {
        val cold = fresh.afterFirstPrompt(enable = true).copy(unlocked = false)
        assertTrue(cold.needsAuth(deviceSecure = true))
        assertFalse(cold.needsAuth(deviceSecure = false))
    }

    @Test
    fun toggleFromMainScreenTurnsOnAndOffAnytime() {
        val off = fresh.afterFirstPrompt(enable = false)
        val on = off.afterEnable()
        assertTrue(on.prompted)
        assertTrue(on.enabled)
        assertTrue(on.unlocked)

        val offAgain = on.afterDisable()
        assertFalse(offAgain.enabled)
        assertTrue(offAgain.prompted) // never asks the first-run question again
        assertFalse(offAgain.afterBackground().needsAuth(deviceSecure = true))
    }
}
