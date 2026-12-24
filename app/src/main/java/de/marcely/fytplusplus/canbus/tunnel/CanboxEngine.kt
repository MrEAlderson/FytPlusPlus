package de.marcely.fytplusplus.canbus.tunnel

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import de.marcely.fytplusplus.canbus.SyuCanbusConnection
import de.marcely.fytplusplus.speedfusion.CanSpeed
import de.marcely.fytplusplus.canbus.raise.FrameAssembler
import de.marcely.fytplusplus.util.DeviceState
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class CanboxStatus {
    OFF,
    CONNECTING,
    /** There is no com.syu.ms. */
    NO_HEAD_UNIT,
    /** The canbus profile set in the head unit's settings doesn't lead to the tunnel. */
    WRONG_PROFILE,
    /** The canbox doesn't answer: stock firmware, or not reachable. */
    NO_ANSWER,
    /** The box answers, but its firmware speaks another protocol version. */
    OLD_FIRMWARE,
    /** The box answers, but the car's bus takes no frames right now. */
    BUS_ASLEEP,
    RUNNING,
}

/** Everything the connection and test screen shows; refreshed while it is open. */
data class CanboxDiagnostics(
    val canbusId: Int? = null,
    val reply: CanboxProtocol.Reply? = null,
    val replyAgeMs: Long? = null,
    /** Commands since the box answered first: sent by the app, and counted by the box. */
    val commandsSent: Int = 0,
    val commandsReceived: Int = 0,
    /** The frames and texts the box was last given, by CAN ID. */
    val data: Map<Int, ByteArray> = emptyMap(),
    val car: CarSnapshot = CarSnapshot(),
    val testing: CanboxExtra? = null,
    /** The last frame seen on the car bus for each ID the lab watches. */
    val watched: Map<Int, WatchedFrame> = emptyMap(),
)

/** A frame of the car bus the lab waits for: its data, when it last came (wall clock) and how often. */
class WatchedFrame(val data: IntArray, val atMillis: Long, val count: Int)

/**
 * Feeds the patched canbox while any [CanboxExtra] is switched on, a test runs or the test screen is
 * open. All work happens on one thread of its own.
 */
@SuppressLint("StaticFieldLeak") // Holds the application context only.
object CanboxEngine : SyuCarConnection.Listener {
    private const val TAG = "CanboxEngine"

    /** Sent by other apps: extra "kmh" or "mph" (0 = no limit). */
    const val ACTION_SPEED_LIMIT = "de.marcely.fytplusplus.CANBOX_SPEED_LIMIT"
    /** Sent by other apps: extra "text" (empty = none). */
    const val ACTION_DESTINATION = "de.marcely.fytplusplus.CANBOX_DESTINATION"

    /** Only the changes of the car's frames: all [watcher] needs, and a light load for the link to the head unit. */
    private val WATCH_SNIFF_MODE = CanboxProtocol.sniffMode(isOn = true, isChangesOnly = true)

    private const val UPDATE_MS = 250L
    /** While the box doesn't answer there is only the hello to send. */
    private const val IDLE_UPDATE_MS = 500L
    /** After an update that failed: it may well fail again. */
    private const val FAILED_UPDATE_MS = 5_000L
    /** Reading what plays copies the cover along with the title, so not with every update. */
    private const val SESSIONS_MS = 1_000L
    private const val BIND_RETRY_MS = 10_000L
    private const val COMMAND_GAP_MS = 8L
    private const val HELLO_MS = 1_000L
    private const val SILENCE_MS = 5_000L
    private const val RESYNC_MS = 10_000L
    private const val CALL_ENDING_MS = 2_000L
    /** How long a speed counts; the canbox's as long as [de.marcely.fytplusplus.speedfusion] keeps it. */
    private const val CAN_SPEED_MS = 30_000L
    private const val GPS_SPEED_MS = 3_000L
    const val TEST_MS = 8_000L

    /** What needs to know which app plays what. */
    private val MEDIA_EXTRAS =
        setOf(CanboxExtra.AUDIO_SOURCE, CanboxExtra.DAB_NAME, CanboxExtra.TRACK_TITLE, CanboxExtra.USB_TITLE)

    private val _status = MutableStateFlow(CanboxStatus.OFF)
    val status: StateFlow<CanboxStatus> = _status.asStateFlow()

    private val _diagnostics = MutableStateFlow(CanboxDiagnostics())
    val diagnostics: StateFlow<CanboxDiagnostics> = _diagnostics.asStateFlow()

    private val handler by lazy { Handler(HandlerThread("canbox").apply { start() }.looper) }

