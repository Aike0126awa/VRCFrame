package com.vrcframe.app.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

/**
 * OEM-aware battery & background keep-alive settings router.
 *
 * - ColorOS / Oplus devices (OPPO, OnePlus, realme with com.oplus.battery installed):
 *   Attempts ColorOS PowerUsageModelActivity first (safely catching SecurityException on
 *   ColorOS 17 where it requires system-only com.oplus.permission.safe.SETTINGS), then falls
 *   back directly to VRCFrame's App Info page (ACTION_APPLICATION_DETAILS_SETTINGS) where
 *   "耗电管理" is one tap away.
 * - All other brands: uses standard Android ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
 *   with fallback to ACTION_APPLICATION_DETAILS_SETTINGS.
 */
object BatterySettingsHelper {

    private const val OPLUS_BATTERY_PKG = "com.oplus.battery"
    private const val OPLUS_POWER_USAGE_ACTIVITY =
        "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity"

    fun isColorOsDevice(context: Context): Boolean {
        val brand = Build.BRAND.orEmpty().lowercase()
        val manufacturer = Build.MANUFACTURER.orEmpty().lowercase()
        val isOplusBrand = brand in setOf("oppo", "oneplus", "realme") ||
            manufacturer in setOf("oppo", "oneplus", "realme")
        if (!isOplusBrand) return false

        return runCatching {
            context.packageManager.getPackageInfo(OPLUS_BATTERY_PKG, 0)
            true
        }.getOrDefault(false)
    }

    fun openBatteryKeepAliveSettings(context: Context) {
        if (isColorOsDevice(context)) {
            val oplusIntent = Intent().apply {
                component = ComponentName(OPLUS_BATTERY_PKG, OPLUS_POWER_USAGE_ACTIVITY)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val openedOplus = runCatching { context.startActivity(oplusIntent) }.isSuccess
            if (openedOplus) return

            // ColorOS 17 guards PowerUsageModelActivity with com.oplus.permission.safe.SETTINGS;
            // open current App Details directly so the user can tap "耗电管理" in one step.
            openAppDetailsSettings(context)
            return
        }

        // Standard Android path for non-ColorOS devices
        val nativeBatteryIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val openedNative = runCatching { context.startActivity(nativeBatteryIntent) }.isSuccess
        if (!openedNative) {
            openAppDetailsSettings(context)
        }
    }

    private fun openAppDetailsSettings(context: Context) {
        val detailsIntent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(detailsIntent) }
    }
}
