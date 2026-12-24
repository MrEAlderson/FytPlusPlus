package de.marcely.fytplusplus.ui.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.canbus.SyuSoundConnection
import de.marcely.fytplusplus.util.AppScope
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.max

/**
 * How much the leveler evens out. Louder than [thresholdDb] the level is divided down by [ratio];
 * [makeupDb] then lifts everything, which is what raises the quiet passages. Anything louder than a
 * normal quiet passage comes out no louder than it went in.
 *
 * @param strength what is stored in the preferences
 */
enum class LevelerAmount(
    @param:StringRes private val titleRes: Int,
    @param:StringRes private val summaryRes: Int,
    val strength: Int,
    val thresholdDb: Float,
    val ratio: Float,
    val makeupDb: Float
) {
    LIGHT(R.string.audio_dsp_light, R.string.audio_dsp_takes_edge_off_big_jumps, 25, -18f, 1.7f, 2f),
    MEDIUM(R.string.audio_dsp_medium, R.string.audio_dsp_noticeably_steadier_level_driving, 50, -22f, 2.5f, 4f),
    STRONG(R.string.audio_dsp_strong, R.string.audio_dsp_nearly_constant_level_loud_roads, 85, -26f, 4f, 6f);

    val title: String get() = str(titleRes)
    val summary: String get() = str(summaryRes)

    /** The gain applied to a steady signal of [levelDb]. */
    fun gainDb(levelDb: Float): Float =
        makeupDb - (levelDb - thresholdDb).coerceAtLeast(0f) * (1f - 1f / ratio)

    companion object {
        fun of(strength: Int) = when {
            strength < 34 -> LIGHT
            strength < 67 -> MEDIUM
            else -> STRONG
        }
    }
}

/**
 * Experimental car-tuned audio post-processing, attached to the **global output mix** (session 0) so
 * it applies to everything the head unit plays (media, and the optical output when that is a tap of
 * the mix — see the de-esser feature for the pass-through caveat).
 *
 * All processors share **one** [DynamicsProcessing] instance, because that engine gives a single,
 * defined signal chain — `InputGain → PreEQ → MBC → PostEQ → Limiter` — which is exactly what we want
 * and avoids stacking several global effects with undefined order. The stages are always present and
 * sit at transparent settings until a feature turns them on:
 *
 *  - **MBC** (3 bands: low / sibilance / high): the **de-esser**, fast compression on the sibilance
 *    band only. The other two bands are always transparent.
 *  - **PostEQ** ([LOUDNESS_BANDS]): the **loudness compensation**, a volume-linked bass and treble
 *    lift that slopes off towards the middle and fades to flat as the volume rises. It cannot clip:
 *    every band is lowered by the largest boost, so relative to the rest bass and treble rise, in
 *    absolute terms the rest drops. It sits after the MBC so the de-esser still sees the original.
 *  - **Limiter**: the **leveler**. This stage is the engine's one broadband compressor with make-up
 *    gain, so leveling changes the level and not the tonal balance. Its detector follows the average
 *    level of a block, not sample peaks.
 *
 * InputGain and PreEQ are unused.
 *
 * The engine runs at the mixer rate (48 kHz on this unit — the primary output has no higher profile),
 * so there is no 96 kHz Android path: processing and true-96 kHz optical are mutually exclusive here.
 *
 * Why DynamicsProcessing and not something else: it is the only AOSP output effect flexible enough
 * for all three jobs (multiband comp + limiter + parametric EQ), and `libdynproc.so` is present in
 * `/vendor/lib64/soundfx`. `LoudnessEnhancer` is a cruder single AGC; the bundle EQ/bassboost are
 * coarser than this parametric EQ. What this engine cannot do runs in [SystemEffect], a native
 * effect of our own that needs root. See each feature's help for tuning.
 *
 * Needs only [android.Manifest.permission.MODIFY_AUDIO_SETTINGS]; no root. Attaching to the global
 * session can be refused on a locked-down build — [lastError] then holds the reason. Nothing is
 * written to firmware; disabling every processor releases the effect. The live instance is held here
 * (a global effect dies with the process, which [de.marcely.fytplusplus.util.AccListenerService]
 * therefore keeps alive) and re-applied on cold start / wake.
 *
 * Only the frequency-resolution variant of the engine exists in AOSP; asking for the time-resolution
 * one creates no engine, so it is not offered.
 */