    private var context: Context? = null
    private var connection: SyuCarConnection? = null
    private var hasHeadUnit = false
    private var bindTriedAt = 0L
    private var sessions: List<Pair<String, String>> = emptyList()
    private var sessionsReadAt = 0L
    private var extras: Set<CanboxExtra> = emptySet()
    private var arrows: Map<Maneuver, Int> = emptyMap()
    private var customFrames: List<CustomCanboxFrame> = emptyList()
    /** [MediaSources] ids the user switched off: "radio", "bluetooth" and the packages of media apps. */
    private var disabledMedia: Set<String> = emptySet()
    /** Media apps seen playing, which the settings list. */
    private var seenMedia: Set<String> = emptySet()
    private var icons: Map<Long, Maneuver> = emptyMap()
    private var learnedIcons: Map<Long, Maneuver> = emptyMap()
    private val sender = CanboxSender()
    private val queue = ArrayDeque<CanboxProtocol.Command>()
    private var lastData: Map<Int, ByteArray> = emptyMap()

    private var car = CarSnapshot()
    private val countdown = DistanceCountdown()
    private val stages = TurnStages()
    private var isCountingDown = true
    private var isRoundingDistance = true
    /** The last speed of the canbox and of GPS, each with when it came. */
    private var canSpeed: Pair<Float, Long>? = null
    private var gpsSpeed: Pair<Float, Long>? = null
    private val channelNames = HashMap<Int, String>()
    private var stationName = ""
    private var canbusId: Int? = null
    private var reply: CanboxProtocol.Reply? = null
    /** The box's reply arrives in chunks of about ten bytes; this joins them (only used on [handler]). */
    private val assembler = FrameAssembler()
    private var repliedAt = 0L
    private var helloAt = 0L
    private var resyncAt = 0L
    private var callEndedAt = 0L

    private var isMonitoring = false
    /** [CanboxProtocol.sniffMode] the canbox logger wants; 0 = off. */
    private var loggerSniffMode = 0
    /**
     * What the box is asked for: the logger's wish, else the changes of the car's frames while any extra is
     * on, which [watcher] needs. The box stops sniffing by itself 3 s after the last command, so a stock
     * setup without this app is not touched.
     */
    private var sniffMode = 0
    private val watcher = CarBusWatcher()
    private var testQueue: List<CanboxExtra> = emptyList()
    private var testValues = TestValues()
    private var testUntil = 0L
    /** A test that shows a single direction code instead of a U-turn. */
    private var testDirection: Int? = null

    /** Simulated head unit of the test screen: the extras it sends (with what goes along), and its values. */
    private var simulated: Set<CanboxExtra> = emptySet()
    private var simValues = TestValues()
    /** Frames the user typed by hand, by CAN ID; they replace what would be sent. */
    private var manualFrames: Map<Int, ByteArray> = emptyMap()

    /** The test screen's lab: frames of any ID it sends, and the IDs whose answers it waits for. */
    private var labFrames: Map<Int, ByteArray> = emptyMap()
    private var labWatch: Set<Int> = emptySet()
    private val watched = HashMap<Int, WatchedFrame>()

    private var commandsSent = 0
    private var commandsAtHello = 0
    /** App and box command counts: at the first answer, and at the latest. */
    private var firstCounts = 0 to 0
    private var lastCounts = 0 to 0

    private var isListeningToLocation = false
    private var isReceiving = false

    /** All work goes through here, or [guarded] at least. */
    private fun post(block: () -> Unit) {
        handler.post { guarded(block) }
    }

    /**
     * Runs [block]; a failure must not end the process and everything else that runs in it, least of all
     * again after each restart. The box is told everything anew afterwards.
     *
     * @return whether it went well
     */
    private inline fun guarded(block: () -> Unit): Boolean = try {
        block()
        true
    } catch (e: Exception) {
        Log.e(TAG, "The canbox engine failed; carrying on", e)
        handler.removeCallbacks(drain)
        queue.clear()
        sender.reset()
        false
    }

    /** Matches the engine to the settings: on every process start and settings change. */
    fun apply(context: Context) {
        val appContext = context.applicationContext
        post { sync(appContext) }
    }

    /** While the test screen is open the box is talked to even with nothing ticked. */
    fun setMonitoring(context: Context, monitoring: Boolean) {
        val appContext = context.applicationContext
        post {
            isMonitoring = monitoring
            if (!monitoring) {
                testQueue = emptyList()
                simulated = emptySet()
                manualFrames = emptyMap()
                labFrames = emptyMap()
                labWatch = emptySet()
                watched.clear()
            }
            sync(appContext)
        }
    }

