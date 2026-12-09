package de.marcely.fytplusplus.canbus.raise

/**
 * Collects the fields of one frame while a decoder reads its data bytes. Every byte that no decoder
 * read ends up as an "unknown" field, so nothing in the frame gets lost.
 */
class FrameBuilder internal constructor(frame: IntArray) {
    /** First byte of the frame: length of the Raise frame on the wire (data + 4). */
    val length: Int = frame[0]
    private val data: IntArray = frame.copyOfRange(2, frame.size)
    private val used = BooleanArray(data.size)
    private val fields = mutableListOf<DecodedField>()

    val size get() = data.size
    fun has(i: Int) = i < data.size

    /** Reads data byte [i] and marks it as understood; null when the frame is too short. */
    fun byte(i: Int): Int? {
        if (!has(i)) return null
        used[i] = true
        return data[i]
    }

    /** 16-bit big endian value at [i]. */
    fun word(i: Int): Int? = if (has(i + 1)) (byte(i)!! shl 8) or byte(i + 1)!! else null

    /** 16-bit little endian value at [i]. */
    fun le(i: Int): Int? = if (has(i + 1)) byte(i)!! or (byte(i + 1)!! shl 8) else null

    fun field(name: String, value: String, certain: Boolean = true) {
        fields += DecodedField(name, value, certain)
    }

    internal fun build(title: String, known: Boolean, expectedDataLength: Int?): DecodedFrame {
        for (i in data.indices) {
            if (!used[i]) {
                val beyond = expectedDataLength != null && i >= expectedDataLength
                field(
                    if (beyond) "d$i (beyond length byte)" else "d$i (unknown)",
                    "${hex(data[i])} = ${data[i]} = ${bits(data[i])}",
                    certain = false,
                )
            }
        }
        return DecodedFrame(title, fields.toList(), known)
    }
}
