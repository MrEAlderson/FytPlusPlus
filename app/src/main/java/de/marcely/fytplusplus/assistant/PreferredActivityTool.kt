package de.marcely.fytplusplus.assistant

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.IBinder
import kotlin.system.exitProcess

/**
 * Chooses "always" in the app selector on the user's behalf.
 *
 * Android only lets the shell or root do this and has no command for it, so this runs with
 * `app_process` as its own program (see [AssistantButton.claimButton]), not inside the app.
 *
 * Arguments: user id, the activity to use, then every activity the selector would offer (including
 * the first). Android forgets the choice once that set changes, e.g. when an assistant is installed.
 */
object PreferredActivityTool {
    @JvmStatic
    fun main(args: Array<String>) {
        try {
            val userId = args[0].toInt()
            val activity = component(args[1])
            val offered = args.drop(2).map(::component).toTypedArray()

            val filter = IntentFilter(Intent.ACTION_VOICE_COMMAND).apply { addCategory(Intent.CATEGORY_DEFAULT) }

            val binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java)
                .invoke(null, "package") as IBinder
            val packageManager = Class.forName("android.content.pm.IPackageManager\$Stub")
                .getMethod("asInterface", IBinder::class.java)
                .invoke(null, binder)!!

            // replacePreferredActivity(filter, match, set, activity, userId): unchanged since Android 9.
            Class.forName("android.content.pm.IPackageManager")
                .methods.first { it.name == "replacePreferredActivity" && it.parameterTypes.size == 5 }
                .invoke(packageManager, filter, IntentFilter.MATCH_CATEGORY_EMPTY, offered, activity, userId)
        } catch (e: Throwable) {
            System.err.println(e.cause ?: e)
            exitProcess(1)
        }
        exitProcess(0)
    }

    private fun component(flat: String): ComponentName = requireNotNull(ComponentName.unflattenFromString(flat))
}