object AudioDsp {
    private const val TAG = "AudioDsp"

    /** AUDIO_SESSION_OUTPUT_MIX — the global output mix. */
    private const val GLOBAL_SESSION = 0
    private const val CHANNELS = 2

    // MBC band split points (Hz): low | sibilance | high. Only the middle band de-esses. The two
    // inner split points are the user's sibilance range (deEsserLowHz / deEsserHighHz); the default
    // 5–12 kHz covers hard "s" and the "t"/"ts" burst (as in "time"), which reach well above 9 kHz.
    private const val TOP = 20000f

    // De-esser timing.
    private const val DEESS_ATTACK_MS = 1.0f
    private const val DEESS_RELEASE_MS = 45.0f
    // Leveler timing (slow, so that it follows passages and not single beats).
    private const val LEVEL_ATTACK_MS = 20.0f
    private const val LEVEL_RELEASE_MS = 500.0f
    private const val KNEE_DB = 6.0f

    // Largest loudness boost, at full strength and silence.
    private const val MAX_BASS_DB = 10f
    private const val MAX_TREBLE_DB = 5f

    /** Not part of the public SDK, but sent to registered receivers on every volume change. */
    private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"

    /** One PostEQ band, up to [cutoffHz]; the weights say how much of the bass / treble boost it gets. */
    private class Band(val cutoffHz: Float, val bass: Float = 0f, val treble: Float = 0f)

    // The engine's bins are about 94 Hz wide, so each of the low bands is one bin.
    private val LOUDNESS_BANDS = listOf(
        Band(100f, bass = 1f),
        Band(200f, bass = 0.8f),
        Band(300f, bass = 0.55f),
        Band(400f, bass = 0.3f),
        Band(5000f),
        Band(7000f, treble = 0.35f),
        Band(9000f, treble = 0.65f),
        Band(TOP, treble = 1f)
    )

    @Volatile
    private var dp: DynamicsProcessing? = null

    @Volatile
    private var appContext: Context? = null

    // Loudness volume source: the MCU amp volume over the SYU link (preferred), with the Android
    // media volume as a fallback. The connection lives only while loudness compensation is on.
    @Volatile
    private var soundConn: SyuSoundConnection? = null
    private var volumeJob: Job? = null
    private var isWatchingAndroidVolume = false

    @Volatile
    private var mcuVolumeFraction: Float? = null

