package de.marcely.fytplusplus.canbus.tunnel

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.util.Log
import androidx.core.content.ContextCompat
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.util.str

/**
 * Follows the guidance of the Maps on Driveby Auto's car screen, as Driveby Auto gets it the way Android
 * Auto does. Unlike the notification it names the kind of turn, the destination and the speed limit.
 * Driveby Auto offers it to any app that holds [PERMISSION]; this subscribes to it. Maps on its own
 * screen is read by the other sources.
 */
object DrivebyNavigation : NavigationSource {
    private const val TAG = "DrivebyNavigation"

    const val PERMISSION = "de.marcely.testauto.permission.NAVIGATION"
    private const val ACTION = "de.marcely.testauto.action.NAVIGATION"
    private const val MSG_SUBSCRIBE = 1
    private const val MSG_STATE = 3
    /** Before binding anew after Driveby Auto was updated or stopped. */
    private const val REBIND_MS = 5_000L

    enum class Access {
        /** No Driveby Auto, or one that doesn't offer its guidance yet. */
        UNAVAILABLE,
        NOT_ALLOWED,
        ALLOWED,
    }

    override val id = "driveby_auto"
    override val title = "Driveby Auto"
    override val provides: String get() = str(R.string.driveby_navigation_everything_android_auto_gets_kind)
    override val isExclusive = true

    /** Whether traffic drives on the left where the car is; kept in step by [CanboxEngine]. */
    @Volatile
    var isLeftHandTraffic: Boolean = false

    @Volatile
    private var lastValues: Map<String, Any?>? = null

    /** What the last "through the roundabout" said, for the "leave it" that follows. */
    private var roundabout: Map<String, Any?>? = null

    /** The guidance under way; null while there is none. */
    @Volatile
    var state: NavigationState? = null
        private set

    override val navigation: NavigationState?
        get() = lastValues?.let { drivebyState(it, isLeftHandTraffic) } ?: state

    /** The limit Maps' sign shows, and whether in mph; null while it shows none. */
    @Volatile
    override var speedLimit: Pair<Int, Boolean>? = null
        private set

    /** Why Driveby Auto can't read Maps, as it says; null while it can. */
    @Volatile
    var error: String? = null
        private set
    @Volatile
    var isConnected = false
        private set

    // Only touched on the main thread.
    private val main = Handler(Looper.getMainLooper())
    private var connection: ServiceConnection? = null
    private var context: Context? = null
    private var isWanted = false

    private val incoming = Messenger(Handler(Looper.getMainLooper()) { message ->
        if (message.what == MSG_STATE && isWanted) {
            // A newer Driveby Auto may send what this one doesn't know: never a crash.
            try {
                val received = message.data.toMap()
                roundabout = roundaboutToKeep(roundabout, received)
                val values = withRoundabout(received, roundabout)
                lastValues = values
                state = drivebyState(values, isLeftHandTraffic)
                speedLimit = drivebySpeedLimit(values)
                error = values["error"] as? String
            } catch (t: Throwable) {
                Log.w(TAG, "Driveby Auto's state can't be read", t)
                lastValues = null
                roundabout = null
                state = null
                speedLimit = null
                error = str(R.string.driveby_navigation_data_cant_be_read_update)
            }
        }
        true
    })

    @Suppress("DEPRECATION") // The only way to read a value without knowing its type.
    private fun Bundle.toMap(): Map<String, Any?> = keySet().associateWith { get(it) }

    fun access(context: Context): Access = when {
        service(context) == null -> Access.UNAVAILABLE
        ContextCompat.checkSelfPermission(context, PERMISSION) != PackageManager.PERMISSION_GRANTED -> Access.NOT_ALLOWED
        else -> Access.ALLOWED
    }

    override fun status(context: Context): SourceStatus = when (access(context)) {
        Access.UNAVAILABLE -> SourceStatus(SourceState.UNAVAILABLE, str(R.string.driveby_navigation_not_installed_or_too_old))
        Access.NOT_ALLOWED -> SourceStatus(SourceState.NEEDS_ACCESS, str(R.string.driveby_navigation_needs_route_guidance_permission))
        Access.ALLOWED -> when {
            error != null -> SourceStatus(SourceState.FAILED, error!!)
            !isConnected -> SourceStatus(SourceState.READY, str(R.string.common_not_connected))
            state != null || speedLimit != null -> SourceStatus(SourceState.WORKING, str(R.string.driveby_navigation_reading_maps_car_screen))
            else -> SourceStatus(SourceState.READY, str(R.string.driveby_navigation_waiting_maps_car_screen))
        }
    }

