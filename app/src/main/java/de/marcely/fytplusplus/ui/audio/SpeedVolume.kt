package de.marcely.fytplusplus.ui.audio

import android.content.Context
import android.provider.Settings
import de.marcely.fytplusplus.canbus.SyuSpeedVolumeConnection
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

data class SpeedVolumeState(
    /** Null until the head unit reported one. */
    val speedKmh: Int? = null,
    /** Knob steps currently added. */
    val addedSteps: Int = 0,
    val isUnavailable: Boolean = false,
    /** The firmware's own speed compensation was switched off in favour of this one. */
    val replacesStock: Boolean = false
)

/**
 * Raises the head unit's real volume with the speed (see [SpeedCurve]), so it works for every
 * source. Runs while the process lives, which [de.marcely.fytplusplus.util.AccListenerService] sees
 * to. What was added is stored, so a restarted process takes it back out again.
 */
object SpeedVolume {
    private const val STEP_MS = 800L

    private var connection: SyuSpeedVolumeConnection? = null
    private var ticker: Job? = null
    private var stepper = SpeedVolumeStepper()
    private var curve = SpeedCurve()
    private var preferences: PreferenceManager? = null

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
            _state.value.speedKmh?.let { stepper.onSpeed(curve, it) }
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
        _state.value = SpeedVolumeState(addedSteps = stepper.applied, replacesStock = prefs.speedVolumeStockLevel > 0)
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

    @Synchronized
    private fun step() {
        stepper.next()?.let { connection?.setVolume(it) }
    }

    private val listener = object : SyuSpeedVolumeConnection.Listener {
        override fun onSpeed(kmh: Int): Unit = synchronized(this@SpeedVolume) {
            if (connection == null) return
            stepper.onSpeed(curve, kmh)
            _state.update { it.copy(speedKmh = kmh) }
        }

        override fun onVolume(volume: Int) {
            synchronized(this@SpeedVolume) {
                if (connection == null) return
                stepper.onVolume(volume)
                preferences?.speedVolumeAdded = stepper.applied
                _state.update { it.copy(addedSteps = stepper.applied) }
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