    /** Follows the Android media volume, which counts as long as the MCU reports none. */
    private val androidVolumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (mcuVolumeFraction == null) AppScope.scope.launch { reconfigure() }
        }
    }

    private val _volume = MutableStateFlow<Float?>(null)

    /** The volume the loudness compensation currently works from (0..1), null while it is off. */
    val volume: StateFlow<Float?> = _volume.asStateFlow()

    @Volatile
    var lastError: String? = null
        private set

    val isRunning: Boolean
        get() = try { dp?.enabled == true } catch (_: Throwable) { false }

    /**
     * Reads every audio-DSP pref and starts, reconfigures or releases the shared effect.
     *
     * @param syncEngine also bring [SystemEffect] in line; false when that is the caller
     */
    @Synchronized
    fun apply(context: Context, syncEngine: Boolean = true) {
        appContext = context.applicationContext
        if (syncEngine) SystemEffect.sync(context)
        val prefs = PreferenceManager.getInstance(context)

        if (!prefs.isAnyAudioDspEnabled) {
            stop()
            return
        }
        updateVolumeSource(prefs.isLoudnessEnabled)
        render(prefs)
    }

    /** Starts over with a new effect, after a restart of the audio service dropped the old one. */
    @Synchronized
    fun rebuild(context: Context) {
        release()
        apply(context, syncEngine = false)
    }

    /**
     * Brings the effect in line with the prefs, building it if needed. One that was kept from before
     * may be dead (audioserver restarted), so a failure on it is retried once on a fresh one.
     */
    @Synchronized
    private fun render(prefs: PreferenceManager) {
        val wasBuilt = dp != null
        if (!tryRender(prefs) && wasBuilt) tryRender(prefs)
    }

    private fun tryRender(prefs: PreferenceManager): Boolean = try {
        val d = dp ?: build().also { dp = it }
        configure(d, prefs)
        check(d.setEnabled(true) == AudioEffect.SUCCESS) { "The effect could not be enabled" }
        lastError = null
        true
    } catch (e: Throwable) {
        lastError = e.message ?: e.javaClass.simpleName
        Log.e(TAG, "Could not run the global audio DSP", e)
        release()
        false
    }

    private fun build(): DynamicsProcessing {
        // All stages present; each sits transparent until a feature turns it on.
        val cfg = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
            CHANNELS,
            /* preEqInUse  */ false, /* preEqBandCount  */ 0,
            /* mbcInUse    */ true,  /* mbcBandCount    */ 3,
            /* postEqInUse */ true,  /* postEqBandCount */ LOUDNESS_BANDS.size,
            /* limiterInUse*/ true
        ).build()
        return DynamicsProcessing(/* priority */ 0, GLOBAL_SESSION, cfg)
            .also { Log.i(TAG, "Audio DSP chain attached to global output") }
    }

    @Synchronized
    private fun stop() {
        _volume.value = null
        updateVolumeSource(false)
        release()
    }

    private fun release() {
        dp?.let {
            try { it.setEnabled(false) } catch (_: Throwable) {}
            try { it.release() } catch (_: Throwable) {}
        }
        dp = null
    }

    /** Re-reads the prefs and the current volume and sets every stage live (no rebuild). */
    @Synchronized
    private fun reconfigure() {
        val ctx = appContext ?: return
        if (dp == null) return
        render(PreferenceManager.getInstance(ctx))
    }

    private fun configure(d: DynamicsProcessing, prefs: PreferenceManager) {
        configureLoudness(d, prefs)
        configureDeEsser(d, prefs)
        configureLeveler(d, prefs)
    }

    // ---- Loudness compensation (PostEQ, scaled by volume) ---------------------------------------

    internal data class LoudnessGains(val bassDb: Float, val trebleDb: Float) {
        /** How far everything has to come down for the boost not to clip. */
        val headroomDb: Float get() = max(bassDb, trebleDb)
    }

    /** @param normalFraction the volume from which on nothing is boosted */
    internal fun loudnessGains(strength: Int, volumeFraction: Float, normalFraction: Float): LoudnessGains {
        val s = strength.coerceIn(0, 100) / 100f
        val normal = normalFraction.coerceIn(0.1f, 1f)
        // 1 at silence, ramps to 0 at the normal volume and above.
        val factor = ((normal - volumeFraction) / normal).coerceIn(0f, 1f)
        return LoudnessGains(MAX_BASS_DB * s * factor, MAX_TREBLE_DB * s * factor)
    }

    private fun configureLoudness(d: DynamicsProcessing, prefs: PreferenceManager) {
        var gains = LoudnessGains(0f, 0f)
        if (prefs.isLoudnessEnabled) {
            val v = volumeFraction()
            _volume.value = v
            gains = loudnessGains(prefs.loudnessStrength, v, prefs.loudnessNormalVolume / 100f)
        } else {
            _volume.value = null
        }
        LOUDNESS_BANDS.forEachIndexed { index, band ->
            val gain = band.bass * gains.bassDb + band.treble * gains.trebleDb - gains.headroomDb
            d.setPostEqBandAllChannelsTo(
                index, DynamicsProcessing.EqBand(/* enabled */ true, band.cutoffHz, gain)
            )
        }
    }

    // ---- De-esser (MBC, sibilance band only) ----------------------------------------------------

    private fun configureDeEsser(d: DynamicsProcessing, prefs: PreferenceManager) {
        // Sibilance band edges from the user setting, kept ordered and inside (0, TOP).
        val lowXover = prefs.deEsserLowHz.toFloat().coerceIn(1000f, TOP - 1500f)
        val highXover = prefs.deEsserHighHz.toFloat().coerceIn(lowXover + 500f, TOP - 500f)
        // The system effect does the job instead while it runs.
        val isTakenOver = prefs.deEsserMethod.needsRoot && SystemEffect.isRunning
        val sibilance = if (prefs.isDeEsserEnabled && !isTakenOver) {
            val s = prefs.deEsserStrength.coerceIn(0, 100) / 100f
            DynamicsProcessing.MbcBand(
                true, highXover, DEESS_ATTACK_MS, DEESS_RELEASE_MS,
                /* ratio */ 2.5f + 3.5f * s, /* threshold */ -8f - 26f * s, KNEE_DB,
                /* noiseGate */ -120f, /* expander */ 1f, /* preGain */ 0f, /* postGain */ 0f
            )
        } else {
            transparentBand(highXover)
        }
        d.setMbcBandAllChannelsTo(0, transparentBand(lowXover))
        d.setMbcBandAllChannelsTo(1, sibilance)
        d.setMbcBandAllChannelsTo(2, transparentBand(TOP))
    }

    private fun transparentBand(cutoffHz: Float) = DynamicsProcessing.MbcBand(
        true, cutoffHz, 15f, 150f,
        /* ratio */ 1f, /* threshold */ 0f, /* knee */ 0f,
        /* noiseGate */ -120f, /* expander */ 1f, /* preGain */ 0f, /* postGain */ 0f
    )

    // ---- Leveler (the broadband limiter stage) --------------------------------------------------

    private fun configureLeveler(d: DynamicsProcessing, prefs: PreferenceManager) {
        val isTakenOver = prefs.levelerMethod.needsRoot && SystemEffect.isRunning
        val limiter = if (prefs.isLevelerEnabled && !isTakenOver) {
            val amount = LevelerAmount.of(prefs.levelerStrength)
            DynamicsProcessing.Limiter(
                /* inUse */ true, /* enabled */ true, /* linkGroup */ 0,
                LEVEL_ATTACK_MS, LEVEL_RELEASE_MS,
                amount.ratio, amount.thresholdDb, amount.makeupDb
            )
        } else {
            DynamicsProcessing.Limiter(
                true, true, 0, LEVEL_ATTACK_MS, LEVEL_RELEASE_MS, /* ratio */ 1f, /* threshold */ 0f, 0f
            )
        }
        d.setLimiterAllChannelsTo(limiter)
    }

    // ---- Volume tracking for loudness compensation ----------------------------------------------

    /**
     * The volume used to scale the loudness boost. Prefers the head unit's MCU amp volume (what the
     * physical knob actually sets on this unit), read over the SYU link; falls back to the Android
     * media volume when the MCU value hasn't been reported (or the link is unavailable).
     */
    private fun volumeFraction(): Float {
        val amp = mcuVolumeFraction ?: return androidVolumeFraction()
        // Without what was added for the speed: road noise masks the bass all the more.
        val added = SpeedVolume.state.value.addedSteps
        return (amp - added.toFloat() / (soundConn?.volumeMax ?: return amp)).coerceIn(0f, 1f)
    }

    /** What the speed adds to the volume changed. */
    fun onSpeedVolumeChanged() {
        AppScope.scope.launch { reconfigure() }
    }

    private fun androidVolumeFraction(): Float {
        val ctx = appContext ?: return 1f
        return try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (maxVol > 0) cur.toFloat() / maxVol else 1f
        } catch (_: Throwable) {
            1f
        }
    }

    /** Binds / unbinds the SYU Sound module and retunes the loudness bands whenever the amp volume changes. */
    @Synchronized
    private fun updateVolumeSource(wanted: Boolean) {
        val ctx = appContext
        watchAndroidVolume(wanted)
        if (wanted && soundConn == null && ctx != null) {
            val conn = SyuSoundConnection(ctx)
            try {
                conn.connect()
                soundConn = conn
                volumeJob = AppScope.scope.launch {
                    conn.ampVolumeFraction.collect { f ->
                        if (f != null) {
                            mcuVolumeFraction = f
                            reconfigure()
                        }
                    }
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Could not bind SYU sound for amp volume; using Android volume", e)
                try { conn.disconnect() } catch (_: Throwable) {}
                soundConn = null
            }
        } else if (!wanted && soundConn != null) {
            volumeJob?.cancel()
            volumeJob = null
            try { soundConn?.disconnect() } catch (_: Throwable) {}
            soundConn = null
            mcuVolumeFraction = null
        }
    }

    private fun watchAndroidVolume(wanted: Boolean) {
        val ctx = appContext ?: return
        if (wanted == isWatchingAndroidVolume) return
        if (wanted) {
            ContextCompat.registerReceiver(
                ctx, androidVolumeReceiver, IntentFilter(ACTION_VOLUME_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        } else {
            ctx.unregisterReceiver(androidVolumeReceiver)
        }
        isWatchingAndroidVolume = wanted
    }
}