    /**
     * Has the box pass on the frames it receives from the car (see [CanboxProtocol.sniff]). Keeps the
     * box talked to while on; [mode] 0 turns it off.
     */
    fun setSniffer(context: Context, mode: Int) {
        val appContext = context.applicationContext
        post {
            if (mode == loggerSniffMode) return@post
            loggerSniffMode = mode
            sync(appContext)
        }
    }

    /** Shows made up values for each of [tests] in turn, [TEST_MS] each, ticked or not. */
    fun test(context: Context, tests: List<CanboxExtra>, values: TestValues, direction: Int? = null) {
        val appContext = context.applicationContext
        post {
            testQueue = tests
            testValues = values
            testDirection = direction
            testUntil = SystemClock.elapsedRealtime() + TEST_MS
            resendTested()
            sync(appContext)
        }
    }

    /**
     * Sends [extras] from [values] as a real head unit would, until changed or the test screen closes.
     * [manual] frames replace what the extras would send for their ID.
     */
    fun simulate(context: Context, extras: Set<CanboxExtra>, values: TestValues, manual: Map<Int, ByteArray>) {
        val appContext = context.applicationContext
        val effective = extras + extras.flatMap { CanboxTest.companions(it) }
        post {
            val added = effective - simulated
            simulated = effective
            simValues = values
            manualFrames = manual
            sender.resend(added.flatMap { it.ids }.map(CanboxProtocol::slot))
            sync(appContext)
        }
    }

    /**
     * The lab's own frames, kept on the bus until changed or the test screen closes: an ID the box has a
     * data slot for replaces that slot, any other takes a free custom slot. The sniffer runs while [watch]
     * has IDs, and their last frame shows in [CanboxDiagnostics.watched].
     */
    fun lab(context: Context, frames: Map<Int, ByteArray>, watch: Set<Int>) {
        val appContext = context.applicationContext
        post {
            labFrames = frames
            labWatch = watch
            watched.keys.retainAll(watch)
            sync(appContext)
        }
    }

    /** Forgets the answers seen so far, to see whether new ones come. */
    fun clearWatched() {
        post { watched.clear() }
    }

    /** The custom frames were edited: the plan picks them up on its next round. */
    fun notifyCustomFramesChanged() {
        post {
            val ctx = context ?: return@post
            sync(ctx)
        }
    }

    fun stopTest(context: Context) = test(context, emptyList(), TestValues())

    /** Texts and events go out once: a test started again has to send them again. */
    private fun resendTested() {
        val tested = testQueue.firstOrNull() ?: return
        sender.resend(withCompanions(tested).flatMap { it.ids }.map(CanboxProtocol::slot))
    }

    /** The cluster language the user picked; null follows the system's. */
    @Volatile
    private var chosenLanguage: String? = null
    private var pauseOnSleep = true

    private fun sync(appContext: Context) {
        val prefs = PreferenceManager.getInstance(appContext)
        extras = prefs.canboxExtras
        arrows = prefs.canboxArrows
        chosenLanguage = prefs.canboxLanguage
        isCountingDown = prefs.canboxDistanceCountdown
        isRoundingDistance = prefs.canboxDistanceRounding
        if (prefs.canboxPauseOnSleep != pauseOnSleep) {
            pauseOnSleep = prefs.canboxPauseOnSleep
            // Off: what the cluster announced no longer counts; on: it is learned again from the next frame.
            watcher.reset()
            sender.reset()
        }
        customFrames = prefs.canboxCustomFrames
        disabledMedia = prefs.canboxDisabledMedia
        seenMedia = prefs.canboxSeenMedia
        // The user's names beat what was learned from the texts.
        icons = prefs.canboxIcons
        learnedIcons = prefs.canboxLearnedIcons
        val wantedSniff = when {
            loggerSniffMode != 0 -> loggerSniffMode
            extras.isNotEmpty() || labWatch.isNotEmpty() -> WATCH_SNIFF_MODE
            else -> 0
        }
        if (wantedSniff != sniffMode) {
            sniffMode = wantedSniff
            if (reply?.version == CanboxProtocol.VERSION) enqueue(listOf(CanboxProtocol.sniff(wantedSniff)))
        }
        if (extras.isEmpty() && !isMonitoring && testQueue.isEmpty() && sniffMode == 0) stop() else start(appContext)
    }

