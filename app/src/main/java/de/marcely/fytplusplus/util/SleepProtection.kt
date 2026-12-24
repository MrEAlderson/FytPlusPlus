package de.marcely.fytplusplus.util

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.StringRes
import de.marcely.fytplusplus.R

/**
 * How FYT++ gets through the firmware's force-stop at sleep. Exactly one method is active, so that
 * each can be tried on its own.
 */
enum class SleepProtection(@param:StringRes private val titleRes: Int, @param:StringRes private val descriptionRes: Int) {
    LISTENER(
        R.string.sleep_protection_notification_listener,
        R.string.sleep_protection_fyt_plus_plus_stopped_android
    ),
    KEYBOARD(
        R.string.sleep_protection_keyboard_service,
        R.string.sleep_protection_cleanup_spares_apps_look_like
    );

    val title: String get() = str(titleRes)
    val description: String get() = str(descriptionRes)

    /**
     * Enables this method's component and disables the other one. Blocking (shell I/O for the
     * notification access); safe to repeat on every start.
     *
     * @return false if [LISTENER] didn't get its access. The keyboard service then stays in its place.
     */
    fun apply(context: Context): Boolean = synchronized(lock) {
        if (this == LISTENER) {
            setState(context, KeepAliveListener::class.java, PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
            if (!KeepAliveListener.setAccess(context, true)) {
                KEYBOARD.apply(context)
                return@synchronized false
            }
            setState(context, SleepKillExemption::class.java, PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
        } else {
            // Disabled in the manifest, the other one enabled: DEFAULT restores exactly that.
            setState(context, SleepKillExemption::class.java, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
            // Taken away while the component still exists.
            KeepAliveListener.setAccess(context, false)
            setState(context, KeepAliveListener::class.java, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
        }
        true
    }

    companion object {
        val DEFAULT = LISTENER

        /** Two at a time could each switch off what the other one relies on. */
        private val lock = Any()

        /** Applies what is chosen in the settings by the time it is its turn. Blocking, see [apply]. */
        fun applyChosen(context: Context): Boolean = synchronized(lock) {
            PreferenceManager.getInstance(context).sleepProtection.apply(context)
        }

        /**
         * Applies the choice if something else is active, and never leaves FYT++ without any protection: the
         * keyboard service needs no access and stands in. Blocking, see [apply].
         */
        fun ensure(context: Context, hasAccess: Boolean): Unit = synchronized(lock) {
            val chosen = PreferenceManager.getInstance(context).sleepProtection
            val active = active(context)
            when {
                active == chosen -> Unit
                chosen == KEYBOARD || hasAccess -> chosen.apply(context)
                active == null ->
                    setState(context, SleepKillExemption::class.java, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
            }
        }

        /**
         * The one that really protects FYT++, which can differ from the choice while there is no access. Null if
         * none does, e.g. because the notification access was taken away.
         */
        fun active(context: Context): SleepProtection? {
            fun state(component: Class<*>) =
                context.packageManager.getComponentEnabledSetting(ComponentName(context, component))
            return when {
                state(SleepKillExemption::class.java) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED -> KEYBOARD
                state(KeepAliveListener::class.java) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED &&
                    KeepAliveListener.isGranted(context) -> LISTENER
                else -> null
            }
        }

        private fun setState(context: Context, component: Class<*>, state: Int) {
            context.packageManager.setComponentEnabledSetting(
                ComponentName(context, component), state, PackageManager.DONT_KILL_APP
            )
        }
    }
}
