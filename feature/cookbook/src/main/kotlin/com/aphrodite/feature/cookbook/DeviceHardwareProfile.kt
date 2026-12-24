package com.aphrodite.feature.cookbook

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import com.aphrodite.inference.llama.LlamaInspector

/** Device hardware snapshot used to score whether a local GGUF model fits in RAM. */
data class DeviceHardwareProfile(
    val totalRamBytes: Long = 0L,
    val availableRamBytes: Long = 0L,
    val freeStorageBytes: Long = 0L,
    val cpuCores: Int = 2,
    val primaryAbi: String = "unknown",
    val nativeEngineReady: Boolean = false,
) {
    /** Recommended maximum model size (roughly 55% of total RAM to leave room for Android + KV cache). */
    val recommendedMaxModelBytes: Long
        get() = (totalRamBytes * 0.55).toLong()

    /** Rates how comfortably a GGUF file of [sizeBytes] will run on this device. */
    fun fitFor(sizeBytes: Long): ModelFit {
        if (sizeBytes <= 0L || totalRamBytes <= 0L) return ModelFit.Unknown
        val estimatedFootprint = (sizeBytes * 1.25).toLong()
        return when {
            estimatedFootprint <= (totalRamBytes * 0.45).toLong() -> ModelFit.Comfortable
            estimatedFootprint <= (totalRamBytes * 0.65).toLong() -> ModelFit.Tight
            else -> ModelFit.TooLarge
        }
    }

    companion object {
        fun detect(context: Context): DeviceHardwareProfile {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(memInfo)

            val freeStorage = runCatching {
                StatFs(context.filesDir.absolutePath).availableBytes
            }.getOrDefault(0L)

            return DeviceHardwareProfile(
                totalRamBytes = memInfo.totalMem,
                availableRamBytes = memInfo.availMem,
                freeStorageBytes = freeStorage,
                cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
                primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
                nativeEngineReady = LlamaInspector.isAvailable,
            )
        }
    }
}

enum class ModelFit(val label: String) {
    Comfortable("Fits comfortably"),
    Tight("Tight RAM fit"),
    TooLarge("Likely too large for RAM"),
    Unknown("Unknown"),
}
