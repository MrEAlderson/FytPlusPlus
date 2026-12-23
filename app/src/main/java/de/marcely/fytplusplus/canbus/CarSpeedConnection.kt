package de.marcely.fytplusplus.canbus

import android.content.Context
import de.marcely.fytplusplus.canbus.raise.FrameAssembler
import de.marcely.fytplusplus.speedfusion.CanSpeed

/**
 * The car's speed as the canbox reports it, from one of the two sources of [CanSpeed].
 *
 * The firmware announces it only when it changes. So the last one is repeated with everything the canbox sends,
 * which shows that it is still there.
 *
 * @param listener called on binder threads, one call at a time
 */
class CarSpeedConnection(context: Context, private val listener: Listener) {
    interface Listener {
        /** @param kmh null if the canbox says that it doesn't know */
        fun onCarSpeed(kmh: Float?)

        /** Another canbox was set up; what the last one reported is void. */
        fun onCanboxChanged()
    }

    private val assembler = FrameAssembler()
    private var canbusId: Int? = null
    private var shared: Float? = null
    private val connection = SyuCanbusConnection(context, ::onFrame, ::onSharedSpeed)

    fun connect() = connection.connect()

    fun disconnect() = connection.disconnect()

    @Synchronized
    private fun onFrame(chunk: IntArray) {
        val id = currentId() ?: return
        if (CanSpeed.hasPreciseFrame(id)) {
            assembler.add(chunk).forEach { frame -> CanSpeed.parse(frame)?.let(listener::onCarSpeed) }
        } else {
            shared?.let(listener::onCarSpeed)
        }
    }

    @Synchronized
    private fun onSharedSpeed(value: Int) {
        shared = CanSpeed.shared(value)
        val id = currentId() ?: return
        if (!CanSpeed.hasPreciseFrame(id)) listener.onCarSpeed(shared)
    }

    private fun currentId(): Int? {
        val id = connection.canbusId.value
        if (id != canbusId) {
            if (canbusId != null) {
                shared = null
                assembler.reset()
                listener.onCanboxChanged()
            }
            canbusId = id
        }
        return id
    }
}
