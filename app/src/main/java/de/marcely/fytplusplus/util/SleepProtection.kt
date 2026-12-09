package de.marcely.fytplusplus.util

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * How FYT++ gets through the firmware's force-stop at sleep. Exactly one method is active, so that
 * each can be tried on its own.
 */
enum class SleepProtection(val title: String, val description: String) {
    KEYBOARD(
        "Keyboard service",
        "The cleanup spares apps that look like a keyboard, so FYT++ is never stopped. Needs nothing."
    ),
    LISTENER(
        "Notification listener",
        "FYT++ is stopped, and Android starts it again right away. Needs access once, to grant itself " +
            "notification access; notifications are not read."
    );

    /**
     * Enables this method's component and disables the other one. Blocking (shell I/O for the
     * notification access); safe to repeat on every start.
     */
    fun apply(context: Context) {
        val listener = this == LISTENER
        // Disabled in the manifest, the other one enabled: DEFAULT restores exactly that.
        setState(
            context, SleepKillExemption::class.java,
            if (listener) PackageManager.COMPONENT_ENABLED_STATE_DISABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        )
        // Taken away while the component still exists.
        if (!listener) KeepAliveListener.setAccess(context, false)
        setState(
            context, KeepAliveListener::class.java,
            if (listener) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        )
        if (listener) KeepAliveListener.setAccess(context, true)
    }

    private fun setState(context: Context, component: Class<*>, state: Int) {
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context, component), state, PackageManager.DONT_KILL_APP
        )
    }
}
