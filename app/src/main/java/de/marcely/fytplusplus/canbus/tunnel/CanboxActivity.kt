package de.marcely.fytplusplus.canbus.tunnel

/**
 * What FYT++ itself puts on the bus or decides, for the canbox logger. The logger only sees what the car and
 * the canbox send; without this a reply of the cluster could not be matched to what provoked it.
 */
object CanboxActivity {
    enum class Kind {
        /** A frame given to the box, which repeats it. */
        FRAME,

        /** A text given to the box, sent once as ISO-TP; [Item.data] is UTF-16LE, empty text clears it. */
        TEXT,

        /** The box was told to stop sending the frame. */
        RELEASE,

        /** Something the engine decided or saw: [Item.text]. */
        NOTE,
    }

    class Item(val kind: Kind, val canId: Int = 0, val data: ByteArray = ByteArray(0), val text: String = "")

    /** Set by the logger while it records; called on the engine's thread. */
    @Volatile
    var listener: ((Item) -> Unit)? = null

    fun report(item: Item) {
        listener?.invoke(item)
    }

    fun note(text: String) = report(Item(Kind.NOTE, text = text))
}
