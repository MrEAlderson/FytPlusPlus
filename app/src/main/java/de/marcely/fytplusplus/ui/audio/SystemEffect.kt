package de.marcely.fytplusplus.ui.audio

import android.content.Context
import android.media.audiofx.AudioEffect
import android.util.Log
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.shell.SUExecutor
import de.marcely.fytplusplus.shell.shellQuote
import de.marcely.fytplusplus.util.AppScope
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

sealed interface EngineState {
    data object Off : EngineState
    data object Loading : EngineState
    data object Running : EngineState
    /** @param deEsser,leveler which features had asked for it */
    data class Failed(val reason: String, val deEsser: Boolean, val leveler: Boolean) : EngineState
}

/** What is being done to the audio service. It restarts audio, so nothing else may be asked of it. */
enum class EngineWork { LOADING, UNLOADING }

/**
 * FYT++'s own audio effect (`src/main/cpp`), which runs the [DeEsserMethod]s and [LevelerMethod]s
 * that Android's compressor cannot. Both features share it.
 *
 * The unit's audio service has to load it, which takes root: `assets/deesser_engine.sh` mounts it in
 * and restarts audio. The mount is gone after a reboot and is then set up again on app start. While it
 * runs, [AudioDsp] leaves their work to it.
 */
object SystemEffect {
    private const val TAG = "SystemEffect"
    private const val LIBRARY = "libfytdeess.so"
    private const val SCRIPT = "deesser_engine.sh"
    private const val ROOT_ATTEMPTS = 6
    private const val ROOT_RETRY_MS = 5_000L

    /** The script waits up to 18 s for audio to come back, twice if it has to take the effect out again. */
    private const val SCRIPT_TIMEOUT_MS = 90_000L
    private const val TIMED_OUT = "TIMED_OUT"

    // Must match fytdeess.c.
    private val TYPE = UUID.fromString("09e8ede0-ddde-11db-b4f6-0002a5d5c51b")
    private val IMPLEMENTATION = UUID.fromString("7b1c2a90-5e3d-4c8a-9f21-4d65a0e7c002")
    private const val PARAM_LOW_HZ = 0
    private const val PARAM_HIGH_HZ = 1
    private const val PARAM_STRENGTH = 2
    private const val PARAM_MAX_CUT_DB = 3
    private const val PARAM_METHOD = 4
    private const val PARAM_INTENSITY = 5
    private const val PARAM_SHARPNESS = 6
    private const val PARAM_DEPTH = 7
    private const val PARAM_FILTER = 8
    private const val PARAM_ONLY_REMOVED = 9
    private const val PARAM_LEVEL_ON = 10
    private const val PARAM_LEVEL_AMOUNT = 11
    private const val PARAM_LEVEL_TARGET = 12
    private const val PARAM_LEVEL_BOOST = 13
    private const val PARAM_LEVEL_REACTION = 14
    private const val METHOD_OFF = -1

    private fun deEsserWanted(prefs: PreferenceManager) = prefs.isDeEsserEnabled && prefs.deEsserMethod.needsRoot

    private fun levelerWanted(prefs: PreferenceManager) = prefs.isLevelerEnabled && prefs.levelerMethod.needsRoot

    private fun wanted(prefs: PreferenceManager) = deEsserWanted(prefs) || levelerWanted(prefs)

    private val mutex = Mutex()
    private var effect: AudioEffect? = null

    /**
     * Loading failed for a reason that may be gone next time. The user's methods stay chosen, but it is
     * only tried again when the user asks or the app starts anew: every attempt can restart audio.
     */
    private var isWaitingForUser = false

    private val _state = MutableStateFlow<EngineState>(EngineState.Off)
    val state: StateFlow<EngineState> = _state.asStateFlow()

    private val _isLoaded = MutableStateFlow(false)

    /** The effect is mounted into the audio service, whether it is being used or not. */
    val isLoaded: StateFlow<Boolean> = _isLoaded.asStateFlow()

    private val _work = MutableStateFlow<EngineWork?>(null)

    /** Set while the controls have to wait. */
    val work: StateFlow<EngineWork?> = _work.asStateFlow()

    private val _onlyRemoved = MutableStateFlow(false)

    /** Playing what the method takes away, for testing. Never stored, so it cannot be left on. */
    val onlyRemoved: StateFlow<Boolean> = _onlyRemoved.asStateFlow()

    fun setOnlyRemoved(context: Context, value: Boolean) {
        if (_onlyRemoved.value == value) return
        _onlyRemoved.value = value
        sync(context)
    }

    val isRunning: Boolean get() = _state.value == EngineState.Running

