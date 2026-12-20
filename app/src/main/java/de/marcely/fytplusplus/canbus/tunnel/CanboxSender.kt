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
    /** The custom slots in use, with the ID and data they were given; null data means the box has to be told again. */
    private val customs = HashMap<Int, Pair<Int, ByteArray?>>()

    /** What the latest [update] gave to the box, for the canbox logger. */
    val sent = mutableListOf<CanboxActivity.Item>()

    /** The box forgot everything, or may have: send every frame again. Texts stay on the cluster. */
    fun forgetFrames() {
        for (slot in frames.keys) frames[slot] = null
        for (slot in customs.keys.toList()) customs[slot] = customs.getValue(slot).first to null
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
        customs.clear()
    }

    fun update(plan: CanboxPlan): List<CanboxProtocol.Command> {
        val commands = mutableListOf<CanboxProtocol.Command>()
        sent.clear()

        for (slot in customs.keys.toList()) {
            if (slot !in plan.custom.indices) {
                commands += CanboxProtocol.releaseCustom(slot)
                customs.getValue(slot).first.let { sent += CanboxActivity.Item(CanboxActivity.Kind.RELEASE, it) }
                customs.remove(slot)
            }
        }
        plan.custom.forEachIndexed { slot, custom ->
            val previous = customs[slot]
            if (previous != null && previous.first == custom.canId && previous.second.contentEquals(custom.data)) return@forEachIndexed
            commands += CanboxProtocol.customFrame(slot, custom.canId, custom.data)
            sent += CanboxActivity.Item(CanboxActivity.Kind.FRAME, custom.canId, custom.data.copyOf())
            customs[slot] = custom.canId to custom.data
        }

        for (slot in frames.keys.toList()) {
            if (slot !in plan.frames) {
                commands += CanboxProtocol.release(slot)
                sent += CanboxActivity.Item(CanboxActivity.Kind.RELEASE, CanboxProtocol.SLOT_IDS[slot])
                frames.remove(slot)
            }
        }
        for ((slot, data) in plan.frames) {
            val previous = frames[slot]
            if (previous.contentEquals(data)) continue
            // A change of station or source is announced by one frame with the pulse bit; the next
            // update sends the frame without it.
            val isPulse = previous != null && slot == AUDIO_SLOT && !previous.isSameButPulse(data)
            val sentData = if (isPulse) data.copyOf().also { it[1] = (it[1].toInt() or CanboxFrames.PULSE).toByte() } else data
            commands += CanboxProtocol.frame(slot, sentData)
            this.sent += CanboxActivity.Item(CanboxActivity.Kind.FRAME, CanboxProtocol.SLOT_IDS[slot], sentData.copyOf())
            frames[slot] = sentData
        }

        for (slot in texts.keys.toList()) {
            // Switched off: take the text off the cluster.
            if (slot !in plan.texts) {
                val clear = CanboxFrames.text("", slot == DESTINATION_SLOT)
                if (!clear.contentEquals(texts[slot])) {
                    commands += CanboxProtocol.text(slot, clear)
                    sent += CanboxActivity.Item(CanboxActivity.Kind.TEXT, CanboxProtocol.SLOT_IDS[slot], clear)
                }
                texts.remove(slot)
            }
        }
        for ((slot, data) in plan.texts) {
            if (texts[slot].contentEquals(data)) continue
            commands += CanboxProtocol.text(slot, data)
            sent += CanboxActivity.Item(CanboxActivity.Kind.TEXT, CanboxProtocol.SLOT_IDS[slot], data.copyOf())
            texts[slot] = data
        }

        eventsSent.keys.retainAll(plan.events.keys)
        for ((slot, data) in plan.events) {
            val count = eventsSent[slot] ?: 0
            if (count >= EVENT_REPEATS) continue
            commands += CanboxProtocol.frame(slot, data)
            sent += CanboxActivity.Item(CanboxActivity.Kind.FRAME, CanboxProtocol.SLOT_IDS[slot], data.copyOf())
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
