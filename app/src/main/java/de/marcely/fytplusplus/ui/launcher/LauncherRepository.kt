package de.marcely.fytplusplus.ui.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build

/**
 * Interface for querying installed launcher applications and default launcher state.
 */
interface LauncherRepository {
    fun getInstalledLaunchers(): List<LauncherApp>
    fun getDefaultLauncher(): LauncherApp?
}

/**
 * Production implementation using Android's [PackageManager].
 */
class PackageManagerLauncherRepository(
    private val context: Context
) : LauncherRepository {

    override fun getInstalledLaunchers(): List<LauncherApp> {
        val packageManager = context.packageManager
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
        }

        val resolveInfoList: List<ResolveInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentActivities(
                homeIntent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(homeIntent, PackageManager.MATCH_ALL)
        }

        val defaultResolveInfo: ResolveInfo? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.resolveActivity(
                homeIntent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        }

        val defaultPackageName = defaultResolveInfo?.activityInfo?.packageName
        val defaultActivityName = defaultResolveInfo?.activityInfo?.name

        return resolveInfoList.mapNotNull { resolveInfo ->
            val activityInfo = resolveInfo.activityInfo ?: return@mapNotNull null
            val pkgName = activityInfo.packageName
            val actName = activityInfo.name
            val label = resolveInfo.loadLabel(packageManager).toString().ifEmpty { pkgName }
            val icon = try {
                resolveInfo.loadIcon(packageManager)
            } catch (_: Exception) {
                null
            }

            val isSystemApp = (activityInfo.applicationInfo?.flags?.and(ApplicationInfo.FLAG_SYSTEM)) != 0
            val isDefault = (pkgName == defaultPackageName) && (defaultActivityName == null || actName == defaultActivityName)

            LauncherApp(
                label = label,
                packageName = pkgName,
                activityName = actName,
                isDefault = isDefault,
                icon = icon,
                isSystemApp = isSystemApp
            )
        }.distinctBy { it.packageName }
         .sortedBy { it.label.lowercase() }
    }

    override fun getDefaultLauncher(): LauncherApp? {
        return getInstalledLaunchers().firstOrNull { it.isDefault }
    }
}
