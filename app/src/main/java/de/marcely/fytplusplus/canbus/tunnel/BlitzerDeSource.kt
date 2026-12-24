package de.marcely.fytplusplus.canbus.tunnel

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.util.str

/**
 * Blitzer.de PRO's warnings, read from its warning notification (seen in version 4.6.101, decompiled):
 * - channel `active-warning-channel-default` or `-ongoing`, group `active-warning`;
 * - title: the warning's name, in the app's language;
 * - text: `70 km/h • 300m • Street`, the speed only for cameras that have one;
 * - small icon `ic_notification_warning_<kind>`: fest, mobil, rotlicht, abschnitt, gefahr, baustelle, stau.
 *
 * Blitzer.de posts it only while it is not in front and its setting for warnings as notifications is on.
 * Running on a phone through Android Auto, its warnings reach the head unit only as picture: then it has
 * to run on the head unit itself for this.
 */
object BlitzerDeSource : NavigationSource {
    val PACKAGES = listOf("de.blitzer.plus")
    private const val GROUP = "active-warning"
    private const val CHANNEL_PREFIX = "active-warning-channel"
    /** A warning notification that wasn't updated for this long is left over. */
    private const val STALE_MS = 120_000L

    override val id = "blitzer_de"
    override val title = "Blitzer.de PRO"
    override val provides: String get() = str(R.string.blitzer_de_speed_cameras_hazards_cameras_limit)

    override val navigation: NavigationState? get() = null
    override val speedLimit: Pair<Int, Boolean>? get() = null

    private class Seen(val key: String, val camera: SpeedCamera, val at: Long)

    @Volatile
    private var seen: Seen? = null

    @Volatile
    private var unreadable: String? = null

    override val speedCamera: SpeedCamera?
        get() = seen?.takeIf { SystemClock.elapsedRealtime() - it.at < STALE_MS }?.camera

    /** Called by [CanboxNotificationListener] for every posted notification. */
    fun onPosted(context: Context, posted: StatusBarNotification) {
        if (posted.packageName !in PACKAGES) return
        val notification = posted.notification
        val isWarning = notification.group == GROUP || notification.channelId?.startsWith(CHANNEL_PREFIX) == true
        if (!isWarning) return
        val extras = notification.extras
        val icon = try {
            notification.smallIcon?.takeIf { it.type == android.graphics.drawable.Icon.TYPE_RESOURCE }?.let {
                context.packageManager.getResourcesForApplication(posted.packageName).getResourceEntryName(it.resId)
            }
        } catch (_: Exception) {
            null
        }
        val progress = extras.getInt(Notification.EXTRA_PROGRESS, -1)
            .takeIf { extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) == 1000 && it >= 0 }
        val camera = parseWarning(
            icon,
            extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty(),
            progress,
        )
        if (camera == null) {
            unreadable = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: "?"
            seen = null
        } else {
            unreadable = null
            seen = Seen(posted.key, camera, SystemClock.elapsedRealtime())
        }
    }

    fun onRemoved(posted: StatusBarNotification) {
        if (posted.key == seen?.key) seen = null
    }

    fun onDisconnected() {
        seen = null
    }

    override fun status(context: Context): SourceStatus {
        val installed = PACKAGES.any {
            try {
                context.packageManager.getPackageInfo(it, 0)
                true
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }
        }
        if (!installed) return SourceStatus(SourceState.UNAVAILABLE, str(R.string.blitzer_de_not_installed_head_unit))
        if (!CanboxNotificationListener.isGranted(context)) {
            return SourceStatus(SourceState.NEEDS_ACCESS, str(R.string.common_needs_notification_access))
        }
        speedCamera?.let { return SourceStatus(SourceState.WORKING, describe(it)) }
        unreadable?.let { return SourceStatus(SourceState.FAILED, str(R.string.blitzer_de_warning_cant_be_read, it)) }
        return SourceStatus(
            SourceState.READY,
            str(R.string.blitzer_de_waiting_warning_blitzer_de_shows),
        )
    }

    override fun grantWithShell(context: Context) = CanboxNotificationListener.grantWithShell(context)

    override fun accessIntent(context: Context) = Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)

    private fun describe(camera: SpeedCamera) = buildString {
        append(camera.kind.title)
        camera.limitKmh?.let { append(str(R.string.common_km_h, it)) }
        camera.metersAway?.let { append(str(R.string.common_m, it)) }
    }

    private val SPEED = Regex("""(\d{1,3})\s*km/h""")
    private val DISTANCE = Regex("""(?:^|•)\s*(\d{1,5})\s*m\s*(?:•|$)""")

    /**
     * The warning in a notification: [icon] is its small icon's resource name, [text] its text, [progress]
     * `1000 - meters`. Null if it doesn't look like Blitzer.de's warning at all.
     */
    fun parseWarning(icon: String?, text: String, progress: Int?): SpeedCamera? {
        val speed = SPEED.find(text)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 5..250 }
        val meters = DISTANCE.find(text)?.groupValues?.get(1)?.toIntOrNull() ?: progress?.let { 1000 - it }
        val kind = when (icon?.substringAfter("ic_notification_warning_", "")) {
            "rotlicht" -> SpeedCamera.Kind.RED_LIGHT
            "mobil" -> SpeedCamera.Kind.MOBILE
            "abschnitt" -> SpeedCamera.Kind.SECTION
            "fest" -> SpeedCamera.Kind.FIXED
            "gefahr", "baustelle", "stau" -> SpeedCamera.Kind.OTHER
            // An icon of a newer version: a speed says it's a camera.
            else -> when {
                speed != null -> SpeedCamera.Kind.FIXED
                meters != null -> SpeedCamera.Kind.OTHER
                else -> return null
            }
        }
        return SpeedCamera(kind, speed.takeIf { kind != SpeedCamera.Kind.OTHER }, meters)
    }
}
