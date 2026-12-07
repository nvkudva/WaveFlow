package com.waveflow.app.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.waveflow.app.field.WaveFlowAccessibilityService
import com.waveflow.app.overlay.FloatingPillService

data class PermissionStatus(
    val hasMicrophone: Boolean = false,
    val hasOverlay: Boolean = false,
    val hasAccessibility: Boolean = false,
    val hasNotifications: Boolean = true,
) {
    val allCoreGranted: Boolean
        get() = hasMicrophone && hasOverlay && hasAccessibility
}

object PermissionChecker {

    fun check(context: Context): PermissionStatus {
        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val hasOverlay = Settings.canDrawOverlays(context)
        val hasA11y = WaveFlowAccessibilityService.isConnected || isAccessibilityEnabledInSettings(context)
        val hasNotif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        return PermissionStatus(
            hasMicrophone = hasMic,
            hasOverlay = hasOverlay,
            hasAccessibility = hasA11y,
            hasNotifications = hasNotif,
        )
    }

    fun isAccessibilityEnabledInSettings(context: Context): Boolean {
        val cn = ComponentName(context, WaveFlowAccessibilityService::class.java)
        val full = cn.flattenToString()
        val short = cn.flattenToShortString()
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ).orEmpty()
        return enabled.split(':').any {
            it.equals(full, ignoreCase = true) || it.equals(short, ignoreCase = true)
        }
    }

    fun openOverlaySettings(context: Context) {
        FloatingPillService.suppressForSettings(context)
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun openAccessibilitySettings(context: Context) {
        FloatingPillService.suppressForSettings(context)
        val component = ComponentName(context, WaveFlowAccessibilityService::class.java).flattenToString()
        val args = Bundle().apply {
            putString(":settings:fragment_args_key", component)
        }
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .putExtra(":settings:fragment_args_key", component)
            .putExtra(":settings:show_fragment_args", args)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun openAppInfoSettings(context: Context) {
        FloatingPillService.suppressForSettings(context)
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
