package de.marcely.fytplusplus.canbus.tunnel

/**
 * What the car's own frames, as the canbox sniffer passes them on, say about the car's bus. No Android in
 * here: [CanboxEngine] feeds it and carries out what it says. Not thread safe.
 *
 * Two things were seen in the car logs (17-12 and 20-12-2026, Hyundai with a Raise canbox):
 *  - The cluster (network management node 0x4D) sets the sleep indication, byte 1 bit 4 of 0x44D, for the
 *    last ~5 s before the whole bus goes silent. Frames the head unit puts on the bus then are the only
 *    traffic left; [isSleepAnnounced] lets the engine stop sending.
 *  - The cluster announces its software version in 0x01D, with a request for the clock and date. It did so
 *    when the log began and, with the version 0, when the engine stopped, but not at every wake-up, so it is
 *    only a hint that the cluster started and has forgotten the texts: [Event.CLUSTER_STARTED].
 *
 * Nothing here is needed for correctness. If the sniffer is off or frames get lost, the engine behaves as
 * it did before: the box's own bus-ready flag still triggers the resend after a wake-up.
 */
class CarBusWatcher {
    enum class Event {
        /** The bus is about to sleep: stop sending. */
        SLEEP_ANNOUNCED,

        /** The announcement is over without a sleep (or was never confirmed): send again. */
        SLEEP_CANCELLED,

        /** The cluster started: its texts are gone. */
        CLUSTER_STARTED,
    }

    /** The cluster said that the bus goes to sleep, and nothing has taken that back yet. */
    var isSleepAnnounced = false
        private set

    private var announcedAt = 0L
    /** After an announcement ran out the repeated sleep indication is ignored until the cluster sends something else. */
    private var ignoreSleepIndication = false
    private var clusterStartedAt = NEVER

    /** A car frame arrived at [now] (a monotonic clock in ms). */
    fun onFrame(id: Int, data: IntArray, now: Long): Event? = when (id) {
        ID_NM_CLUSTER -> onNetworkManagement(data, now)
        ID_CLUSTER_INFO -> onClusterInfo(data, now)
        else -> null
    }

    private fun onNetworkManagement(data: IntArray, now: Long): Event? {
        val opcode = data.getOrNull(1) ?: return null
        if (opcode and SLEEP_BITS == 0) {
            ignoreSleepIndication = false
            return cancel()
        }
        if (ignoreSleepIndication || isSleepAnnounced) return null
        isSleepAnnounced = true
        announcedAt = now
        return Event.SLEEP_ANNOUNCED
    }

    private fun onClusterInfo(data: IntArray, now: Long): Event? {
        // Version 0 is what the cluster sends when it stops, not when it starts.
        val version = (data.getOrNull(0) ?: return null) or ((data.getOrNull(1) ?: 0) shl 8)
        if (version == 0 || isSleepAnnounced) return null
        if (clusterStartedAt != NEVER && now - clusterStartedAt < CLUSTER_DEBOUNCE_MS) return null
        clusterStartedAt = now
        return Event.CLUSTER_STARTED
    }

    /**
     * The box's bus-ready flag changed (or its first answer came): the bus sleeps or woke up. A wake-up
     * ends an announcement; while the bus sleeps it stays, so the engine does not start sending into a
     * bus that is going down.
     */
    fun onBusReady(isReady: Boolean, wasReady: Boolean?): Event? {
        if (!isReady || wasReady == true) return null
        ignoreSleepIndication = false
        return cancel()
    }

    /** Call regularly. An announcement the bus did not follow with a sleep ends after [SLEEP_HOLD_MS]. */
    fun onTick(now: Long, isBusReady: Boolean): Event? {
        if (!isSleepAnnounced || !isBusReady || now - announcedAt < SLEEP_HOLD_MS) return null
        // The bus never went down, or the cluster's all-clear was lost.
        ignoreSleepIndication = true
        return cancel()
    }

    /** A new connection, or the box restarted: nothing is known any more. */
    fun reset() {
        isSleepAnnounced = false
        ignoreSleepIndication = false
        clusterStartedAt = NEVER
    }

    private fun cancel(): Event? {
        if (!isSleepAnnounced) return null
        isSleepAnnounced = false
        return Event.SLEEP_CANCELLED
    }

    companion object {
        /** Network management of the cluster, node 0x4D: byte 0 = next node, byte 1 = opcode. */
        const val ID_NM_CLUSTER = 0x44D
        /** Cluster version and clock / date request. */
        const val ID_CLUSTER_INFO = 0x01D

        /** Opcode bits 4 and 5 of OSEK network management: sleep indication and sleep acknowledge. */
        private const val SLEEP_BITS = 0x30

        /** The sleep indication lasted about 5 s before the bus fell silent in the logs. */
        const val SLEEP_HOLD_MS = 20_000L
        private const val CLUSTER_DEBOUNCE_MS = 5_000L
        private const val NEVER = Long.MIN_VALUE
    }
}
