package de.marcely.fytplusplus.ui.autostart

import org.json.JSONArray
import org.json.JSONObject

/**
 * Single source of truth for the persisted auto-start list format (JSON in SharedPreferences).
 * Used by both the UI ([AutoStartViewModel]) and the boot/ACC receiver ([AutoStartReceiver]),
 * so they can never disagree about the format.
 */
object AutoStartStore {

    fun parse(jsonStr: String): List<AutoStartItem> {
        val list = mutableListOf<AutoStartItem>()
        try {
            val jsonArray = JSONArray(jsonStr)
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                val id = obj.optString("id", "")
                val typeStr = obj.optString("type", "APP")
                val type = try { AutoStartType.valueOf(typeStr) } catch (_: Exception) { AutoStartType.APP }
                val packageName = obj.optString("packageName", "")
                val className = obj.optString("className", "").takeIf { it.isNotEmpty() }
                val appName = obj.optString("appName", packageName)
                val componentName = obj.optString("componentName", packageName)
                val requireWifi = obj.optBoolean("requireWifi", false)

                if (packageName.isNotEmpty()) {
                    list.add(AutoStartItem(id, type, packageName, className, appName, componentName, requireWifi))
                }
            }
        } catch (_: Exception) {}
        return list
    }

    /** Returns null if serialization failed (the caller keeps the previous value). */
    fun serialize(items: List<AutoStartItem>): String? {
        return try {
            val jsonArray = JSONArray()
            for (item in items) {
                val obj = JSONObject().apply {
                    put("id", item.id)
                    put("type", item.type.name)
                    put("packageName", item.packageName)
                    put("className", item.className ?: "")
                    put("appName", item.appName)
                    put("componentName", item.componentName)
                    put("requireWifi", item.requireWifi)
                }
                jsonArray.put(obj)
            }
            jsonArray.toString()
        } catch (_: Throwable) {
            null
        }
    }
}
