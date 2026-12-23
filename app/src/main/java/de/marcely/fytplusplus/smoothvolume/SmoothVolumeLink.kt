package de.marcely.fytplusplus.smoothvolume

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.util.Log
import kotlin.math.roundToInt

/** Sent as its ordinal, but only between two copies of the same APK. */
enum class SmoothState {
    /** Looking for the hook. */
    CONNECTING,

    /** No answer: the module isn't active in com.syu.ms. Still looking. */
    INACTIVE,

    /** The firmware or its sound chip isn't one [SmoothVolumeHook] knows. */
    UNSUPPORTED,

    /** Works from the next change of the volume on. */
    WAITING,
    ACTIVE
}

/**
 * The app's side of [SmoothVolumeHook]. It calls out with a broadcast that carries a Messenger, and the hook answers
 * with its own. Looks for the hook again when com.syu.ms restarts.
 *
 * All methods can be called from any thread.
 *
 * @param onState called on a thread of this link
 */
internal class SmoothVolumeLink(context: Context, private val onState: (SmoothState) -> Unit) {
    private val app = context.applicationContext
    private val thread = HandlerThread("SmoothVolume").apply { start() }
    private val handler = Handler(thread.looper, ::onMessage)
    private val messenger = Messenger(handler)

    // Only used on the thread.
    private var hook: Messenger? = null
    private var steps = 0f
    private var attempts = 0
    private var isClosed = false
    private val onHookDied = IBinder.DeathRecipient { handler.post(::onHookGone) }

    fun open() {
        handler.post(call)
    }

    /** Knob steps to add; may be a fraction. */
    fun setSteps(value: Float) {
        handler.post {
            if (value == steps) return@post
            steps = value
            send()
        }
    }

    /** Lets what was added fade out. */
    fun close() {
        handler.post {
            isClosed = true
            handler.removeCallbacks(call)
            steps = 0f
            send()
            hook?.binder?.unlinkToDeath(onHookDied, 0)
            hook = null
            thread.quitSafely()
        }
    }

    private val call = object : Runnable {
        override fun run() {
            if (hook != null || isClosed) return
            if (attempts++ == ATTEMPTS_UNTIL_INACTIVE) onState(SmoothState.INACTIVE)
            app.sendBroadcast(Intent(ACTION).setPackage(MS_PACKAGE).putExtra(EXTRA_CLIENT, messenger))
            handler.postDelayed(this, CALL_INTERVAL_MS)
        }
    }

    private fun onMessage(message: Message): Boolean {
        if (message.what != MSG_STATE || isClosed) return true
        val sender = message.replyTo ?: return true
        val state = SmoothState.entries.getOrNull(message.arg1) ?: return true
        if (hook?.binder != sender.binder) {
            try {
                sender.binder.linkToDeath(onHookDied, 0)
            } catch (_: RemoteException) {
                return true // Gone already; the calls go on.
            }
            hook = sender
            handler.removeCallbacks(call)
            send()
        }
        onState(state)
        return true
    }

    private fun onHookGone() {
        if (isClosed) return
        hook = null
        attempts = 0
        onState(SmoothState.CONNECTING)
        handler.removeCallbacks(call)
        handler.post(call)
    }

    private fun send() {
        try {
            hook?.send(Message.obtain(null, MSG_STEPS, (steps * STEPS_SCALE).roundToInt(), 0))
        } catch (e: RemoteException) {
            Log.w(TAG, "com.syu.ms is gone", e)
        }
    }

    companion object {
        private const val TAG = "SmoothVolume"
        private const val MS_PACKAGE = "com.syu.ms"
        private const val CALL_INTERVAL_MS = 3_000L
        private const val ATTEMPTS_UNTIL_INACTIVE = 4

        const val ACTION = "de.marcely.fytplusplus.action.SMOOTH_VOLUME"

        /** Declared in the manifest; for apps with our signature only. */
        const val PERMISSION = "de.marcely.fytplusplus.permission.SMOOTH_VOLUME"
        const val EXTRA_CLIENT = "client"

        /** App -> hook, arg1: knob steps times [STEPS_SCALE]. */
        const val MSG_STEPS = 1

        /** Hook -> app, arg1: ordinal of a [SmoothState]; replyTo: where the steps go. */
        const val MSG_STATE = 2
        const val STEPS_SCALE = 1000f

        /** As many as the graph allows. */
        const val MAX_STEPS = 15f
    }
}
