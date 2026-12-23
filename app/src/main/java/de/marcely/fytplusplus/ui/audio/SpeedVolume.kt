package de.marcely.fytplusplus.ui.audio

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import de.marcely.fytplusplus.canbus.CarSpeedConnection
import de.marcely.fytplusplus.canbus.SyuSpeedVolumeConnection
import de.marcely.fytplusplus.smoothvolume.SmoothState
import de.marcely.fytplusplus.smoothvolume.SmoothVolumeLink
import de.marcely.fytplusplus.util.AppScope
import de.marcely.fytplusplus.util.PreferenceManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

data class SpeedVolumeState(
    /** Null as long as there is none from the wanted source. */
    val speedKmh: Int? = null,
    val source: SpeedSource = SpeedSource.GPS,
    /** The car reports a speed, but one that doesn't fit GPS. */
    val isCarIgnored: Boolean = false,
    /** Knob steps currently added by turning the volume up. */
    val addedSteps: Int = 0,
    /** What is added on top of that inside the sound driver, which the volume does not show. */
    val smoothSteps: Float = 0f,
    /** Null while enhanced smoothness is off. */
    val smooth: SmoothState? = null,
    val isUnavailable: Boolean = false,
    /** The firmware's own speed compensation was switched off in favour of this one. */
    val replacesStock: Boolean = false
)

/**
 * Raises the head unit's real volume with the speed (see [SpeedCurve]), so it works for every
 * source. Runs while the process lives, which [de.marcely.fytplusplus.util.AccListenerService] sees
 * to. What was added is stored, so a restarted process takes it back out again.
 *
 * The speed is the car's own where the canbox reports it, else the one from GPS, see [SpeedPicker].
 *
 * The volume only knows whole steps. With enhanced smoothness, [SmoothVolumeLink] adds the exact value inside the
 * firmware's sound driver instead. Whenever that is not possible, the steps take over.
 */
object SpeedVolume {
    private const val STEP_MS = 800L

    private var connection: SyuSpeedVolumeConnection? = null
    private var carConnection: CarSpeedConnection? = null
    private var ticker: Job? = null
    private var picker = SpeedPicker()
    private var picked: SpeedPicker.Pick? = null

    /** False until the first speed: until then, what the last process added is left alone. */
    private var hadSpeed = false
    private var stepper = SpeedVolumeStepper()
    private var curve = SpeedCurve()
    private var preferences: PreferenceManager? = null
    private var smooth: SmoothVolumeLink? = null

    private val _state = MutableStateFlow(SpeedVolumeState())
    val state: StateFlow<SpeedVolumeState> = _state.asStateFlow()

    /** Starts, updates or stops according to the preferences. */
    @Synchronized
    fun apply(context: Context) {
        val prefs = PreferenceManager.getInstance(context)
        preferences = prefs
        curve = prefs.speedCurve
        if (prefs.isSpeedVolumeEnabled) start(context, prefs) else stop(prefs)
    }

    private fun start(context: Context, prefs: PreferenceManager) {
        if (connection != null) {
            applySmooth(context, prefs)
            applyMode(context, prefs)
            follow()
            return
        }
        // After a reboot the unit starts from its own volume, with nothing of ours in it.
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
        if (prefs.speedVolumeBoot != boot) {
            prefs.speedVolumeBoot = boot
            prefs.speedVolumeAdded = 0
        }
        stepper = SpeedVolumeStepper(prefs.speedVolumeAdded)
        val link = SyuSpeedVolumeConnection(context, listener)
        if (!link.connect()) {
            _state.value = SpeedVolumeState(isUnavailable = true)
            return
        }
        connection = link
        picker = SpeedPicker()
        picked = null
        hadSpeed = false
        _state.value = SpeedVolumeState(addedSteps = stepper.applied, replacesStock = prefs.speedVolumeStockLevel > 0)
        applySmooth(context, prefs)
        applyMode(context, prefs)
        ticker = AppScope.scope.launch {
            while (isActive) {
                delay(STEP_MS)
                step()
            }
        }
    }

    private fun stop(prefs: PreferenceManager) {
        val link = connection ?: return
        ticker?.cancel()
        ticker = null
        carConnection?.disconnect()
        carConnection = null
        smooth?.close()
        smooth = null
        val volume = stepper.volume
        if (volume != null && !stepper.isMuted && stepper.applied > 0) {
            link.setVolume((volume - stepper.applied).coerceAtLeast(0))
        }
        prefs.speedVolumeAdded = 0
        if (prefs.speedVolumeStockLevel > 0) {
            link.setStockLevel(prefs.speedVolumeStockLevel)
            prefs.speedVolumeStockLevel = 0
        }
        link.disconnect()
        connection = null
        _state.value = SpeedVolumeState()
        AudioDsp.onSpeedVolumeChanged()
    }