    private fun start(appContext: Context) {
        context = appContext
        if (connection == null) {
            assembler.reset()
            val created = SyuCarConnection(appContext, this)
            hasHeadUnit = created.connect()
            bindTriedAt = SystemClock.elapsedRealtime()
            sessionsReadAt = 0L
            connection = created
            _status.value = if (hasHeadUnit) CanboxStatus.CONNECTING else CanboxStatus.NO_HEAD_UNIT
            sender.reset()
            watcher.reset()
            reply = null
            helloAt = 0L
            handler.post(update)
        }
        listenToLocation(appContext, needsLocation() && !isParked(appContext))
        receive(appContext, CanboxExtra.SPEED_LIMIT in extras || CanboxExtra.DESTINATION in extras)
        NavigationSources.follow(appContext, isMonitoring || extras.any { it.group == CanboxExtra.Group.NAVIGATION })
    }

    private fun stop() {
        val active = connection ?: run {
            _status.value = CanboxStatus.OFF
            return
        }
        handler.removeCallbacks(update)
        handler.removeCallbacks(drain)
        queue.clear()
        // Takes the texts off the cluster and hands every frame back at once instead of after the
        // box's timeout. Waiting here is fine: nothing else is left to do on this thread.
        if (isProfileRight() && reply?.version == CanboxProtocol.VERSION) {
            val empty = CanboxPlan(emptyMap(), emptyMap(), emptyMap())
            for (command in sender.update(empty) + CanboxProtocol.releaseAll) {
                active.send(command)
                SystemClock.sleep(COMMAND_GAP_MS)
            }
        }
        sender.reset()
        watcher.reset()
        reply = null
        lastData = emptyMap()
        active.disconnect()
        connection = null
        context?.let {
            listenToLocation(it, false)
            receive(it, false)
            NavigationSources.follow(it, false)
        }
        _status.value = CanboxStatus.OFF
        _diagnostics.value = CanboxDiagnostics()
    }

    private fun isProfileRight() = canbusId?.and(0xFFFF) == CanboxProtocol.PROTOCOL

    private val update = object : Runnable {
        override fun run() {
            val isIdle = reply == null && !isMonitoring && testQueue.isEmpty()
            handler.postDelayed(this, if (isIdle) IDLE_UPDATE_MS else UPDATE_MS)
            if (guarded(::update) || connection == null) return
            handler.removeCallbacks(this)
            handler.postDelayed(this, FAILED_UPDATE_MS)
        }

        private fun update() {
            val context = context ?: return
            val now = SystemClock.elapsedRealtime()
            if (!hasHeadUnit && now - bindTriedAt >= BIND_RETRY_MS) {
                bindTriedAt = now
                hasHeadUnit = connection?.connect() == true
            }
            listenToLocation(context, needsLocation() && !isParked(context))

            if (testQueue.isNotEmpty() && now >= testUntil) {
                testQueue = testQueue.drop(1)
                testUntil = now + TEST_MS
                testDirection = null
                resendTested()
                // The last test is over and nothing else needs the connection.
                if (testQueue.isEmpty() && extras.isEmpty() && !isMonitoring && sniffMode == 0) {
                    stop()
                    return
                }
            }
            val snapshot = snapshot(context, now)
            _status.value = work(snapshot, now)
            if (isMonitoring) publish(snapshot, now)
        }
    }

    private fun needsLocation() = CanboxExtra.HEADING in extras || CanboxExtra.TURN_ARROWS in extras

    /**
     * Nobody drives: GPS would only cost power. The display alone doesn't tell, as it can be switched off
     * during a drive; but then the car's bus is awake.
     */
    private fun isParked(context: Context): Boolean =
        DeviceState.isAccOff() || !DeviceState.isScreenOn(context) && reply?.isBusReady != true

    /** What plays and in which app; empty unless something shows it. */
    private fun playingSessions(context: Context, now: Long): List<Pair<String, String>> {
        val isShown = isMonitoring || testQueue.isNotEmpty() || CanboxExtra.withImplied(extras).any { it in MEDIA_EXTRAS }
        if (!isShown) return emptyList()
        if (sessionsReadAt == 0L || now - sessionsReadAt >= SESSIONS_MS) {
            sessionsReadAt = now
            sessions = CanboxNotificationListener.playingSessions(context)
        }
        return sessions
    }

