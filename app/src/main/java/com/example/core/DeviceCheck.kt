package com.example.core

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import kotlin.math.ceil

/** Whether this phone can run a model itself. The limits are estimates until tested on more phones. */
data class DeviceCheck(val ramGb: Int, val freeGb: Int, val is64Bit: Boolean) {
    enum class Fit { LARGE, SMALL, NONE }

    val fit: Fit
        get() = when {
            !is64Bit || ramGb < 6 -> Fit.NONE
            ramGb < 12 -> Fit.SMALL
            else -> Fit.LARGE
        }

    companion object {
        fun of(context: Context): DeviceCheck {
            val info = ActivityManager.MemoryInfo()
            (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
            return DeviceCheck(
                // totalMem excludes memory reserved by the kernel, so round up to the advertised size.
                ramGb = ceil(info.totalMem / 1_073_741_824.0).toInt(),
                freeGb = (context.filesDir.usableSpace / 1_000_000_000L).toInt(),
                is64Bit = Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()
            )
        }
    }
}
