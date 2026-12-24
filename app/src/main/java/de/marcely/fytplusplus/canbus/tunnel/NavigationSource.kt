package de.marcely.fytplusplus.canbus.tunnel

import android.content.Context
import android.content.Intent
import android.util.Log
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.util.str

/** How far a [NavigationSource] is from telling the canbox anything. */
enum class SourceState {
    /** Its app isn't installed, or is too old. */
    UNAVAILABLE,
    /** It needs an access the user hasn't given yet. */
    NEEDS_ACCESS,
    /** Set up, and waiting for its app to guide. */
    READY,
    /** It is telling something right now. */
    WORKING,
    /** Its app answers in a way FYT++ can't read: it changed, or something else went wrong. */
    FAILED,
}

data class SourceStatus(val state: SourceState, val detail: String)

/**
 * One way FYT++ learns about a navigation app's guidance. To support another app, implement this and
 * add it to [NavigationSources.all]: the canbox, the feature page and the test screen pick it up.
 *
 * Nothing here may throw at its caller: a source whose app changed reports [SourceState.FAILED].
 */
interface NavigationSource {
    val id: String
    val title: String
    /** What it can tell, for people. */
    val provides: String
    /**
     * Where this one guides, the others' guidance isn't looked at: it knows all of it, and mixing
     * it with another screen's would be wrong.
     */
    val isExclusive: Boolean get() = false

    /** The guidance under way as this source sees it; null while there is none. Fields it can't tell stay unset. */
    val navigation: NavigationState?

    /** The speed limit it knows of, and whether in mph; null if none. */
    val speedLimit: Pair<Int, Boolean>?

    /** The camera or hazard it is warning of right now; null if none. */
    val speedCamera: SpeedCamera? get() = null

    fun status(context: Context): SourceStatus

    /** Started while the canbox needs navigation, stopped when it doesn't. Cheap to repeat. */
    fun follow(context: Context, wanted: Boolean) = Unit

    /** Gives it the access it needs, with root. Blocking. False if it couldn't. */
    fun grantWithShell(context: Context): Boolean = false

    /** Android's page to give it its access by hand, if there is one. */
    fun accessIntent(context: Context): Intent? = null
}

/** All the sources, in the order their guidance counts. */
object NavigationSources {
    private const val TAG = "NavigationSources"

    val all: List<NavigationSource> = listOf(DrivebyNavigation, MapsScreenSource, NotificationNavigationSource, BlitzerDeSource)

    fun follow(context: Context, wanted: Boolean) = all.forEach { source ->
        safe(source) { source.follow(context, wanted) }
    }

    fun status(context: Context, source: NavigationSource): SourceStatus =
        safe(source) { source.status(context) } ?: SourceStatus(SourceState.FAILED, str(R.string.navigation_couldnt_be_checked))

    /** The guidance from all sources together. */
    fun navigation(): NavigationState? {
        val states = all.mapNotNull { source -> safe(source) { source.navigation }?.let { source to it } }
        states.firstOrNull { it.first.isExclusive }?.let { return it.second }
        return mergeNavigation(states.map { it.second })
    }

    fun speedLimit(): Pair<Int, Boolean>? = all.firstNotNullOfOrNull { safe(it) { it.speedLimit } }

    /** The nearest camera any source warns of. */
    fun speedCamera(): SpeedCamera? = all.mapNotNull { safe(it) { it.speedCamera } }
        .minByOrNull { it.metersAway ?: Int.MAX_VALUE }

    private inline fun <T> safe(source: NavigationSource, block: () -> T): T? = try {
        block()
    } catch (t: Throwable) {
        Log.w(TAG, "${source.id} failed", t)
        null
    }
}

/** Each field from the first state that has it. */
fun mergeNavigation(states: List<NavigationState>): NavigationState? {
    if (states.isEmpty()) return null
    return NavigationState(
        metersToTurn = states.firstNotNullOfOrNull { it.metersToTurn },
        maneuver = states.firstNotNullOfOrNull { it.maneuver },
        road = states.firstOrNull { it.road.isNotBlank() }?.road.orEmpty(),
        metersLeft = states.firstNotNullOfOrNull { it.metersLeft },
        minutesLeft = states.firstNotNullOfOrNull { it.minutesLeft },
        icon = states.firstNotNullOfOrNull { it.icon },
        destination = states.firstNotNullOfOrNull { it.destination },
        roundaboutExitAngle = states.firstNotNullOfOrNull { it.roundaboutExitAngle },
        progress = states.firstNotNullOfOrNull { s -> s.progress.takeIf { it != RouteProgress.IDLE } } ?: RouteProgress.IDLE,
        isRoundaboutClockwise = states.firstNotNullOfOrNull { it.isRoundaboutClockwise },
        currentRoad = states.firstOrNull { it.currentRoad.isNotBlank() }?.currentRoad.orEmpty(),
        roundaboutExitNumber = states.firstNotNullOfOrNull { it.roundaboutExitNumber },
        waypoint = states.firstNotNullOfOrNull { it.waypoint },
        isImperial = states.any { it.isImperial },
    )
}

/** The navigation app's notification: Google Maps (patched builds too), OsmAnd and, barely, Waze. */
object NotificationNavigationSource : NavigationSource {
    override val id = "notification"
    override val title: String get() = str(R.string.common_navigation_notification)
    override val provides: String get() = str(R.string.navigation_distance_turn_road_distance_time)

    /** What each arrow picture means, as the user chose and as learned; the engine keeps them in step with the settings. */
    @Volatile
    var icons: Map<Long, Maneuver> = emptyMap()

    @Volatile
    var learnedIcons: Map<Long, Maneuver> = emptyMap()

    override val navigation: NavigationState?
        get() = CanboxNotificationListener.navigation?.withIcon(icons, learnedIcons)

    override val speedLimit: Pair<Int, Boolean>? get() = null

    override fun status(context: Context): SourceStatus {
        if (!CanboxNotificationListener.isGranted(context)) {
            return SourceStatus(SourceState.NEEDS_ACCESS, str(R.string.common_needs_notification_access))
        }
        val seen = CanboxNotificationListener.lastSeen
        return when {
            CanboxNotificationListener.navigation != null -> SourceStatus(SourceState.WORKING, str(R.string.navigation_reading, seen?.app ?: str(R.string.navigation_app)))
            seen != null && CanboxNotificationListener.isGuiding ->
                SourceStatus(SourceState.FAILED, str(R.string.navigation_notification_cant_be_read, seen.app))
            else -> SourceStatus(SourceState.READY, str(R.string.navigation_waiting_navigation_app_guide))
        }
    }

    override fun grantWithShell(context: Context) = CanboxNotificationListener.grantWithShell(context)

    override fun accessIntent(context: Context) = Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
}
