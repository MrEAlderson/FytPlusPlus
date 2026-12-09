package de.marcely.fytplusplus.canbus.raise

/**
 * Turns the chunks com.syu.ms delivers into the `[len, cmd, data...]` frames [RaiseHyundai] decodes.
 *
 * Some canboxes already arrive that way; those chunks are passed through. Others send the whole wire
 * frame `FD len cmd data... checksumHi checksumLo`, where `len` counts everything after `FD` and the
 * checksum is the 16-bit sum of `len`, `cmd` and the data. Such a frame may be split over several
 * chunks. It is joined, verified and stripped to `[len, cmd, data...]` here. A frame that fails
 * verification is returned unchanged, still starting with `FD`.
 *
 * Not thread safe.
 */
class FrameAssembler {
    private var buffer = IntArray(0)
    /** Set by the first `FD`; from then on every chunk belongs to the byte stream. */
    private var wireFramed = false

    fun reset() {
        buffer = IntArray(0)
        wireFramed = false
    }

    /** The frames that are complete after receiving [chunk]; may be none. */
    fun add(chunk: IntArray): List<IntArray> {
        if (!wireFramed) {
            if (chunk.firstOrNull() != HEADER) {
                // A single value is never a frame (ms answers a registration with [0]).
                return if (chunk.size >= 2) listOf(chunk) else emptyList()
            }
            wireFramed = true
        }
        buffer += chunk

        val frames = mutableListOf<IntArray>()
        while (true) {
            // Bytes in front of a header are leftovers of a frame that got lost.
            val start = buffer.indexOf(HEADER)
            buffer = if (start < 0) IntArray(0) else buffer.drop(start)
            if (buffer.size < 2) return frames

            val length = buffer[1]
            val plausible = length in MIN_LENGTH..MAX_LENGTH
            val total = length + 1
            if (plausible && buffer.size < total) return frames

            if (plausible && checksumMatches(total)) {
                frames += buffer.copyOfRange(1, total - 2)
                buffer = buffer.drop(total)
            } else {
                // Give up on this header and continue with the next one.
                var next = 1
                while (next < buffer.size && buffer[next] != HEADER) next++
                frames += buffer.copyOfRange(0, next)
                buffer = buffer.drop(next)
            }
        }
    }

    private fun checksumMatches(total: Int): Boolean {
        var sum = 0
        for (i in 1 until total - 2) sum += buffer[i]
        return sum == (buffer[total - 2] shl 8 or buffer[total - 1])
    }

    private fun IntArray.drop(n: Int) = copyOfRange(n, size)

    companion object {
        /** First byte of a wire frame. */
        const val HEADER = 0xFD
        /** len, cmd and the two checksum bytes. */
        private const val MIN_LENGTH = 4
        /** Keeps a corrupted length byte from swallowing many following frames. */
        private const val MAX_LENGTH = 64
    }
}
