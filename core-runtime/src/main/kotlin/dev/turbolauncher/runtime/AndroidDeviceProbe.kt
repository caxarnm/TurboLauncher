package dev.turbolauncher.runtime

import android.app.ActivityManager
import android.content.Context
import android.os.Build

/** Единственный класс модуля, который обращается к Android. */
object AndroidDeviceProbe {
    fun read(context: Context): DeviceState {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        val metrics = context.resources.displayMetrics
        return DeviceState(
            // SOC_MODEL появился в Android 12; раньше чип можно узнать только по имени платы.
            socModel = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else Build.HARDWARE,
            totalRamMb = (memory.totalMem / BYTES_IN_MB).toInt(),
            availableRamMb = (memory.availMem / BYTES_IN_MB).toInt(),
            lowMemoryThresholdMb = (memory.threshold / BYTES_IN_MB).toInt(),
            screenWidthPx = metrics.widthPixels,
            screenHeightPx = metrics.heightPixels,
        )
    }

    private const val BYTES_IN_MB = 1_048_576L
}
