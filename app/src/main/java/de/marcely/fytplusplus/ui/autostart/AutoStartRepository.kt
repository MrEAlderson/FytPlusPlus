package de.marcely.fytplusplus.ui.autostart

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build

interface AutoStartRepository {
    fun getInstalledApps(): List<InstalledAppInfo>
    fun getComponentsForPackage(packageName: String, type: AutoStartType): List<ComponentInfo>
}

class PackageManagerAutoStartRepository(
    private val context: Context
) : AutoStartRepository {

    override fun getInstalledApps(): List<InstalledAppInfo> {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
        }

        val allApps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(0)
        }

        val map = mutableMapOf<String, InstalledAppInfo>()

        for (info in resolveInfos) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (!map.containsKey(pkg)) {
                val appInfo = info.activityInfo?.applicationInfo
                val label = try {
                    appInfo?.let { pm.getApplicationLabel(it).toString() } ?: info.loadLabel(pm).toString()
                } catch (_: Exception) {
                    pkg
                }
                val isSystemApp = appInfo?.let {
                    (it.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
                } ?: false
                // Icons are loaded lazily per visible row (rememberAppIconBitmap), not for every installed app.
                map[pkg] = InstalledAppInfo(pkg, label.ifEmpty { pkg }, null, isSystemApp)
            }
        }

        for (appInfo in allApps) {
            val pkg = appInfo.packageName ?: continue
            if (!map.containsKey(pkg)) {
                val label = try {
                    pm.getApplicationLabel(appInfo).toString()
                } catch (_: Exception) {
                    pkg
                }
                val isSystemApp = (appInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
                // Icons are loaded lazily per visible row (rememberAppIconBitmap), not for every installed app.
                map[pkg] = InstalledAppInfo(pkg, label.ifEmpty { pkg }, null, isSystemApp)
            }
        }

        return map.values.sortedBy { it.appName.lowercase() }
    }

    override fun getComponentsForPackage(packageName: String, type: AutoStartType): List<ComponentInfo> {
        val pm = context.packageManager
        val list = mutableListOf<ComponentInfo>()
        try {
            val flags = when (type) {
                AutoStartType.ACTIVITY -> PackageManager.GET_ACTIVITIES
                AutoStartType.SERVICE -> PackageManager.GET_SERVICES
                AutoStartType.APP -> 0
            }
            if (flags == 0) return emptyList()

            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, flags)
            }

            if (type == AutoStartType.ACTIVITY) {
                pkgInfo.activities?.forEach { act ->
                    val cls = act.name ?: return@forEach
                    val simpleName = cls.substringAfterLast('.')
                    list.add(ComponentInfo(packageName, cls, simpleName, AutoStartType.ACTIVITY))
                }
            } else if (type == AutoStartType.SERVICE) {
                pkgInfo.services?.forEach { srv ->
                    val cls = srv.name ?: return@forEach
                    val simpleName = cls.substringAfterLast('.')
                    list.add(ComponentInfo(packageName, cls, simpleName, AutoStartType.SERVICE))
                }
            }
        } catch (_: Exception) {}

        return list.sortedBy { it.name.lowercase() }
    }
}
