package com.deadshot.ai.core.audio

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import android.provider.Settings
import com.deadshot.ai.core.device.DeviceOwnerCommand

/**
 * Only predeclared, non-destructive system surfaces may be launched from voice.
 * No model-provided package name, URL, dial string or arbitrary Intent is accepted.
 */
internal object DeviceSafeAppLauncher {
    fun launch(context: Context, command: DeviceOwnerCommand): Boolean {
        val intent = when (command) {
            DeviceOwnerCommand.OPEN_SETTINGS -> Intent(Settings.ACTION_SETTINGS)
            DeviceOwnerCommand.OPEN_CAMERA -> Intent(MediaStore.ACTION_IMAGE_CAPTURE)
            DeviceOwnerCommand.OPEN_PHONE -> Intent(Intent.ACTION_DIAL)
            DeviceOwnerCommand.OPEN_GALLERY -> Intent(
                Intent.ACTION_PICK,
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            ).apply { type = "image/*" }
            DeviceOwnerCommand.OPEN_FILES -> Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            else -> return false
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}
