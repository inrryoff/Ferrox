package com.ferrox.studio

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import java.util.Locale

data class DeviceHardwareInfo(
    val modelLabel: String,
    val androidLabel: String,
    val cpuCores: Int,
    val primaryAbi: String,
    val totalRamMb: Long,
    val availRamMb: Long,
    val totalStorageGb: Double,
    val freeStorageGb: Double
) {
    fun shortChipLabel(): String =
        "$modelLabel · ${String.format(Locale.US, "%.1f", totalRamMb / 1024.0)} GB RAM · ${String.format(Locale.US, "%.1f", freeStorageGb)} GB livres"

    fun promptBlock(): String = buildString {
        appendLine("Hardware do dispositivo do usuario:")
        appendLine("- Aparelho: $modelLabel")
        appendLine("- Sistema: $androidLabel")
        appendLine("- CPU: $cpuCores nucleos (ABI principal: $primaryAbi)")
        appendLine("- Memoria RAM: $availRamMb MB livres / $totalRamMb MB total")
        appendLine("- Armazenamento interno: ${String.format(Locale.US, "%.1f", freeStorageGb)} GB livres / ${String.format(Locale.US, "%.1f", totalStorageGb)} GB total")
    }
}

object DeviceSpecsHelper {
    fun collect(ctx: Context): DeviceHardwareInfo {
        val manu = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        val fullModel = if (model.lowercase().startsWith(manu.lowercase())) {
            model
        } else {
            "$manu $model".trim()
        }.ifBlank { "Android Device" }

        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)
        val totalRamMb = mi.totalMem / (1024L * 1024L)
        val availRamMb = mi.availMem / (1024L * 1024L)

        val stat = StatFs(ctx.filesDir.absolutePath)
        val totalGb = stat.totalBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
        val freeGb = stat.availableBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)

        return DeviceHardwareInfo(
            modelLabel = fullModel,
            androidLabel = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
            primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a",
            totalRamMb = totalRamMb,
            availRamMb = availRamMb,
            totalStorageGb = totalGb,
            freeStorageGb = freeGb
        )
    }
}
