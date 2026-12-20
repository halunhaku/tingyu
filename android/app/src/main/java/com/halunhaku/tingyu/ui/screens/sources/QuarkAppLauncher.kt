package com.halunhaku.tingyu.ui.screens.sources

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build

/**
 * Quark app package names and the helpers used by the one-tap in-app login
 * flow. Kept separate from the composables so the package preference order
 * can be unit tested without Android framework classes.
 */
object QuarkAppPackages {
    const val CLOUD_DRIVE = "com.quark.clouddrive"
    const val BROWSER = "com.quark.browser"

    /** Preference order: the Netdisk app first, then the Quark browser. */
    val CANDIDATES: List<String> = listOf(CLOUD_DRIVE, BROWSER)

    /** Picks the highest-priority candidate that is installed, if any. */
    fun preferred(installedPackages: Collection<String>): String? =
        CANDIDATES.firstOrNull { it in installedPackages }
}

/**
 * Returns the installed Quark package to open for confirmation, or null when
 * neither app is present. Requires the `<queries>` entries in AndroidManifest
 * for package visibility on Android 11+.
 */
fun findInstalledQuarkPackage(context: Context): String? {
    val packageManager = context.packageManager
    val installed = QuarkAppPackages.CANDIDATES.filter { packageName ->
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo(packageName, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }
    return QuarkAppPackages.preferred(installed)
}

/**
 * Opens Quark's in-app login confirmation page by handing the QR login
 * content directly to the Quark package. The explicit package avoids Chrome
 * or other `quark://` handlers hijacking the link.
 */
fun openQuarkAppLogin(context: Context, qrContent: String, packageName: String): Boolean {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(qrContent)).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        setPackage(packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return try {
        context.startActivity(intent)
        true
    } catch (_: Exception) {
        false
    }
}