    private fun work(snapshot: CarSnapshot, now: Long): CanboxStatus {
        if (!hasHeadUnit) return CanboxStatus.NO_HEAD_UNIT
        // In other profiles command 4 means something else: say nothing.
        if (!isProfileRight()) {
            queue.clear()
            return if (canbusId == null) CanboxStatus.CONNECTING else CanboxStatus.WRONG_PROFILE
        }
        if (now - helloAt >= HELLO_MS) {
            helloAt = now
            enqueue(listOf(CanboxProtocol.hello))
            commandsAtHello = commandsSent + queue.size
        }
        if (reply != null && now - repliedAt > SILENCE_MS) {
            sender.reset()
            watcher.reset()
            reply = null
            CanboxActivity.note("The canbox stopped answering")
        }
        // Nothing else until a box that understands it has answered.
        val answer = reply ?: return CanboxStatus.NO_ANSWER
        if (answer.version != CanboxProtocol.VERSION) return CanboxStatus.OLD_FIRMWARE

        watcher.onTick(now, answer.isBusReady)?.let(::onBusEvent)
        // The car said that its bus goes to sleep: nothing is sent until it is awake again.
        if (watcher.isSleepAnnounced) return CanboxStatus.BUS_ASLEEP

        // The queue only holds one update at a time, so what it sends is never stale for long.
        if (queue.size <= 1) {
            if (now - resyncAt >= RESYNC_MS) {
                resyncAt = now
                sender.forgetFrames()
            }
            val plan = plan(snapshot)
            enqueue(sender.update(plan))
            if (CanboxActivity.listener != null) sender.sent.forEach(CanboxActivity::report)
            lastData = ((plan.frames + plan.texts + plan.events).mapKeys { CanboxProtocol.SLOT_IDS[it.key] } +
                plan.custom.associate { it.canId to it.data }).toSortedMap()
        }
        return if (answer.isBusReady) CanboxStatus.RUNNING else CanboxStatus.BUS_ASLEEP
    }

    /** The ticked features from the car's state, a tested one from made up values instead. */
    private fun plan(snapshot: CarSnapshot): CanboxPlan {
        val tested = testQueue.firstOrNull()
        val wanted = CanboxExtra.withImplied(extras)
        val live = withSimulation(CanboxPlanner.plan(wanted - withCompanions(tested) - simulated, snapshot, arrows), snapshot)
        val base = if (tested == null) {
            withManual(live)
        } else {
            val codes = arrows + (Maneuver.U_TURN_LEFT to (testDirection ?: ArrowAngle.left(7).direction))
            val test = CanboxPlanner.plan(withCompanions(tested), CanboxTest.snapshot(tested, testValues, snapshot), codes)
            // Arrow codes tried by hand also vary the display type in byte 0.
            if (tested == CanboxExtra.TURN_ARROWS && testDirection != null) {
                test.frames[CanboxProtocol.slot(0x115)]?.set(0, testValues.displayType.toByte())
            }
            withManual(CanboxPlan(live.frames + test.frames, live.texts + test.texts, live.events + test.events))
        }
        return withLab(withCustomFrames(base))
    }

    /** The lab's frames over everything else; IDs without a data slot get the custom slots still free. */
    private fun withLab(plan: CanboxPlan): CanboxPlan {
        if (labFrames.isEmpty()) return plan
        val frames = plan.frames.toMutableMap()
        val custom = plan.custom.filter { it.canId !in labFrames }.toMutableList()
        for ((canId, data) in labFrames) {
            val slot = CanboxProtocol.SLOT_IDS.indexOf(canId)
            if (slot in 0 until CanboxProtocol.DATA_SLOTS) {
                frames[slot] = data.copyOf()
            } else if (custom.size < CanboxProtocol.CUSTOM_SLOTS) {
                custom += CustomSend(canId, data.copyOf())
            }
        }
        return plan.copy(frames = frames, custom = custom)
    }

    /**
     * The user's own frames. An ID the box has a slot for replaces what that slot would send; any other
     * goes to a custom slot (the first [CanboxProtocol.CUSTOM_SLOTS] of them; the same ID twice: the last wins).
     */
    private fun withCustomFrames(plan: CanboxPlan): CanboxPlan {
        val enabled = customFrames.filter { it.enabled && it.isValidId }.associateBy { it.canId }.values
        if (enabled.isEmpty()) return plan
        val frames = plan.frames.toMutableMap()
        val custom = ArrayList<CustomSend>()
        for (frame in enabled) {
            val slot = CanboxProtocol.SLOT_IDS.indexOf(frame.canId)
            if (slot in 0 until CanboxProtocol.DATA_SLOTS) {
                frames[slot] = frame.bytes()
            } else if (custom.size < CanboxProtocol.CUSTOM_SLOTS) {
                custom += CustomSend(frame.canId, frame.bytes())
            }
        }
        return plan.copy(frames = frames, custom = custom)
    }

    private fun withSimulation(live: CanboxPlan, snapshot: CarSnapshot): CanboxPlan {
        if (simulated.isEmpty()) return live
        val sim = CanboxPlanner.plan(simulated, CanboxTest.simulation(simulated, simValues, snapshot), arrows)
        return CanboxPlan(live.frames + sim.frames, live.texts + sim.texts, live.events + sim.events)
    }

