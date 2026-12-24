package de.marcely.fytplusplus.canbus.tunnel

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.str
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** What Google Maps' own screen shows, as [MapsScreenService] read it last. */
data class MapsScreen(
    /** The navigation screen is up. */
    val isGuiding: Boolean = false,
    /** What the next step says, e.g. "Turn left onto Bahnhofstraße". */
    val instruction: String? = null,
    val speedLimit: Int? = null,
    val isMph: Boolean = false,
    /** A place's name in the route search, before guidance. */
    val place: String? = null,
) {
    companion object {
        private val NUMBER = Regex("""\b(\d{1,3})\b""")

        /** The limit in the sign's texts; null if it shows none. */
        fun limit(texts: String): Int? = NUMBER.find(texts)?.groupValues?.get(1)?.toInt()?.takeIf { it > 0 }
    }
}

/**
 * Regular Google Maps (patched builds too), read off its screen: the speed limit sign, the next step's
 * instruction, which names the kind of turn, and the place a route is started to. Only Maps' windows
 * are looked at, by the names of its views; where a new Maps renames them nothing is read and the
 * status says so.
 */
object MapsScreenSource : NavigationSource {
    private const val TAG = "MapsScreen"
    override val id = "maps_screen"
    override val title: String get() = str(R.string.maps_screen_google_maps_screen)
    override val provides: String get() = str(R.string.maps_screen_kind_turn_destination_name_speed)

    /** What was read is forgotten when Maps hasn't shown anything for this long: it went away. */
    private const val STALE_MS = 15_000L
    /** A place looked at this long before guidance starts is taken for where it goes. */
    private const val PLACE_MS = 10 * 60_000L

    @Volatile private var screen = MapsScreen()
    @Volatile private var readAt = 0L
    @Volatile private var place: String? = null
    @Volatile private var placeAt = 0L
    @Volatile private var destination: String? = null
    /** Maps' navigation screen was up, yet none of its known views could be found. */
    @Volatile var unreadable: String? = null
        private set

    private fun fresh(): MapsScreen? = screen.takeIf { SystemClock.elapsedRealtime() - readAt < STALE_MS }

    override val navigation: NavigationState?
        get() {
            val current = fresh()?.takeIf { it.isGuiding } ?: return null
            return NavigationState(
                maneuver = current.instruction?.let(NavigationParser::maneuver),
                destination = destination,
            )
        }

    override val speedLimit: Pair<Int, Boolean>?
        get() = fresh()?.let { current -> current.speedLimit?.let { it to current.isMph } }

    /** From [MapsScreenService]: what Maps' screen shows now. */
    internal fun update(read: MapsScreen) {
        val now = SystemClock.elapsedRealtime()
        val wasGuiding = fresh()?.isGuiding == true
        read.place?.let {
            place = it
            placeAt = now
        }
        if (read.isGuiding && !wasGuiding) {
            // Guidance starts from the search that names the place it goes to.
            destination = place?.takeIf { now - placeAt < PLACE_MS }
            place = null
        } else if (!read.isGuiding && wasGuiding) {
            destination = null
        }
        screen = read
        readAt = now
    }

    internal fun hasFreshScreen(): Boolean = fresh() != null

    /** Clears what was last read on Maps' screen when Maps is no longer visible. */
    internal fun clearScreen() {
        screen = MapsScreen()
        readAt = 0L
        if (!CanboxNotificationListener.isGuiding) destination = null
    }

    internal fun failed(reason: String?) {
        unreadable = reason
    }

    private fun component(context: Context) = ComponentName(context, MapsScreenService::class.java)

    fun isEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: return false
        val ours = component(context)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == ours }
    }

    override fun status(context: Context): SourceStatus {
        if (!isMapsInstalled(context)) return SourceStatus(SourceState.UNAVAILABLE, str(R.string.maps_screen_google_maps_isnt_installed))
        if (!isEnabled(context)) return SourceStatus(SourceState.NEEDS_ACCESS, str(R.string.maps_screen_needs_be_allowed_as_accessibility))
        unreadable?.let { return SourceStatus(SourceState.FAILED, it) }
        val current = fresh()
        return when {
            current?.isGuiding == true || current?.speedLimit != null -> SourceStatus(SourceState.WORKING, str(R.string.maps_screen_reading_maps))
            else -> SourceStatus(SourceState.READY, str(R.string.maps_screen_waiting_maps_be_screen))
        }
    }

    @Volatile private var installed: Pair<Long, Boolean>? = null

    /** Asked often by the screens: looked up twice a minute at most. */
    private fun isMapsInstalled(context: Context): Boolean {
        val now = SystemClock.elapsedRealtime()
        installed?.let { (at, value) -> if (now - at < 30_000L) return value }
        val value = context.packageManager.getInstalledApplications(0).any { it.packageName.endsWith(".android.apps.maps") }
        installed = now to value
        return value
    }

    override fun grantWithShell(context: Context): Boolean {
        val ours = component(context).flattenToString()
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty().split(':').filter { it.isNotBlank() && it != ours }
        val list = (enabled + ours).joinToString(":")
        val result = SUExecutor.execute(
            "settings put secure enabled_accessibility_services '$list' && settings put secure accessibility_enabled 1"
        )
        if (!result.isSuccess) Log.w(TAG, "enabling failed: exit=${result.exitCode} ${result.stderr}")
        return result.isSuccess
    }

    override fun accessIntent(context: Context) = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
}

/**
 * Looks at Google Maps' windows for [MapsScreenSource]. It reads at most once a second, only Maps'
 * windows, and keeps nothing.
 *
 * Every look into a window asks Maps itself and can take seconds while Maps is busy. So that happens on
 * a thread of its own; what was read is handed over on the main thread.
 */
