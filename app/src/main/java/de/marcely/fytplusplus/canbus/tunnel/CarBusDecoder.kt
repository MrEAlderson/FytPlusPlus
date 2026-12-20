package de.marcely.fytplusplus.canbus.tunnel

import de.marcely.fytplusplus.canbus.raise.DecodedField
import de.marcely.fytplusplus.canbus.raise.DecodedFrame
import de.marcely.fytplusplus.canbus.raise.hex
import java.util.Locale

/**
 * Reads the CAN frames of the car that the canbox sniffer passes on. The meanings come from the car logs
 * of 17-12 and 20-12-2026 (a Hyundai with a Raise canbox, canbus ID 983402) and the reference DBC
 * `hyundai_2015_mcan`; what is only a guess is marked as uncertain. Every ID not listed stays raw.
 */
object CarBusDecoder {

    private class Spec(val name: String, val decode: (IntArray) -> List<DecodedField>)

    /** The cluster's flow control answers to the head unit's texts, by ID, with the channel they belong to. */
    private val flowControl = mapOf(
        0x484 to "hands-free (phone number)", 0x48C to "navigation", 0x497 to "USB media", 0x4A7 to "DAB",
        0x4E9 to "FM / RDS", 0x4F7 to "track title", 0x4F9 to "caller name",
    )

    private val specs: Map<Int, Spec> = mapOf(
        0x01D to Spec("Cluster version and clock / date request") { d ->
            val version = d.word(0)
            listOf(
                DecodedField("Cluster version", if (version == 0) "0 (sent when the engine stops)" else "0x%04X".format(version)),
                DecodedField("Clock request", "${d.at(2) and 3}", certain = false),
                DecodedField("Date request", "${(d.at(2) shr 2) and 3}", certain = false),
            )
        },
        0x150 to Spec("Bus state (unclear)") { d ->
            listOf(DecodedField("Byte 4 bit 4", if (d.at(4) and 0x10 != 0) "1: normal" else "0: seen only in the last seconds before the bus sleeps", certain = false))
        },
        0x157 to Spec("Traffic sign recognition: speed limit") { d ->
            val limit = d.at(1)
            listOf(
                DecodedField(
                    "Speed limit",
                    when (limit) {
                        0 -> "no limit shown"
                        255 -> "invalid"
                        else -> "$limit km/h"
                    },
                ),
                DecodedField("Additional sign info", if ((d.at(0) shr 6) and 3 == 1) "shown" else if ((d.at(0) shr 6) and 3 == 3) "invalid" else "none"),
            )
        },
        0x158 to Spec("Gateway status") { d ->
            buildList {
                add(DecodedField("Inhibit flags", if (d.at(0) == 0xFF) "invalid (the bus is going to sleep)" else "0x%02X".format(d.at(0))))
                add(DecodedField("Byte 1 bit 6", if (d.at(1) and 0x40 != 0) "set (seen while reversing)" else "clear", certain = false))
            }
        },
        0x15D to Spec("Doors") { d ->
            val open = buildList {
                if (d.at(0) and 0x04 != 0) add("front left")
                if (d.at(0) and 0x01 != 0) add("front right")
                if (d.at(1) and 0x10 != 0) add("rear left")
                if (d.at(1) and 0x40 != 0) add("rear right")
                if (d.at(2) and 0x01 != 0) add("trunk")
            }
            listOf(DecodedField("Open", open.joinToString().ifEmpty { "none" }, certain = open.isEmpty() || open == listOf("front left")))
        },
        0x167 to Spec("Parking sensors") { d ->
            listOf(
                DecodedField("Front (left, centre, right)", d.zones(6)),
                DecodedField("Rear (left, centre, right)", d.zones(7)),
            )
        },
        0x169 to Spec("Engine state") { d ->
            DecodedField(
                "Engine",
                when ((d.at(0) shr 6) and 3) {
                    0 -> "off"
                    1 -> "running (alternator charging)"
                    else -> "invalid (the bus is going to sleep)"
                },
            ).let { listOf(it, DecodedField("Bytes 6-7", "%02X %02X".format(d.at(6), d.at(7)), certain = false)) }
        },
        0x16A to Spec("Body status (constant on this car)") { d ->
            listOf(DecodedField("Tail lamp value", "${d.at(0) and 3}", certain = false))
        },
        0x16B to Spec("Door lock state") { d ->
            listOf(DecodedField("Driver door", if (d.at(0) and 3 == 1) "unlocked" else "locked", certain = d.at(0) and 3 <= 1))
        },
        0x1DF to Spec("Cluster: illumination and driver door switch") { d ->
            listOf(
                DecodedField("Illumination level", "${d.at(6) shr 3}"),
                DecodedField("Driver door switch", if (d.at(5) and 3 == 1) "door open" else "closed"),
            )
        },
        0x44D to networkManagement("cluster", 0x4D),
        0x455 to networkManagement("gateway", 0x55),
        0x531 to Spec("Outside temperature") { d ->
            listOf(DecodedField("Temperature", if (d.at(0) == 0xFF) "invalid" else "%.1f °C".format(Locale.US, d.at(0) * 0.5 - 41)))
        },
        0x56E to Spec("Vehicle speed") { d ->
            buildList {
                add(DecodedField("Speed", if (d.at(0) == 0xFF) "invalid" else "${d.at(0)} km/h"))
                val odometer = (d.at(1) shl 16) or (d.at(2) shl 8) or d.at(3)
                if (odometer != 0) add(DecodedField("Odometer (bytes 1-3)", "$odometer", certain = false))
            }
        },
    )

