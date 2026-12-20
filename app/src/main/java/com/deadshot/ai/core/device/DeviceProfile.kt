package com.deadshot.ai.core.device

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs

data class DeviceProfile(
    val manufacturer: String,
    val model: String,
    val androidRelease: String,
    val apiLevel: Int,
    val supportedAbis: List<String>,
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val totalDataBytes: Long,
    val availableDataBytes: Long,
    val isLowRamDevice: Boolean
)

object DeviceProfileReader {
    fun read(context: Context): DeviceProfile {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        val stat = StatFs(Environment.getDataDirectory().path)
        return DeviceProfile(
            Build.MANUFACTURER.orEmpty(), Build.MODEL.orEmpty(), Build.VERSION.RELEASE.orEmpty(),
            Build.VERSION.SDK_INT, Build.SUPPORTED_ABIS.toList(), memory.totalMem, memory.availMem,
            stat.totalBytes, stat.availableBytes, manager.isLowRamDevice
        )
    }
}