    /**
     * Brings the effect in line with the prefs.
     *
     * @param byUser the user just switched it on, so try again even after an interrupted attempt
     */
    fun sync(context: Context, byUser: Boolean = false) {
        val app = context.applicationContext
        val prefs = PreferenceManager.getInstance(app)
        // Right away, so that a second tap cannot get in before the work starts.
        if (byUser && wanted(prefs) && effect == null) {
            _work.compareAndSet(null, EngineWork.LOADING)
        }
        AppScope.scope.launch(Dispatchers.IO) {
            mutex.withLock {
                try {
                    if (wanted(prefs)) {
                        if (!deEsserWanted(prefs)) _onlyRemoved.value = false
                        if (byUser) isWaitingForUser = false
                        if (!isWaitingForUser) run(app, prefs, byUser)
                    } else {
                        isWaitingForUser = false
                        release()
                        _onlyRemoved.value = false
                        // It can still be loaded from before, also from before an app restart.
                        _isLoaded.value = isKnownToAudio()
                        // Why it was switched off stays readable until the user chooses again.
                        if (byUser || _state.value !is EngineState.Failed) update(app, EngineState.Off)
                    }
                } finally {
                    _work.compareAndSet(EngineWork.LOADING, null)
                }
            }
        }
    }

    /** Takes the effect out of the audio service again, for both features. Restarts audio. */
    fun uninstall(context: Context) {
        if (!_work.compareAndSet(null, EngineWork.UNLOADING)) return
        val app = context.applicationContext
        val prefs = PreferenceManager.getInstance(app)
        prefs.deEsserMethod = DeEsserMethod.SIMPLE
        prefs.levelerMethod = LevelerMethod.SIMPLE
        AppScope.scope.launch(Dispatchers.IO) {
            mutex.withLock {
                try {
                    release()
                    _onlyRemoved.value = false
                    _state.value = EngineState.Off
                    val result = try {
                        script(app, "remove")
                    } catch (e: Exception) {
                        Log.e(TAG, "Could not remove the effect", e)
                        e.message.orEmpty()
                    }
                    if (result == "REMOVED") {
                        _isLoaded.value = false
                    } else {
                        _state.value = EngineState.Failed(str(R.string.system_effect_could_not_unload_reboot_does), true, true)
                    }
                    AudioDsp.rebuild(app)
                } finally {
                    _work.value = null
                }
            }
        }
    }

    private fun isKnownToAudio(): Boolean = try {
        AudioEffect.queryEffects()?.any { it.uuid == IMPLEMENTATION } == true
    } catch (_: Exception) {
        false
    }

    private suspend fun run(context: Context, prefs: PreferenceManager, byUser: Boolean) {
        // Already attached: only the settings changed. Fails if audio was restarted meanwhile.
        effect?.let {
            if (configure(it, prefs)) {
                update(context, EngineState.Running)
                return
            }
            release()
        }

        _work.compareAndSet(null, EngineWork.LOADING)
        _state.value = EngineState.Loading
        // At boot, su can come up after this app.
        var attempt = 1
        while (!SUExecutor.rootImpl.checkPermission()) {
            if (byUser || attempt++ >= ROOT_ATTEMPTS) {
                waitForUser(context, prefs, str(R.string.system_effect_root_access_not_available))
                return
            }
            delay(ROOT_RETRY_MS)
        }

        // Asked every time, even if the effect can be attached already: it may be an older build, and
        // the script makes sure that its watcher runs.
        val result = try {
            val library = extractLibrary(context)
            val force = if (byUser) " force" else ""
            script(context, "install ${shellQuote(library.path)} ${shellQuote(context.packageName)}$force")
        } catch (e: Exception) {
            Log.e(TAG, "Could not install the effect", e)
            "FAILED ${e.message}"
        }
        // After a timeout the script may have got there all the same.
        val isReady = result == "READY" || result == TIMED_OUT && isKnownToAudio()
        if (!isReady) {
            _isLoaded.value = false
            val reason = when {
                result == "INTERRUPTED" -> str(R.string.system_effect_unit_went_down_while_was)
                result == "TRIPPED" -> str(R.string.system_effect_audio_service_kept_restarting_so)
                result.startsWith("UNSUPPORTED ") -> str(R.string.system_effect_not_this_device, result.removePrefix("UNSUPPORTED "))
                result.startsWith("FAILED ") -> str(R.string.system_effect_could_not_load, result.removePrefix("FAILED "))
                else -> null
            }
            when {
                reason != null -> fallBack(context, prefs, reason)
                result == TIMED_OUT -> waitForUser(context, prefs, str(R.string.system_effect_loading_took_too_long))
                else -> waitForUser(context, prefs, str(R.string.system_effect_root_command_failed, result))
            }
            return
        }
        _isLoaded.value = true

        var fx = attach(prefs)
        if (fx == null) {
            // The restart dropped every effect, the equalizer ones included.
            AudioDsp.rebuild(context)
            // The audio system may need a moment after its restart.
            var tries = 0
            do {
                delay(1_000)
                fx = attach(prefs)
            } while (fx == null && ++tries < 5)
        } else {
            AudioDsp.rebuild(context)
        }

        effect = fx
        if (fx != null) update(context, EngineState.Running)
        else fallBack(context, prefs, str(R.string.system_effect_could_not_attach_effect))
    }