    private fun withManual(plan: CanboxPlan): CanboxPlan {
        if (manualFrames.isEmpty()) return plan
        val frames = plan.frames.mapValues { (slot, data) -> manualFrames[CanboxProtocol.SLOT_IDS[slot]]?.copyOf() ?: data }
        return plan.copy(frames = frames)
    }

    /** A test goes out with what the OEM unit sends along with it (see [CanboxTest.companions]). */
    private fun withCompanions(tested: CanboxExtra?): Set<CanboxExtra> =
        if (tested == null) emptySet() else setOf(tested) + CanboxTest.companions(tested)

    private fun publish(snapshot: CarSnapshot, now: Long) {
        val answer = reply
        _diagnostics.value = CanboxDiagnostics(
            canbusId = canbusId,
            reply = answer,
            replyAgeMs = if (answer == null) null else now - repliedAt,
            commandsSent = if (answer == null) 0 else lastCounts.first - firstCounts.first,
            commandsReceived = if (answer == null) 0 else (lastCounts.second - firstCounts.second) and 0xFFFF,
            data = lastData,
            car = snapshot,
            testing = testQueue.firstOrNull(),
            watched = HashMap(watched),
        )
    }

    private fun snapshot(context: Context, now: Long): CarSnapshot {
        val sessions = playingSessions(context, now)
        rememberMedia(context, sessions.map { it.second })
        val playing = sessions.firstOrNull { it.second !in disabledMedia }
        NotificationNavigationSource.icons = icons
        NotificationNavigationSource.learnedIcons = learnedIcons
        DrivebyNavigation.isLeftHandTraffic = car.isLeftHandTraffic
        val received = NavigationSources.navigation()
        val estimated = if (isCountingDown) countdown.apply(received, metersPerSecond(now), now) else received
        val staged = stages.apply(estimated, metersPerSecond(now))
        val navigation = if (!isRoundingDistance) staged
            else staged?.copy(metersToTurn = staged.metersToTurn?.let(::roundedTurnDistance))
        // What another app sends beats Maps' sign.
        val limit = car.speedLimit?.let { it to car.isSpeedLimitMph } ?: NavigationSources.speedLimit()
        // A switched off source is as good as not there.
        val isRadioOff = MediaSources.RADIO in disabledMedia &&
            (car.appId == CarSnapshot.APP_RADIO || car.appId == CarSnapshot.APP_CAR_RADIO)
        val isBluetoothOff = MediaSources.BLUETOOTH in disabledMedia && car.appId == CarSnapshot.APP_BT_AUDIO
        return car.copy(
            appId = if (isRadioOff || isBluetoothOff) CarSnapshot.APP_NONE else car.appId,
            bluetoothTitle = if (isBluetoothOff) "" else car.bluetoothTitle,
            stationName = stationName.ifBlank { channelNames[car.channel].orEmpty() },
            isCallEnding = callEndedAt != 0L && now - callEndedAt < CALL_ENDING_MS,
            language = chosenLanguage ?: Locale.getDefault().language,
            isLanguageChosen = chosenLanguage != null,
            mediaTitle = playing?.first,
            mediaPackage = playing?.second,
            navigation = navigation,
            speedLimit = limit?.first,
            isSpeedLimitMph = limit?.second ?: false,
            speedCamera = NavigationSources.speedCamera(),
        )
    }

    /** The canbox's speed, which also works in tunnels, else GPS's; null while neither is recent. */
    private fun metersPerSecond(now: Long): Float? =
        canSpeed?.takeIf { now - it.second < CAN_SPEED_MS }?.first
            ?: gpsSpeed?.takeIf { now - it.second < GPS_SPEED_MS }?.first

    /** Media apps are listed in the settings once they have played. */
    private fun rememberMedia(context: Context, packages: List<String>) {
        val added = packages.filter { it !in seenMedia }
        if (added.isEmpty()) return
        seenMedia = seenMedia + added
        PreferenceManager.getInstance(context).canboxSeenMedia = seenMedia
    }

    private fun enqueue(commands: List<CanboxProtocol.Command>) {
        if (commands.isEmpty()) return
        val wasIdle = queue.isEmpty()
        queue.addAll(commands)
        if (wasIdle) handler.post(drain)
    }

    private val drain = object : Runnable {
        override fun run() {
            // Neither of these throws: a command that can't be sent counts as not sent.
            val command = queue.removeFirstOrNull() ?: return
            if (connection?.send(command) == true) commandsSent++
            if (queue.isNotEmpty()) handler.postDelayed(this, COMMAND_GAP_MS)
        }
    }

