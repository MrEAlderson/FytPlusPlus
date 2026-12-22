package de.marcely.fytplusplus.canbus.tunnel

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.PreferenceManager

/** The last navigation notification as it came in, to check what can be read from it. */
data class SeenNavigation(
    val app: String,
    val title: String,
    val text: String,
    val subText: String,
    /** The arrow picture, drawn small. */
    val icon: Bitmap?,
    val iconSignature: Long?,
)

/**
 * Reads the navigation app's notification for the canbox. Notification access is also what Android
 * asks for before an app may see what is playing. No other notification is looked at, and nothing is
 * stored.
 */
class CanboxNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        val posted = try {
            activeNotifications
        } catch (e: SecurityException) {
            null
        }
        posted?.forEach(::read)
    }

    override fun onListenerDisconnected() {
        BlitzerDeSource.onDisconnected()
        navigation = null
        navigationKey = null
        isGuiding = false
        // Android doesn't always come back by itself. No effect if the access was taken away.
        requestRebind(component(this))
    }

    override fun onNotificationPosted(notification: StatusBarNotification) = read(notification)

    override fun onNotificationRemoved(notification: StatusBarNotification) {
        BlitzerDeSource.onRemoved(notification)
        if (notification.key == navigationKey) {
            navigationKey = null
            navigation = null
            isGuiding = false
        }
    }

    private fun read(posted: StatusBarNotification) {
        // A notification of a newer app version must never take the listener down.
        try {
            readNavigation(posted)
        } catch (t: Throwable) {
            Log.w(TAG, "Reading ${posted.packageName}'s notification failed", t)
            navigation = null
        }
        try {
            BlitzerDeSource.onPosted(this, posted)
        } catch (t: Throwable) {
            Log.w(TAG, "Reading ${posted.packageName}'s warning failed", t)
        }
    }

    private fun readNavigation(posted: StatusBarNotification) {
        if (!isNavigationApp(posted.packageName)) return
        val notification = posted.notification
        // The guidance stays up while it runs; a dismissible notification is something else.
        if (!posted.isOngoing && notification.category != Notification.CATEGORY_NAVIGATION) return
        fun extra(key: String) = notification.extras.getCharSequence(key)?.toString().orEmpty()
        var title = extra(Notification.EXTRA_TITLE)
        var text = extra(Notification.EXTRA_TEXT)
        if (text.isBlank()) text = extra(Notification.EXTRA_BIG_TEXT)
        val subText = extra(Notification.EXTRA_SUB_TEXT)
        // Some versions draw their own layout and leave the standard fields empty.
        if (title.isBlank() && text.isBlank()) {
            val lines = layoutTexts(notification)
            title = lines.getOrNull(0).orEmpty()
            text = lines.drop(1).joinToString("\n")
        }
        val state = NavigationParser.parse(title, text, subText)
        // Don't let an unparseable secondary notification (e.g. map download) replace active guidance.
        if (state == null && navigationKey != null && navigationKey != posted.key) return
        val icon = drawIcon(notification)
        val signature = icon?.let(::signature)
        navigationKey = posted.key
        isGuiding = true
        lastSeen = SeenNavigation(posted.packageName, title, text, subText, icon, signature)
        if (state == null) return
        navigation = state.copy(icon = signature)
        learn(signature, state.maneuver)
    }

    /** A step whose text names the maneuver teaches what its arrow picture means. */
    private fun learn(signature: Long?, maneuver: Maneuver?) {
        if (signature == null || maneuver == null) return
        val preferences = PreferenceManager.getInstance(this)
        // The first meaning stays: a picture is not a different arrow the next day.
        if (signature in preferences.canboxLearnedIcons) return
        preferences.canboxLearnedIcons += signature to maneuver
        CanboxEngine.apply(this)
    }

    @Suppress("DEPRECATION") // The only way to what a custom layout shows.
    private fun layoutTexts(notification: Notification): List<String> {
        val views = notification.bigContentView ?: notification.contentView ?: return emptyList()
        return try {
            val texts = mutableListOf<String>()
            fun collect(view: View) {
                if (view.visibility != View.VISIBLE) return
                if (view is TextView) view.text?.toString()?.takeIf { it.isNotBlank() }?.let(texts::add)
                if (view is ViewGroup) for (i in 0 until view.childCount) collect(view.getChildAt(i))
            }
            collect(views.apply(this, FrameLayout(this)))
            texts
        } catch (e: Exception) {
            Log.w(TAG, "Reading a navigation layout failed", e)
            emptyList()
        }
    }

    private fun drawIcon(notification: Notification): Bitmap? = try {
        notification.getLargeIcon()?.loadDrawable(this)?.let { drawable ->
            Bitmap.createBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888).also {
                drawable.setBounds(0, 0, ICON_SIZE, ICON_SIZE)
                drawable.draw(Canvas(it))
            }
        }
    } catch (e: Exception) {
        null
    }

    companion object {
        private const val TAG = "CanboxNotifications"
        private const val ICON_SIZE = 64

        /** Navigation apps whose ongoing guidance notification can be read. */
        fun isNavigationApp(packageName: String): Boolean =
            packageName.endsWith(".android.apps.maps") ||
                packageName == "com.waze" ||
                packageName.startsWith("net.osmand") ||
                packageName == "com.tomtom.gplay.navapp" ||
                packageName == "com.tomtom.speedcams.android.map" ||
                packageName == "com.here.app.maps" ||
                packageName == "com.sygic.aura" ||
                packageName == "app.organicmaps" ||
                packageName == "com.generalmagic.magicearth"

        /** 8x8 picture of the icon's shape as bits; the same arrow gives the same number. */
        fun signature(icon: Bitmap): Long {
            val small = Bitmap.createScaledBitmap(icon, 8, 8, true)
            val values = IntArray(64) {
                val pixel = small.getPixel(it % 8, it / 8)
                // Arrows are drawn in one color on transparency, or light on dark.
                Color.alpha(pixel) * (Color.red(pixel) + Color.green(pixel) + Color.blue(pixel) + 255) / 1020
            }
            val mean = values.average()
            return values.foldIndexed(0L) { i, bits, value -> if (value > mean) bits or (1L shl i) else bits }
        }

        @Volatile
        var navigation: NavigationState? = null
            private set

        @Volatile
        var lastSeen: SeenNavigation? = null
            private set

        @Volatile
        private var navigationKey: String? = null

        /** A navigation app's guidance notification is up, whether it could be read or not. */
        @Volatile
        var isGuiding = false
            private set

        private fun component(context: Context) = ComponentName(context, CanboxNotificationListener::class.java)

        fun isGranted(context: Context): Boolean = context.getSystemService(NotificationManager::class.java)
            ?.isNotificationListenerAccessGranted(component(context)) == true

        /** Blocking (shell I/O). False if there is no access mode to grant it with. */
        fun grantWithShell(context: Context): Boolean {
            val result = SUExecutor.execute("cmd notification allow_listener ${component(context).flattenToString()}")
            if (!result.isSuccess) Log.w(TAG, "allow_listener failed: exit=${result.exitCode} ${result.stderr}")
            return result.isSuccess
        }

        /** Title and app of every media session that is playing, the first in line first; empty without access. */
        fun playingSessions(context: Context): List<Pair<String, String>> {
            val manager = context.getSystemService(MediaSessionManager::class.java) ?: return emptyList()
            val controllers = try {
                manager.getActiveSessions(component(context)).filter {
                    it.playbackState?.state == PlaybackState.STATE_PLAYING && !isNavigationApp(it.packageName)
                }
            } catch (e: SecurityException) {
                emptyList()
            }
            return controllers.map { controller ->
                val metadata = controller.metadata
                val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
                    ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
                title.orEmpty() to controller.packageName
            }
        }

        /** Title and app of what is playing; null without access or while nothing plays. */
        fun playing(context: Context): Pair<String, String>? = playingSessions(context).firstOrNull()
    }
}
