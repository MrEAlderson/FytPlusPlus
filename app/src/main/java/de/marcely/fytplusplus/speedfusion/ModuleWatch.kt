package de.marcely.fytplusplus.speedfusion

enum class ModuleState {
    /** Asked, but it hasn't had the time to answer yet. */
    CHECKING,
    ACTIVE,
    MISSING
}

/**
 * Tells from the module's answers whether it is there. They come later than the question, and one may get lost,
 * so only a silence of [TIMEOUT_MS] counts. It is measured from a question, so a pause without any says nothing.
 *
 * Not thread safe.
 */
class ModuleWatch {
    private var hasAnswered = false
    /** When the oldest question without an answer was asked. */
    private var waitingSince: Long? = null

    fun onAsked(nowMs: Long) {
        if (waitingSince == null) waitingSince = nowMs
    }

    fun onAnswer() {
        hasAnswered = true
        waitingSince = null
    }

    fun reset() {
        hasAnswered = false
        waitingSince = null
    }

    fun state(nowMs: Long): ModuleState {
        val since = waitingSince
        return when {
            since != null && nowMs - since >= TIMEOUT_MS -> ModuleState.MISSING
            hasAnswered -> ModuleState.ACTIVE
            else -> ModuleState.CHECKING
        }
    }

    companion object {
        const val TIMEOUT_MS = 5000L
    }
}
