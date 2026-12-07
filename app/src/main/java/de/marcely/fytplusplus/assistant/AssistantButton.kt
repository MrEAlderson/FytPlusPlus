package de.marcely.fytplusplus.assistant

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import de.marcely.fytplusplus.shell.AccessMode
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.shell.shellQuote
import de.marcely.fytplusplus.util.PreferenceManager

/** An installed app that can be picked as the assistant. */
data class AssistantApp(
    val packageName: String,
    val label: String,
    /** It has a voice interaction service, so it can answer in an overlay above the current app. */
    val hasOverlay: Boolean
)

/** Where a press of the assistant button currently ends up. */
enum class ButtonRoute {
    /** At [AssistantButtonActivity], as intended. */
    FYT,
    /** Android asks which app to use. */
    SELECTOR,
    /** Another app was chosen as "always". */
    OTHER_APP
}

/**
 * The assistant button fix. The button only sends [Intent.ACTION_VOICE_COMMAND]; FYT++ becomes the
 * default for that intent (set with shell access, or picked as "always" by the user) and opens the
 * chosen assistant itself.
 */
object AssistantButton {
    private const val ACTION_VOICE_INTERACTION = "android.service.voice.VoiceInteractionService"

    private const val UIDS_PER_USER = 100_000
    private const val KEY_SCREEN_READING = "assist_structure_enabled"

    private fun component(context: Context) = ComponentName(context, AssistantButtonActivity::class.java)

