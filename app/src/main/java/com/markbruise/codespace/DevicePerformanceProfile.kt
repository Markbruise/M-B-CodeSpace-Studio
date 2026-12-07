package com.markbruise.codespace

import android.app.ActivityManager
import android.content.Context
import android.os.Build

/**
 * Lightweight memory classification for choosing conservative editor and preview limits.
 * The 1.5 GiB threshold is a product recommendation, not a hard installation gate.
 */
data class DevicePerformanceProfile(
    val totalMemoryBytes: Long,
    val availableMemoryBytes: Long,
    val isLowRamDevice: Boolean,
) {
    val meetsRecommendedMemory: Boolean
        get() = totalMemoryBytes >= RECOMMENDED_MEMORY_BYTES && !isLowRamDevice

    val useLightweightMode: Boolean
        get() = !meetsRecommendedMemory || availableMemoryBytes < LOW_AVAILABLE_MEMORY_BYTES

    val maximumPreviewBytes: Long
        get() = if (useLightweightMode) LIGHT_PREVIEW_BYTES else STANDARD_PREVIEW_BYTES

    val maximumPreviewRequests: Int
        get() = if (useLightweightMode) LIGHT_PREVIEW_REQUESTS else STANDARD_PREVIEW_REQUESTS

    companion object {
        const val RECOMMENDED_MEMORY_BYTES = 1536L * 1024L * 1024L
        const val LOW_AVAILABLE_MEMORY_BYTES = 256L * 1024L * 1024L
        const val LIGHT_PREVIEW_BYTES = 4L * 1024L * 1024L
        const val STANDARD_PREVIEW_BYTES = 16L * 1024L * 1024L
        const val LIGHT_PREVIEW_REQUESTS = 64
        const val STANDARD_PREVIEW_REQUESTS = 256

        fun detect(context: Context): DevicePerformanceProfile {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memory = ActivityManager.MemoryInfo()
            manager.getMemoryInfo(memory)
            val lowRam = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                manager.isLowRamDevice
            } else {
                false
            }
            return DevicePerformanceProfile(
                totalMemoryBytes = memory.totalMem,
                availableMemoryBytes = memory.availMem,
                isLowRamDevice = lowRam,
            )
        }
    }
}