    override fun onUpdate(module: SyuCarConnection.Module, code: Int, ints: IntArray?, strings: Array<String?>?) {
        // The arrays are fresh copies, safe to hand over.
        post { read(module, code, ints, strings) }
    }

    private fun read(module: SyuCarConnection.Module, code: Int, ints: IntArray?, strings: Array<String?>?) {
        val value = ints?.firstOrNull()
        val text = strings?.firstOrNull().orEmpty()
        when (module) {
            SyuCarConnection.Module.MAIN ->
                if (code == SyuCarConnection.UPDATE_APP_ID && value != null) car = car.copy(appId = value)

            SyuCarConnection.Module.RADIO -> when (code) {
                SyuCarConnection.UPDATE_FREQUENCY -> if (value != null && value != car.frequency) {
                    // The old station's name doesn't belong to the new frequency.
                    stationName = ""
                    car = car.copy(frequency = value.takeIf { it > 0 })
                }
                SyuCarConnection.UPDATE_CHANNEL -> if (value != null) car = car.copy(channel = value)
                SyuCarConnection.UPDATE_CHANNEL_NAME -> if (value != null) channelNames[value] = text
                SyuCarConnection.UPDATE_STATION_NAME -> stationName = text
            }

            SyuCarConnection.Module.BLUETOOTH -> when (code) {
                SyuCarConnection.UPDATE_BT_TITLE -> car = car.copy(bluetoothTitle = text)
                SyuCarConnection.UPDATE_PHONE_NAME -> car = car.copy(phoneName = text)
                SyuCarConnection.UPDATE_PHONE_NUMBER -> car = car.copy(phoneNumber = text)
                SyuCarConnection.UPDATE_PHONE_STATE -> if (value != null) {
                    val wasInCall = car.isInCall
                    car = car.copy(phoneState = value)
                    if (wasInCall && !car.isInCall) callEndedAt = SystemClock.elapsedRealtime()
                }
            }

            SyuCarConnection.Module.SOUND ->
                if (code == SyuCarConnection.UPDATE_VOLUME && value != null && value in 0..1000) {
                    car = car.copy(volume = value, volumeMax = maxOf(car.volumeMax, value))
                }

            SyuCarConnection.Module.CANBUS -> when (code) {
                SyuCanbusConnection.UPDATE_CANBUS_ID -> if (value != null) canbusId = value
                SyuCanbusConnection.UPDATE_RAW_FRAME -> {
                    val chunk = ints ?: return
                    // com.syu.ms hands over the serial stream in pieces, a reply is never in one.
                    for (frame in assembler.add(IntArray(chunk.size) { chunk[it] and 0xFF })) {
                        CanSpeed.parse(frame)?.let { canSpeed = it / 3.6f to SystemClock.elapsedRealtime() }
                        val answer = CanboxProtocol.parseReply(frame)
                        if (answer != null) onReply(answer) else CanboxProtocol.parseSniffed(frame)?.let(::onCarFrame)
                    }
                }
            }
        }
    }

    private fun onReply(answer: CanboxProtocol.Reply) {
        val previous = reply
        reply = answer
        repliedAt = SystemClock.elapsedRealtime()
        lastCounts = commandsAtHello to answer.commandsReceived
        if (answer.version != CanboxProtocol.VERSION) return
        if (previous == null) {
            // Starts from a known state: the box may still hold frames of an earlier run, and what the car
            // announced before is no longer known.
            sender.reset()
            watcher.reset()
            firstCounts = lastCounts
            CanboxActivity.note(
                "The canbox answers: tunnel version ${answer.version}, bus " +
                    (if (answer.isBusReady) "ready" else "asleep") + ", ${answer.busKbit} kbit/s",
            )
            // Releasing everything turns the sniffer off as well.
            enqueue(listOfNotNull(CanboxProtocol.releaseAll, CanboxProtocol.sniff(sniffMode).takeIf { sniffMode != 0 }))
            return
        }
        // The box restarted or timed out, or the command got lost.
        if (answer.sniffMode != sniffMode) enqueue(listOf(CanboxProtocol.sniff(sniffMode)))
        watcher.onBusReady(answer.isBusReady, previous.isBusReady)?.let(::onBusEvent)
        if (answer.isBusReady != previous.isBusReady) {
            CanboxActivity.note(if (answer.isBusReady) "The bus is ready" else "The bus fell asleep")
        }
        if (answer.isBusReady && !previous.isBusReady) {
            // The car woke up: its cluster has forgotten the texts.
            sender.resend()
        }
    }