    override fun accessIntent(context: Context): Intent =
        Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(android.net.Uri.fromParts("package", context.packageName, null))

    /** Blocking (shell I/O). */
    override fun grantWithShell(context: Context): Boolean {
        val result = SUExecutor.execute("pm grant ${context.packageName} $PERMISSION")
        if (!result.isSuccess) Log.w(TAG, "pm grant failed: exit=${result.exitCode} ${result.stderr}")
        return result.isSuccess
    }

    @Volatile private var lookedUp: Pair<Long, ComponentName?>? = null

    /** Asked often by the screens: looked up twice a minute at most. */
    private fun service(context: Context): ComponentName? {
        val now = android.os.SystemClock.elapsedRealtime()
        lookedUp?.let { (at, value) -> if (now - at < 30_000L) return value }
        val value = context.packageManager.queryIntentServices(Intent(ACTION), 0)
            .firstOrNull()?.serviceInfo
            ?.let { ComponentName(it.packageName, it.name) }
        lookedUp = now to value
        return value
    }

    /** Subscribes while [wanted]. Cheap to repeat; does nothing without Driveby Auto or the permission. */
    override fun follow(context: Context, wanted: Boolean) {
        val app = context.applicationContext
        main.post {
            this.context = app
            isWanted = wanted
            try {
                if (wanted) bind() else unbind()
            } catch (t: Throwable) {
                Log.w(TAG, "Following Driveby Auto failed", t)
                error = str(R.string.driveby_navigation_couldnt_connect, t.javaClass.simpleName)
            }
        }
    }

    private fun bind() {
        val context = context ?: return
        if (connection != null || access(context) != Access.ALLOWED) return
        val component = service(context) ?: return
        val created = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                val subscribe = Message.obtain(null, MSG_SUBSCRIBE).apply { replyTo = incoming }
                try {
                    Messenger(binder).send(subscribe)
                    isConnected = true
                } catch (e: RemoteException) {
                    Log.w(TAG, "Subscribing failed", e)
                }
            }

            override fun onServiceDisconnected(name: ComponentName) {
                // Android binds it again by itself.
                isConnected = false
                lastValues = null
                state = null
                speedLimit = null
            }

            override fun onBindingDied(name: ComponentName) {
                unbind()
                main.postDelayed({ if (isWanted) bind() }, REBIND_MS)
            }
        }
        val bound = try {
            context.bindService(Intent(ACTION).setComponent(component), created, Context.BIND_AUTO_CREATE)
        } catch (e: SecurityException) {
            Log.w(TAG, "Not allowed to bind Driveby Auto", e)
            false
        }
        if (bound) connection = created
    }

    private fun unbind() {
        connection?.let { runCatching { context?.unbindService(it) } }
        connection = null
        isConnected = false
        lastValues = null
        roundabout = null
        state = null
        speedLimit = null
        error = null
    }
}

private val ROUNDABOUT_KEYS = listOf("turnAngle", "turnNumber", "roundaboutClockwise")

/**
 * Maps says which exit to take only on the way to a roundabout (turn event 13). Inside it the event becomes 12,
 * "leave it", without angle or number. [kept] is what [values] leaves to remember for that.
 */
fun roundaboutToKeep(kept: Map<String, Any?>?, values: Map<String, Any?>): Map<String, Any?>? = when {
    values["active"] != true || values["rerouting"] == true -> null
    values["turnEvent"] == 13 -> ROUNDABOUT_KEYS.filter { it in values }.associateWith { values[it] }
    values["turnEvent"] == 12 -> kept
    else -> null
}

/** [values] with the [kept] exit filled in while leaving that roundabout. */
fun withRoundabout(values: Map<String, Any?>, kept: Map<String, Any?>?): Map<String, Any?> =
    if (values["turnEvent"] == 12 && kept != null) values + kept else values

/** The limit Maps' sign shows, guiding or not; null while there is none. */
fun drivebySpeedLimit(values: Map<String, Any?>): Pair<Int, Boolean>? {
    val limit = values["speedLimit"] as? Int ?: return null
    return if (limit > 0) limit to (values["speedLimitMph"] == true) else null
}