    /** Puts the features back on their simple methods and says why. */
    private fun fallBack(context: Context, prefs: PreferenceManager, reason: String) {
        val failed = EngineState.Failed(reason, deEsserWanted(prefs), levelerWanted(prefs))
        prefs.deEsserMethod = DeEsserMethod.SIMPLE
        prefs.levelerMethod = LevelerMethod.SIMPLE
        update(context, failed)
    }

    /** Leaves the methods chosen; until the next attempt the simple ones do the work. */
    private fun waitForUser(context: Context, prefs: PreferenceManager, reason: String) {
        isWaitingForUser = true
        val hint = str(R.string.system_effect_tap_method_again_retry)
        update(context, EngineState.Failed("$reason $hint", deEsserWanted(prefs), levelerWanted(prefs)))
    }

    private fun update(context: Context, state: EngineState) {
        val changed = _state.value != state
        _state.value = state
        // AudioDsp's own stages step aside, or come back.
        if (changed) AudioDsp.apply(context, syncEngine = false)
    }

    private fun attach(prefs: PreferenceManager): AudioEffect? = try {
        // Both are hidden from the SDK.
        val fx = AudioEffect::class.java
            .getConstructor(UUID::class.java, UUID::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .newInstance(TYPE, IMPLEMENTATION, 0, 0)
        if (configure(fx, prefs) && fx.setEnabled(true) == AudioEffect.SUCCESS) {
            fx
        } else {
            fx.release()
            null
        }
    } catch (e: Exception) {
        // The expected outcome while the audio service does not know the effect.
        Log.i(TAG, "Effect not available: ${e.cause ?: e}")
        null
    }

    private fun configure(fx: AudioEffect, prefs: PreferenceManager): Boolean = try {
        val set = AudioEffect::class.java
            .getMethod("setParameter", ByteArray::class.java, ByteArray::class.java)
        listOf(
            PARAM_METHOD to if (deEsserWanted(prefs)) prefs.deEsserMethod.effectId else METHOD_OFF,
            PARAM_INTENSITY to prefs.deBessIntensity,
            PARAM_SHARPNESS to prefs.deBessSharpness,
            PARAM_DEPTH to prefs.deBessDepth,
            PARAM_FILTER to prefs.deBessFilter,
            PARAM_LOW_HZ to prefs.deEsserLowHz,
            PARAM_HIGH_HZ to prefs.deEsserHighHz,
            PARAM_STRENGTH to prefs.deEsserAdaptiveStrength,
            PARAM_MAX_CUT_DB to prefs.deEsserMaxCutDb,
            PARAM_ONLY_REMOVED to if (_onlyRemoved.value) 1 else 0,
            PARAM_LEVEL_AMOUNT to prefs.levelerEvening,
            PARAM_LEVEL_TARGET to prefs.levelerTargetDb,
            PARAM_LEVEL_BOOST to prefs.levelerMaxBoostDb,
            PARAM_LEVEL_REACTION to prefs.levelerReactionSec,
            PARAM_LEVEL_ON to if (levelerWanted(prefs)) 1 else 0
        ).all { (id, value) -> set.invoke(fx, bytes(id), bytes(value)) == AudioEffect.SUCCESS } &&
            fx.hasControl()
    } catch (e: Exception) {
        Log.w(TAG, "Could not set up the effect: ${e.cause ?: e}")
        false
    }

    private fun bytes(value: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.nativeOrder()).putInt(value).array()

    private fun release() {
        effect?.let {
            try { it.setEnabled(false) } catch (_: Exception) {}
            try { it.release() } catch (_: Exception) {}
        }
        effect = null
    }

    /** An asset, see build.gradle.kts. */
    private fun extractLibrary(context: Context): File {
        val target = File(context.filesDir, LIBRARY)
        context.assets.open(LIBRARY).use { input -> target.outputStream().use { input.copyTo(it) } }
        return target
    }

    /** @return the result line the script printed last, or what went wrong */
    private fun script(context: Context, arguments: String): String {
        val script = File(context.filesDir, SCRIPT)
        context.assets.open(SCRIPT).use { input -> script.outputStream().use { input.copyTo(it) } }
        // In a shell of its own, or every other root command would wait until audio is back.
        val result = SUExecutor.rootImpl.execute(
            "nsenter -t 1 -m sh ${shellQuote(script.path)} $arguments",
            timeoutMs = SCRIPT_TIMEOUT_MS, isolated = true
        )
        Log.i(TAG, "$SCRIPT $arguments: ${result.exitCode} ${result.stdout} ${result.stderr}")
        if (result.isTimedOut) return TIMED_OUT
        return result.stdout.trim().lines().last().ifBlank { result.stderr }
    }
}