    private fun applyMode(context: Context, prefs: PreferenceManager) {
        picker.mode = prefs.speedVolumeMode
        val needsCar = picker.mode != SpeedMode.GPS
        if (needsCar && carConnection == null) {
            carConnection = CarSpeedConnection(context, carListener).also { it.connect() }
        } else if (!needsCar) {
            carConnection?.disconnect()
            carConnection = null
            picker.forgetCar()
        }
        pickSpeed()
    }

    private fun applySmooth(context: Context, prefs: PreferenceManager) {
        if (prefs.isSpeedVolumeSmooth == (smooth != null)) return
        if (smooth == null) {
            _state.update { it.copy(smooth = SmoothState.CONNECTING) }
            lateinit var link: SmoothVolumeLink
            link = SmoothVolumeLink(context) { onSmoothState(link, it) }
            smooth = link
            link.open()
        } else {
            smooth?.close()
            smooth = null
            _state.update { it.copy(smooth = null, smoothSteps = 0f) }
        }
    }

    @Synchronized
    private fun onSmoothState(link: SmoothVolumeLink, state: SmoothState) {
        // One that was still on its way when the link was closed.
        if (smooth !== link) return
        _state.update { it.copy(smooth = state) }
        follow()
    }

    /** Brings what is added in line with the speed, on one of the two ways. */
    private fun follow() {
        if (!hadSpeed) return
        // Without a speed, nothing is added.
        val speed = picked?.kmh ?: 0f
        val link = smooth
        if (link == null || _state.value.smooth != SmoothState.ACTIVE) {
            stepper.onSpeed(curve, speed.roundToInt())
            link?.setSteps(0f)
            _state.update { it.copy(smoothSteps = 0f) }
            return
        }
        // Steps from before are taken out one by one, while the driver makes up for them.
        stepper.release()
        val steps = (curve.stepsAt(speed) - stepper.applied).coerceAtLeast(0f)
        link.setSteps(steps)
        _state.update { it.copy(smoothSteps = steps) }
    }

    private fun pickSpeed() {
        val pick = picker.pick(SystemClock.elapsedRealtime())
        if (pick == picked && picker.isCarIgnored == _state.value.isCarIgnored) return
        picked = pick
        if (pick != null) hadSpeed = true
        _state.update {
            it.copy(speedKmh = pick?.kmh?.roundToInt(), source = pick?.source ?: it.source, isCarIgnored = picker.isCarIgnored)
        }
        follow()
    }

    @Synchronized
    private fun step() {
        // The car's speed may have gone silent.
        pickSpeed()
        stepper.next()?.let { connection?.setVolume(it) }
    }

    private val carListener = object : CarSpeedConnection.Listener {
        override fun onCarSpeed(kmh: Float?): Unit = synchronized(this@SpeedVolume) {
            if (connection == null) return
            picker.onCar(kmh, SystemClock.elapsedRealtime())
            pickSpeed()
        }

        override fun onCanboxChanged(): Unit = synchronized(this@SpeedVolume) {
            picker.forgetCar()
            pickSpeed()
        }
    }

    private val listener = object : SyuSpeedVolumeConnection.Listener {
        override fun onSpeed(kmh: Int): Unit = synchronized(this@SpeedVolume) {
            if (connection == null) return
            picker.onGps(kmh, SystemClock.elapsedRealtime())
            pickSpeed()
        }

        override fun onVolume(volume: Int) {
            synchronized(this@SpeedVolume) {
                if (connection == null) return
                stepper.onVolume(volume)
                preferences?.speedVolumeAdded = stepper.applied
                _state.update { it.copy(addedSteps = stepper.applied) }
                if (_state.value.smooth == SmoothState.ACTIVE) follow()
            }
            // Outside the lock: the DSP has its own.
            AudioDsp.onSpeedVolumeChanged()
        }

        override fun onMute(isMuted: Boolean): Unit = synchronized(this@SpeedVolume) {
            stepper.isMuted = isMuted
        }

        override fun onStockLevel(level: Int): Unit = synchronized(this@SpeedVolume) {
            val link = connection ?: return
            if (level <= 0) return
            preferences?.speedVolumeStockLevel = level
            link.setStockLevel(0)
            _state.update { it.copy(replacesStock = true) }
        }
    }
}