/**
 * Driveby Auto's state as FYT++ uses it. Null while nothing is guiding, or before the first turn is
 * known (unless rerouting), so that the notification is read instead. The keys are those of its NavigationService.
 */
fun drivebyState(values: Map<String, Any?>, isLeftHand: Boolean = false): NavigationState? {
    if (values["active"] != true) return null
    val progress = when {
        values["preparing"] == true -> RouteProgress.PREPARING
        values["calculating"] == true -> RouteProgress.CALCULATING
        values["rerouting"] == true -> RouteProgress.REROUTING
        else -> RouteProgress.IDLE
    }
    val event = values["turnEvent"] as? Int
    if (event == null && progress == RouteProgress.IDLE) return null
    val side = values["turnSide"] as? Int ?: 0
    val isRoundabout = event in 11..13
    return NavigationState(
        metersToTurn = (values["meters"] as? Int)?.takeIf { it >= 0 },
        maneuver = event?.let { drivebyManeuver(it, side, isLeftHand) },
        road = (values["road"] as? String)?.trim().orEmpty(),
        metersLeft = (values["metersLeft"] as? Int)?.takeIf { it >= 0 },
        minutesLeft = (values["secondsLeft"] as? Number)?.toLong()?.takeIf { it >= 0 }?.let { ((it + 30) / 60).toInt() },
        destination = (values["destination"] as? String)?.trim()?.takeIf { it.isNotEmpty() },
        roundaboutExitAngle = if (isRoundabout) (values["turnAngle"] as? Int)?.takeIf { it in 1..360 } else null,
        // Only event 13 carries the traffic side in turnSide (see Maps); a Driveby Auto that knows better says so.
        isRoundaboutClockwise = if (!isRoundabout) null else values["roundaboutClockwise"] as? Boolean
            ?: if (event == 13) when (side) { 1 -> true; 2 -> false; else -> null } else null,
        // Android Auto's distance units 4..7 are miles, feet and yards.
        isImperial = (values["distanceUnit"] as? Int) in 4..7,
        progress = progress,
        currentRoad = (values["currentRoad"] as? String)?.trim().orEmpty(),
        roundaboutExitNumber = if (isRoundabout) (values["turnNumber"] as? Int)?.takeIf { it > 0 } else null,
        waypoint = (values["waypoint"] as? Int)?.takeIf { it in 1..4 },
    )
}

/** Android Auto's turn event and side (1 left, 2 right) as one of the arrows the car can show. */
fun drivebyManeuver(event: Int, side: Int, isLeftHand: Boolean = false): Maneuver? {
    fun sided(left: Maneuver, right: Maneuver, neither: Maneuver?) = when (side) {
        1 -> left
        2 -> right
        else -> neither
    }
    return when (event) {
        // Depart, a new road name, straight on.
        1, 2, 14 -> Maneuver.STRAIGHT
        16, 17 -> Maneuver.FERRY
        3 -> sided(Maneuver.SLIGHT_LEFT, Maneuver.SLIGHT_RIGHT, Maneuver.STRAIGHT)
        4 -> sided(Maneuver.LEFT, Maneuver.RIGHT, null)
        5 -> sided(Maneuver.SHARP_LEFT, Maneuver.SHARP_RIGHT, null)
        6 -> sided(Maneuver.U_TURN_LEFT, Maneuver.U_TURN_RIGHT, if (isLeftHand) Maneuver.U_TURN_RIGHT else Maneuver.U_TURN_LEFT)
        // Ramps, forks and merges: the side is which way to keep.
        7 -> sided(Maneuver.SLIGHT_LEFT, Maneuver.SLIGHT_RIGHT, Maneuver.MERGE)
        8 -> sided(Maneuver.EXIT_LEFT, Maneuver.EXIT_RIGHT, Maneuver.STRAIGHT)
        9 -> sided(Maneuver.FORK_LEFT, Maneuver.FORK_RIGHT, Maneuver.STRAIGHT)
        10 -> sided(Maneuver.SLIGHT_LEFT, Maneuver.SLIGHT_RIGHT, Maneuver.MERGE)
        11, 12, 13 -> Maneuver.ROUNDABOUT
        19 -> sided(Maneuver.ARRIVE_LEFT, Maneuver.ARRIVE_RIGHT, Maneuver.ARRIVE)
        else -> null
    }
}