class MapsScreenService : AccessibilityService() {

    private val main = Handler(Looper.getMainLooper())
    private var thread: HandlerThread? = null
    private var reader: Handler? = null
    /** Set on the main thread, taken back by the reader. */
    private val isScheduled = AtomicBoolean(false)
    @Volatile private var isStopped = false

    // Only used on the main thread.
    /** Since when Maps has been guiding without its navigation screen being found. */
    private var missingSince = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        val reader = reader ?: return
        if (isScheduled.get()) return
        if (!pkg.endsWith(".android.apps.maps") && !MapsScreenSource.hasFreshScreen()) return
        isScheduled.set(true)
        reader.postDelayed({
            // First, so that what changes during the read is looked at again.
            isScheduled.set(false)
            try {
                val screen = read()
                onMain { publish(screen) }
            } catch (_: TooSlowException) {
                // Maps is busy. What was read before counts until it is too old.
                Log.i(TAG, "Maps answers too slowly; trying again later")
            } catch (t: Throwable) {
                Log.w(TAG, "Reading Maps failed", t)
                onMain { MapsScreenSource.failed(str(R.string.maps_screen_reading_maps_failed, t.javaClass.simpleName)) }
            }
        }, READ_MS)
    }

    private fun onMain(block: () -> Unit) {
        main.post { if (!isStopped) block() }
    }

    override fun onInterrupt() = Unit

    override fun onCreate() {
        super.onCreate()
        val created = HandlerThread("maps-screen").apply { start() }
        thread = created
        reader = Handler(created.looper)
    }

    override fun onDestroy() {
        isStopped = true
        reader?.removeCallbacksAndMessages(null)
        reader = null
        // Not waited for: a read that is stuck in Maps ends by itself and is no longer published.
        thread?.quit()
        thread = null
        main.removeCallbacksAndMessages(null)
        missingSince = 0L
        MapsScreenSource.failed(null)
        MapsScreenSource.clearScreen()
        super.onDestroy()
    }

    private class TooSlowException : Exception()

    /** Checked between the calls into Maps, each of which can take up to 5 s. */
    private class Deadline(private val at: Long = SystemClock.elapsedRealtime() + READ_LIMIT_MS) {
        fun check() {
            if (SystemClock.elapsedRealtime() > at) throw TooSlowException()
        }
    }

    /** What Maps shows; null if it isn't on screen. */
    private fun read(): MapsScreen? {
        val deadline = Deadline()
        val roots = windows.mapNotNull { deadline.check(); it.root }
            .filter { it.packageName?.toString()?.endsWith(".android.apps.maps") == true }
        // Also when nothing was found: a window that didn't answer in time looks the same as none.
        deadline.check()
        if (roots.isEmpty()) return null
        var read = MapsScreen()
        for (root in roots) {
            val pkg = root.packageName.toString()
            fun find(name: String): List<AccessibilityNodeInfo> {
                deadline.check()
                return root.findAccessibilityNodeInfosByViewId("$pkg:id/$name").orEmpty()
            }
            val steps = find("step_instruction_container") + find("top_cue_text")
            if (steps.isNotEmpty()) {
                val instruction = steps.firstNotNullOfOrNull { (it.contentDescription ?: it.text)?.toString()?.takeIf(String::isNotBlank) }
                read = read.copy(isGuiding = true, instruction = read.instruction ?: instruction)
            }
            find("speed_limit").firstOrNull { it.isVisibleToUser }?.let { sign ->
                val units = find("speedometer").joinToString(" ") { texts(it, deadline) }.lowercase(Locale.ROOT)
                read = read.copy(speedLimit = MapsScreen.limit(texts(sign, deadline)), isMph = str(R.string.maps_screen_mph) in units)
            }
            (find("place_details_title") + find("collapsed_querybox_destination_waypoint_text") + find("destination_textbox"))
                .firstNotNullOfOrNull { it.text?.toString()?.trim()?.takeIf(String::isNotEmpty) }
                ?.let { read = read.copy(place = it) }
        }
        // An answer that came too late may be missing something, which would look like the end of guidance.
        deadline.check()
        return read
    }

    private fun publish(read: MapsScreen?) {
        if (read == null) {
            missingSince = 0L
            MapsScreenSource.failed(null)
            MapsScreenSource.clearScreen()
            return
        }
        // Maps guides (its notification says so) and is on screen, but its navigation screen can't be
        // found for a while: a new Maps renamed its views. Briefly it may just show something else.
        val now = SystemClock.elapsedRealtime()
        if (CanboxNotificationListener.isGuiding && !read.isGuiding) {
            if (missingSince == 0L) missingSince = now
        } else {
            missingSince = 0L
        }
        MapsScreenSource.failed(
            if (missingSince != 0L && now - missingSince > MISSING_MS) str(R.string.maps_screen_this_maps_versions_screen_cant) else null
        )
        MapsScreenSource.update(read)
    }

    /** Its texts and descriptions and those of everything in it. */
    private fun texts(node: AccessibilityNodeInfo, deadline: Deadline, depth: Int = 0): String {
        if (depth > 6) return ""
        deadline.check()
        val out = StringBuilder()
        node.text?.let { out.append(it).append(' ') }
        node.contentDescription?.let { out.append(it).append(' ') }
        for (i in 0 until node.childCount) node.getChild(i)?.let { out.append(texts(it, deadline, depth + 1)) }
        return out.toString()
    }

    private companion object {
        const val TAG = "MapsScreen"
        const val READ_MS = 1_000L
        /**
         * A read that takes longer than this is given up. Android answers with nothing after 5 s, which
         * must not be taken for what Maps shows; a slow unit may still take its time.
         */
        const val READ_LIMIT_MS = 4_500L
        const val MISSING_MS = 30_000L
    }
}