    /**
     * Offers [AssistantButtonActivity] to the system only while the fix is on and has an app to open;
     * otherwise it would be a useless entry in the app selector.
     */
    fun sync(context: Context) {
        val prefs = PreferenceManager.getInstance(context)
        val enabled = prefs.isAssistantButtonFixEnabled && prefs.assistantPackage != null
        val state = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        }
        try {
            val packageManager = context.packageManager
            if (packageManager.getComponentEnabledSetting(component(context)) != state) {
                packageManager.setComponentEnabledSetting(component(context), state, PackageManager.DONT_KILL_APP)
            }
        } catch (_: Exception) {
        }
    }

    /**
     * Makes FYT++ the default for the button's intent, so Android stops asking. Needs shell access.
     * Does nothing while the fix is off or the button already arrives here. Also applies (or undoes)
     * the screen flash setting.
     *
     * @return whether the button arrives at FYT++ now
     */
    fun claimButton(context: Context): Boolean {
        sync(context)
        syncScreenFlash(context)
        val prefs = PreferenceManager.getInstance(context)
        if (!prefs.isAssistantButtonFixEnabled || prefs.assistantPackage == null) return false
        if (currentRoute(context) == ButtonRoute.FYT) return true

        val offered = context.packageManager
            .queryIntentActivities(Intent(Intent.ACTION_VOICE_COMMAND), PackageManager.MATCH_DEFAULT_ONLY)
            .mapNotNull { info -> info.activityInfo?.let { ComponentName(it.packageName, it.name) } }
        val own = component(context)
        if (own !in offered) return false

        SUExecutor.execute(claimCommand(context.applicationInfo.sourceDir, Process.myUid() / UIDS_PER_USER, own, offered))
        return currentRoute(context) == ButtonRoute.FYT
    }

    /**
     * Android flashes the screen edges whenever an assistant is handed the screen contents. Its own
     * switch for the flash is ignored for assistants that aren't preinstalled, so the contents are
     * withheld instead. Screen reading the user had already switched off is left alone.
     */
    private fun syncScreenFlash(context: Context) {
        val prefs = PreferenceManager.getInstance(context)
        val packageName = prefs.assistantPackage
        val hide = prefs.isAssistantButtonFixEnabled && prefs.isAssistantScreenFlashHidden &&
            packageName != null && hasOverlay(context, packageName)
        if (hide) {
            val current = SUExecutor.execute("settings get secure $KEY_SCREEN_READING")
            if (current.isSuccess && current.stdout.trim() != "0" &&
                SUExecutor.execute("settings put secure $KEY_SCREEN_READING 0").isSuccess
            ) {
                prefs.isScreenReadingSwitchedOff = true
            }
        } else if (prefs.isScreenReadingSwitchedOff &&
            // Deleting restores Android's default (on).
            SUExecutor.execute("settings delete secure $KEY_SCREEN_READING").isSuccess
        ) {
            prefs.isScreenReadingSwitchedOff = false
        }
    }

    internal fun claimCommand(apkPath: String, userId: Int, own: ComponentName, offered: List<ComponentName>): String {
        val arguments = (listOf(own) + offered).joinToString(" ") { shellQuote(it.flattenToString()) }
        return "CLASSPATH=${shellQuote(apkPath)} app_process /system/bin ${PreferredActivityTool::class.java.name} $userId $arguments"
    }

    fun installedAssistants(context: Context): List<AssistantApp> {
        val packageManager = context.packageManager
        val overlayPackages = packageManager.queryIntentServices(Intent(ACTION_VOICE_INTERACTION), 0)
            .mapNotNull { it.serviceInfo?.packageName }
            .toSet()
        val activityPackages = listOf(Intent.ACTION_ASSIST, Intent.ACTION_VOICE_COMMAND)
            .flatMap { packageManager.queryIntentActivities(Intent(it), PackageManager.MATCH_DEFAULT_ONLY) }
            .mapNotNull { it.activityInfo?.packageName }

        return (overlayPackages + activityPackages)
            .filter { it != context.packageName }
            .mapNotNull { packageName ->
                val label = label(context, packageName) ?: return@mapNotNull null
                AssistantApp(packageName, label, packageName in overlayPackages)
            }
            .sortedBy { it.label.lowercase() }
    }

    /** Null if the app is not installed. */
    fun label(context: Context, packageName: String): String? = try {
        val packageManager = context.packageManager
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    fun hasOverlay(context: Context, packageName: String): Boolean =
        context.packageManager
            .queryIntentServices(Intent(ACTION_VOICE_INTERACTION).setPackage(packageName), 0)
            .isNotEmpty()

    /** Whether [packageName] is Android's digital assistant, the only one that can show an overlay. */
    fun isSystemAssistant(context: Context, packageName: String): Boolean =
        listOf("voice_interaction_service", "assistant").any { key ->
            val value = try {
                Settings.Secure.getString(context.contentResolver, key)
            } catch (_: SecurityException) {
                null
            }
            value?.let { ComponentName.unflattenFromString(it)?.packageName } == packageName
        }

    /** Makes [packageName] Android's digital assistant. Needs shell access and Android 10. */
    fun setSystemAssistant(packageName: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return SUExecutor.execute("cmd role add-role-holder android.app.role.ASSISTANT ${shellQuote(packageName)}").isSuccess
    }

    /**
     * Whether the overlay can be opened without any window of FYT++, see [showOverlayAsRoot].
     * Android doesn't let the shell user do that (Shizuku, ADB), only root.
     */
    fun canShowOverlayAsRoot(context: Context): Boolean =
        PreferenceManager.getInstance(context).activeAccessMode == AccessMode.ROOT

    /** Shows the overlay of Android's digital assistant. Blocks until the command is done. */
    fun showOverlayAsRoot(): Boolean = SUExecutor.execute("cmd voiceinteraction show").isSuccess

    /** The intents that open [packageName]'s assistant as a normal screen, best first. */
    fun launchIntents(context: Context, packageName: String): List<Intent> =
        listOfNotNull(
            Intent(Intent.ACTION_ASSIST).setPackage(packageName),
            Intent(Intent.ACTION_VOICE_COMMAND).setPackage(packageName),
            context.packageManager.getLaunchIntentForPackage(packageName)
        ).onEach { it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }

    fun currentRoute(context: Context): ButtonRoute {
        val target = context.packageManager
            .resolveActivity(Intent(Intent.ACTION_VOICE_COMMAND), PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo
        return routeOf(target?.packageName, target?.name, component(context))
    }

    internal fun routeOf(packageName: String?, activityName: String?, own: ComponentName): ButtonRoute = when {
        packageName == own.packageName && activityName == own.className -> ButtonRoute.FYT
        // The system's selector (some firmwares ship their own ResolverActivity).
        packageName == null || packageName == "android" || activityName?.endsWith("ResolverActivity") == true ->
            ButtonRoute.SELECTOR
        else -> ButtonRoute.OTHER_APP
    }
}
