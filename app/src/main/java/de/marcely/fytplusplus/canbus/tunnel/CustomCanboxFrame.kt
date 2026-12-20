package de.marcely.fytplusplus.canbus.tunnel

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class CustomCanboxFrame(
    val id: String = UUID.randomUUID().toString(),
    val canId: Int = 0x115,
    val data: List<Int> = List(8) { 0 },
    val enabled: Boolean = false,
) {
    /** The firmware sends standard 11 bit IDs only. */
    val isValidId: Boolean get() = canId in 0..CanboxProtocol.CUSTOM_ID_MAX

    /** The bytes of the frame. */
    fun bytes(): ByteArray = ByteArray(8) { i -> data.getOrElse(i) { 0 }.toByte() }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("canId", canId)
        put("enabled", enabled)
        val arr = JSONArray()
        for (b in data) arr.put(b)
        put("data", arr)
    }

    companion object {
        fun fromJson(obj: JSONObject): CustomCanboxFrame? = try {
            val id = obj.optString("id", UUID.randomUUID().toString())
            val canId = obj.optInt("canId", 0x115)
            val enabled = obj.optBoolean("enabled", false)
            val arr = obj.optJSONArray("data") ?: JSONArray()
            val data = MutableList(8) { 0 }
            for (i in 0 until 8) {
                data[i] = arr.optInt(i, 0).coerceIn(0, 255)
            }
            CustomCanboxFrame(id, canId, data, enabled)
        } catch (_: Exception) {
            null
        }
    }
}
