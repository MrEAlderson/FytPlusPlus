package de.marcely.fytplusplus.ui.autostart

import android.graphics.drawable.Drawable
import java.util.UUID

enum class AutoStartType {
    APP, ACTIVITY, SERVICE
}

data class AutoStartItem(
    val id: String = UUID.randomUUID().toString(),
    val type: AutoStartType,
    val packageName: String,
    val className: String? = null,
    val appName: String,
    val componentName: String,
    val requireWifi: Boolean = false
)

data class InstalledAppInfo(
    val packageName: String,
    val appName: String,
    val icon: Drawable?,
    val isSystemApp: Boolean = false
)

data class ComponentInfo(
    val packageName: String,
    val className: String,
    val name: String,
    val type: AutoStartType
)
