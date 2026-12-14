package de.marcely.fytplusplus.canbus.tunnel

/**
 * Turns plans into tunnel commands, sending only what the box doesn't have yet. The box repeats
 * frames by itself; texts and events go out once. Not thread safe.
 */
class CanboxSender {
    /** The claimed slots; null data means the box has to be told again. */
    private val frames = HashMap<Int, ByteArray?>()
    /** The texts on the cluster; null data means it has to be sent again. */
    private val texts = HashMap<Int, ByteArray?>()
    private val eventsSent = HashMap<Int, Int>()

    /** The box forgot everything, or may have: send every frame again. Texts stay on the cluster. */
    fun forgetFrames() {
        for (slot in frames.keys) frames[slot] = null
    }

    /** The cluster may have been off, or a test wants these slots again: send them anew. */
    fun resend(slots: Collection<Int> = frames.keys + texts.keys + eventsSent.keys) {
        for (slot in slots) {
            if (slot in frames) frames[slot] = null
            if (slot in texts) texts[slot] = null
            eventsSent.remove(slot)
        }
    }

    /** The slots the box was told to send. */
    val claimedSlots: Set<Int> get() = frames.keys.toSet()

    /** A new connection: nothing is known about the box. */
    fun reset() {
        frames.clear()
        texts.clear()
        eventsSent.clear()
    }

    fun update(plan: CanboxPlan): List<CanboxProtocol.Command> {
        val commands = mutableListOf<CanboxProtocol.Command>()

        for (slot in frames.keys.toList()) {
            if (slot !in plan.frames) {
                commands += CanboxProtocol.release(slot)
                frames.remove(slot)
            }
        }
        for ((slot, data) in plan.frames) {
            val previous = frames[slot]
            if (previous.contentEquals(data)) continue
            // A change of station or source is announced by one frame with the pulse bit; the next
            // update sends the frame without it.
            val isPulse = previous != null && slot == AUDIO_SLOT && !previous.isSameButPulse(data)
            val sent = if (isPulse) data.copyOf().also { it[1] = (it[1].toInt() or CanboxFrames.PULSE).toByte() } else data
            commands += CanboxProtocol.frame(slot, sent)
            frames[slot] = sent
        }

        for (slot in texts.keys.toList()) {
            // Switched off: take the text off the cluster.
            if (slot !in plan.texts) {
                val clear = CanboxFrames.text("", slot == DESTINATION_SLOT)
                if (!clear.contentEquals(texts[slot])) commands += CanboxProtocol.text(slot, clear)
                texts.remove(slot)
            }
        }
        for ((slot, data) in plan.texts) {
            if (texts[slot].contentEquals(data)) continue
            commands += CanboxProtocol.text(slot, data)
            texts[slot] = data
        }

        eventsSent.keys.retainAll(plan.events.keys)
        for ((slot, data) in plan.events) {
            val count = eventsSent[slot] ?: 0
            if (count >= EVENT_REPEATS) continue
            commands += CanboxProtocol.frame(slot, data)
            eventsSent[slot] = count + 1
        }
        return commands
    }

    private fun ByteArray.isSameButPulse(other: ByteArray): Boolean {
        val mask = CanboxFrames.PULSE.inv()
        return size == other.size && indices.all {
            if (it == 1) (this[it].toInt() and mask) == (other[it].toInt() and mask) else this[it] == other[it]
        }
    }

    private companion object {
        const val EVENT_REPEATS = 3
        val AUDIO_SLOT = CanboxProtocol.slot(0x122)
        val DESTINATION_SLOT = CanboxProtocol.slot(0x49B)
    }
}
