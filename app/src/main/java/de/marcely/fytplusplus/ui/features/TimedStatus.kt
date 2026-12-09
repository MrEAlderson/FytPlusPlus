package de.marcely.fytplusplus.ui.features

import java.text.DateFormat
import java.util.Date

/** "14:02 · message"; null without a message, and without the time if that is unknown. */
internal fun formatTimedStatus(message: String?, atMillis: Long): String? {
    if (message.isNullOrBlank()) return null
    if (atMillis <= 0L) return message
    val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(atMillis))
    return "$time · $message"
}
