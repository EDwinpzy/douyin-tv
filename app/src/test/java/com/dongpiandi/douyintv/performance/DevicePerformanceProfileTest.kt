package com.dongpiandi.douyintv.performance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DevicePerformanceProfileTest {
    @Test
    fun constrainedProjectorGetsLowTierIntervals() {
        val profile = DevicePerformanceProfile.forDevice(
            isLowRamDevice = false,
            memoryClassMb = 192,
            totalMemoryBytes = 2L * 1024L * 1024L * 1024L,
            supports64Bit = false,
        )

        assertTrue(profile.lowTier)
        assertEquals(66L, profile.danmakuFrameIntervalMs)
        assertEquals(5_000L, profile.playbackProgressIntervalMs)
        assertEquals(2, profile.preloadForwardCount)
        assertEquals(15_000, profile.minBufferMs)
        assertEquals(30_000, profile.maxBufferMs)
        assertTrue(profile.targetBufferBytes > 0)
        assertTrue(profile.imageMemoryCachePercent < 0.2)
    }

    @Test
    fun modernTvKeepsStandardQuality() {
        val profile = DevicePerformanceProfile.forDevice(
            isLowRamDevice = false,
            memoryClassMb = 512,
            totalMemoryBytes = 6L * 1024L * 1024L * 1024L,
            supports64Bit = true,
        )

        assertFalse(profile.lowTier)
        assertEquals(33L, profile.danmakuFrameIntervalMs)
        assertEquals(3_000L, profile.playbackProgressIntervalMs)
        assertEquals(4, profile.preloadForwardCount)
        assertEquals(20_000, profile.minBufferMs)
        assertEquals(50_000, profile.maxBufferMs)
        assertEquals(-1, profile.targetBufferBytes)
    }
    @Test
    fun lowRamFlagAloneSelectsLowTier() {
        val profile = DevicePerformanceProfile.forDevice(
            isLowRamDevice = true,
            memoryClassMb = 512,
            totalMemoryBytes = 6L * 1024L * 1024L * 1024L,
            supports64Bit = true,
        )

        assertTrue(profile.lowTier)
    }

    @Test
    fun unknownTotalMemoryDoesNotSelectLowTier() {
        val profile = DevicePerformanceProfile.forDevice(
            isLowRamDevice = false,
            memoryClassMb = 512,
            totalMemoryBytes = 0L,
            supports64Bit = true,
        )

        assertFalse(profile.lowTier)
    }

    @Test
    fun thirtyTwoBitDeviceSelectsLowTier() {
        val profile = DevicePerformanceProfile.forDevice(
            isLowRamDevice = false,
            memoryClassMb = 512,
            totalMemoryBytes = 6L * 1024L * 1024L * 1024L,
            supports64Bit = false,
        )

        assertTrue(profile.lowTier)
    }
}
