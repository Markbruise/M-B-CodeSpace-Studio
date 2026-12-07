package com.markbruise.codespace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DevicePerformanceProfileTest {
    @Test
    fun devicesBelowRecommendedMemoryUseLightweightMode() {
        val profile = DevicePerformanceProfile(
            totalMemoryBytes = 1024L * 1024L * 1024L,
            availableMemoryBytes = 512L * 1024L * 1024L,
            isLowRamDevice = false,
        )

        assertFalse(profile.meetsRecommendedMemory)
        assertTrue(profile.useLightweightMode)
        assertEquals(DevicePerformanceProfile.LIGHT_PREVIEW_BYTES, profile.maximumPreviewBytes)
        assertEquals(DevicePerformanceProfile.LIGHT_PREVIEW_REQUESTS, profile.maximumPreviewRequests)
    }

    @Test
    fun devicesAtRecommendedMemoryUseStandardModeWhenMemoryIsAvailable() {
        val profile = DevicePerformanceProfile(
            totalMemoryBytes = DevicePerformanceProfile.RECOMMENDED_MEMORY_BYTES,
            availableMemoryBytes = 512L * 1024L * 1024L,
            isLowRamDevice = false,
        )

        assertTrue(profile.meetsRecommendedMemory)
        assertFalse(profile.useLightweightMode)
        assertEquals(DevicePerformanceProfile.STANDARD_PREVIEW_BYTES, profile.maximumPreviewBytes)
        assertEquals(DevicePerformanceProfile.STANDARD_PREVIEW_REQUESTS, profile.maximumPreviewRequests)
    }

    @Test
    fun lowAvailableMemoryTriggersLightweightModeEvenOnLargeDevices() {
        val profile = DevicePerformanceProfile(
            totalMemoryBytes = 8L * 1024L * 1024L * 1024L,
            availableMemoryBytes = DevicePerformanceProfile.LOW_AVAILABLE_MEMORY_BYTES - 1,
            isLowRamDevice = false,
        )

        assertTrue(profile.meetsRecommendedMemory)
        assertTrue(profile.useLightweightMode)
        assertEquals(DevicePerformanceProfile.LIGHT_PREVIEW_BYTES, profile.maximumPreviewBytes)
    }

    @Test
    fun androidLowRamClassificationTriggersLightweightMode() {
        val profile = DevicePerformanceProfile(
            totalMemoryBytes = 2L * 1024L * 1024L * 1024L,
            availableMemoryBytes = 512L * 1024L * 1024L,
            isLowRamDevice = true,
        )

        assertFalse(profile.meetsRecommendedMemory)
        assertTrue(profile.useLightweightMode)
    }
}
