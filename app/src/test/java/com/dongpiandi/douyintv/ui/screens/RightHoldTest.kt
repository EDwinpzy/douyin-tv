package com.dongpiandi.douyintv.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RightHoldTest {
    @Test
    fun tapReleasesAsSeek() {
        val hold = RightHold()

        assertTrue(hold.press())
        val release = hold.release()

        assertTrue(release.tap)
        assertFalse(release.wasFastForwarding)
        assertFalse(hold.pressed)
        assertFalse(hold.fastForwarding)
        assertEquals(1.5f, hold.speed(1.5f), 0f)
    }

    @Test
    fun holdFastForwardsUntilRelease() {
        val hold = RightHold()

        hold.press()
        assertTrue(hold.fire())
        assertTrue(hold.fastForwarding)
        assertEquals(RightHold.SPEED, hold.speed(1f), 0f)

        val release = hold.release()

        assertFalse(release.tap)
        assertTrue(release.wasFastForwarding)
        assertFalse(hold.fastForwarding)
        assertEquals(1f, hold.speed(1f), 0f)
    }

    @Test
    fun timerAfterReleaseDoesNothing() {
        val hold = RightHold()

        hold.press()
        hold.release()

        assertFalse(hold.fire())
        assertFalse(hold.fastForwarding)
    }

    @Test
    fun timerFiresOnlyOnce() {
        val hold = RightHold()

        hold.press()

        assertTrue(hold.fire())
        assertFalse(hold.fire())
        assertTrue(hold.fastForwarding)
    }

    @Test
    fun repeatedPressKeepsActiveHold() {
        val hold = RightHold()

        assertTrue(hold.press())
        assertTrue(hold.fire())
        assertFalse(hold.press())

        assertTrue(hold.fastForwarding)
        assertTrue(hold.release().wasFastForwarding)
    }

    @Test
    fun repeatedPressDoesNotRestartPendingHold() {
        val hold = RightHold()

        assertTrue(hold.press())
        assertFalse(hold.press())
        assertTrue(hold.fire())
    }

    @Test
    fun holdSurvivesNextVideoUntilRelease() {
        val hold = RightHold()

        hold.press()
        hold.fire()

        assertEquals(RightHold.SPEED, hold.speed(1f), 0f)
        assertEquals(RightHold.SPEED, hold.speed(1f), 0f)
        assertTrue(hold.fastForwarding)

        assertFalse(hold.release().tap)
        assertEquals(1f, hold.speed(1f), 0f)
    }

    @Test
    fun cancelDropsGestureAndReportsRestore() {
        val hold = RightHold()

        hold.press()
        hold.fire()

        assertTrue(hold.cancel())
        assertFalse(hold.pressed)
        assertFalse(hold.fastForwarding)
        assertFalse(hold.release().tap)
        assertEquals(1f, hold.speed(1f), 0f)
    }

    @Test
    fun pendingPressDoesNotFastForward() {
        val hold = RightHold()

        hold.press()

        assertFalse(hold.fastForwarding)
        assertEquals(1f, hold.speed(1f), 0f)
    }
}
