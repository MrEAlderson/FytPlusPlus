package de.marcely.fytplusplus.canbus.raise

fun hex(v: Int) = "0x%02X".format(v)
fun hex(bytes: IntArray) = bytes.joinToString(" ") { "%02X".format(it) }

internal fun bits(v: Int) = Integer.toBinaryString(v).padStart(8, '0')
internal fun bit(v: Int, n: Int) = (v shr n) and 1
internal fun onOff(v: Int, n: Int) = if (bit(v, n) == 1) "on" else "off"
internal fun openClosed(v: Int, n: Int) = if (bit(v, n) == 1) "open" else "closed"

// ---- Value formats of car settings ----

internal fun on1(v: Int) = when (v) { 1 -> "on"; 0 -> "off"; else -> "raw $v" }
internal fun on2(v: Int) = when (v) { 2 -> "on"; 1 -> "off"; else -> "raw $v" }

/** "label (value)"; [fallback] for every value not in [map]. */
internal fun options(map: Map<Int, String>, fallback: String? = null): (Int) -> String = { v ->
    map[v]?.let { "$it ($v)" } ?: fallback?.let { "$it ($v)" } ?: "raw $v"
}

internal val plainNumber: (Int) -> String = { it.toString() }