    /** A frame of the car's bus, passed on by the box's sniffer. */
    private fun onCarFrame(frame: CanboxProtocol.RawCanFrame) {
        if (frame.isExtended || frame.isRemote) return
        if (frame.id in labWatch) {
            watched[frame.id] = WatchedFrame(frame.data, System.currentTimeMillis(), (watched[frame.id]?.count ?: 0) + 1)
        }
        // With the setting off the watcher never hears of a sleep announcement (the cluster restart hint stays).
        if (!pauseOnSleep && frame.id == CarBusWatcher.ID_NM_CLUSTER) return
        watcher.onFrame(frame.id, frame.data, SystemClock.elapsedRealtime())?.let(::onBusEvent)
    }

    private fun onBusEvent(event: CarBusWatcher.Event) {
        Log.i(TAG, "Car bus: $event")
        CanboxActivity.note(
            when (event) {
                CarBusWatcher.Event.SLEEP_ANNOUNCED -> "The cluster announced that the bus goes to sleep: sending stops"
                CarBusWatcher.Event.SLEEP_CANCELLED -> "The sleep announcement is over: sending again"
                CarBusWatcher.Event.CLUSTER_STARTED -> "The cluster announced its version: sending the texts again"
            },
        )
        when (event) {
            CarBusWatcher.Event.SLEEP_ANNOUNCED -> {
                // The box gets everything back at once; the sender forgets what it sent, so that all of it
                // goes out again when the bus is back (the cluster has lost the texts by then anyway).
                queue.clear()
                sender.reset()
                if (reply?.version == CanboxProtocol.VERSION) {
                    enqueue(listOfNotNull(CanboxProtocol.releaseAll, CanboxProtocol.sniff(sniffMode).takeIf { sniffMode != 0 }))
                }
            }
            // The sender is empty after a pause: the next update sends everything.
            CarBusWatcher.Event.SLEEP_CANCELLED -> Unit
            CarBusWatcher.Event.CLUSTER_STARTED -> if (reply?.isBusReady == true) sender.resend()
        }
    }

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            // Standing still, GPS has no direction: keep the last one.
            if (location.hasBearing() && location.speed > 1f) car = car.copy(heading = location.bearing)
            car = car.copy(isLeftHandTraffic = DrivingSide.isLeftHand(location.latitude, location.longitude))
            if (location.hasSpeed()) gpsSpeed = location.speed to SystemClock.elapsedRealtime()
        }

        override fun onProviderDisabled(provider: String) {
            car = car.copy(heading = null)
        }

        override fun onProviderEnabled(provider: String) = Unit
    }

    private fun listenToLocation(context: Context, wanted: Boolean) {
        if (wanted == isListeningToLocation) return
        val manager = context.getSystemService(LocationManager::class.java) ?: return
        try {
            if (wanted) {
                manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, locationListener, handler.looper)
            } else {
                manager.removeUpdates(locationListener)
                car = car.copy(heading = null)
            }
            isListeningToLocation = wanted
        } catch (e: SecurityException) {
            Log.w(TAG, "No location access for the heading", e)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "No GPS for the heading", e)
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            try {
                read(intent)
            } catch (e: RuntimeException) {
                // Any app can send these, also with extras that can't be unpacked here.
                Log.w(TAG, "Unreadable broadcast ${intent.action}", e)
            }
        }

        private fun read(intent: Intent) {
            when (intent.action) {
                ACTION_SPEED_LIMIT -> {
                    val isMph = intent.hasExtra("mph")
                    val limit = intent.getIntExtra(if (isMph) "mph" else "kmh", 0)
                    car = car.copy(speedLimit = limit.takeIf { it > 0 }, isSpeedLimitMph = isMph)
                }
                ACTION_DESTINATION ->
                    car = car.copy(destination = intent.getStringExtra("text")?.takeIf { it.isNotBlank() })
            }
        }
    }

    private fun receive(context: Context, wanted: Boolean) {
        if (wanted == isReceiving) return
        if (wanted) {
            val filter = IntentFilter().apply {
                addAction(ACTION_SPEED_LIMIT)
                addAction(ACTION_DESTINATION)
            }
            // Exported: these come from other apps. They can only change a text or a number on the cluster.
            ContextCompat.registerReceiver(context, receiver, filter, null, handler, ContextCompat.RECEIVER_EXPORTED)
        } else {
            context.unregisterReceiver(receiver)
            car = car.copy(speedLimit = null, destination = null)
        }
        isReceiving = wanted
    }
}
