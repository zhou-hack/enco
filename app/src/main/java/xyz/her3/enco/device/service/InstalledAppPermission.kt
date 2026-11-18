package xyz.her3.enco.device.service

import android.content.Context
import android.content.pm.PackageManager

internal const val INSTALLED_APP_PERMISSION = "com.android.permission.GET_INSTALLED_APPS"

internal fun Context.needsInstalledAppPermission(): Boolean {
    if (checkSelfPermission(INSTALLED_APP_PERMISSION) == PackageManager.PERMISSION_GRANTED) return false
    return try {
        packageManager.getPermissionInfo(INSTALLED_APP_PERMISSION, 0).packageName == "com.lbe.security.miui"
    } catch (_: PackageManager.NameNotFoundException) {
        // 原生 Android 通过清单里的 QUERY_ALL_PACKAGES 提供应用可见性。
        false
    }
}