    private fun networkManagement(node: String, address: Int) = Spec("Network management of the $node (node 0x%02X)".format(address)) { d ->
        val opcode = d.at(1)
        listOf(
            DecodedField("Next node", "0x%02X".format(d.at(0))),
            DecodedField("Command", when (opcode and 7) { 1 -> "alive"; 2 -> "ring"; 4 -> "limp home"; else -> "0x%02X".format(opcode and 7) }),
            DecodedField("Sleep", if (opcode and 0x10 != 0) "sleep indication: the bus goes to sleep" else if (opcode and 0x20 != 0) "sleep acknowledge" else "no"),
        )
    }

    private fun IntArray.at(i: Int) = getOrElse(i) { 0 }
    private fun IntArray.word(i: Int) = at(i) or (at(i + 1) shl 8)

    /** Left, centre and right level (0-3) of the three sensors packed in byte [i]. */
    private fun IntArray.zones(i: Int): String {
        val b = at(i)
        return "${b and 3}, ${(b shr 2) and 3}, ${(b shr 4) and 3}"
    }

    /** The name of a known frame ID, null if it is not known. */
    fun name(id: Int): String? = specs[id]?.name ?: flowControl[id]?.let { "Cluster flow control: $it" }

    fun decode(frame: CanboxProtocol.RawCanFrame): DecodedFrame {
        val id = if (frame.isExtended) "0x%08X".format(frame.id) else "0x%03X".format(frame.id)
        val data = DecodedField("Data", if (frame.isRemote) "remote frame, ${frame.data.size} bytes" else hex(frame.data))
        if (frame.isExtended) return DecodedFrame("Car bus $id", listOf(data, DecodedField("ID", "extended")), known = true)
        if (frame.isRemote || frame.data.size != 8) return DecodedFrame("Car bus $id", listOf(data), known = true)
        val spec = specs[frame.id]
        if (spec != null) return DecodedFrame("Car bus $id ${spec.name}", listOf(data) + spec.decode(frame.data), known = true)
        val channel = flowControl[frame.id]
        if (channel != null && frame.data[0] == 0x30) {
            val fields = listOf(
                data,
                DecodedField("Answer", "clear to send, block size ${frame.data[1]}, separation ${frame.data[2]} ms"),
                DecodedField("Meaning", "the cluster accepts the head unit's text for $channel", certain = frame.id != 0x4F7 && frame.id != 0x4F9),
            )
            return DecodedFrame("Car bus $id Cluster flow control", fields, known = true)
        }
        return DecodedFrame("Car bus $id", listOf(data), known = true)
    }
}
