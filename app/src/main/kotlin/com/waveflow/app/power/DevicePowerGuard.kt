package com.waveflow.app.power

import android.content.Context
import android.os.Build
import android.os.PowerManager

/**
 * Battery & thermal guard so local LLM inference never overheats the phone
 * or drains battery when the user has Battery Saver on.
 */
object DevicePowerGuard {

    fun shouldSkipLocalLlm(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        if (pm.isPowerSaveMode) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val thermal = pm.currentThermalStatus
            if (thermal >= PowerManager.THERMAL_STATUS_MODERATE) return true
        }
        return false
    }

    fun constraintReason(context: Context): String? {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return null
        if (pm.isPowerSaveMode) return "Battery Saver active — using fast rules"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
        ) {
            return "Phone warm — using fast rules"
        }
        return null
    }
}
