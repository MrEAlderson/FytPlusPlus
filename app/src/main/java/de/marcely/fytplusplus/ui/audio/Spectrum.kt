package de.marcely.fytplusplus.ui.audio

import android.media.audiofx.Visualizer
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max

/**
 * One picture of what is playing, over the range the sibilance slider covers.
 *
 * @param levels the height of each bar, 0..1
 * @param peaks where each bar reached lately, 0..1; falls slowly, so that a short "s" can be read
 * @param loudestHz the strongest frequency of the last moment, null while there is nothing to hear
 * @param failed the output can't be read
 */
class SpectrumSnapshot(
    val levels: FloatArray = FloatArray(SpectrumMeter.BARS),
    val peaks: FloatArray = FloatArray(SpectrumMeter.BARS),
    val loudestHz: Float? = null,
    val failed: Boolean = false
)

/** Turns the FFTs of a [Visualizer] into [SpectrumSnapshot]s. Keeps what the next picture builds on. */
class SpectrumMeter {
    private val levels = FloatArray(BARS)
    private val peaks = FloatArray(BARS)
    private var topDb = QUIETEST_TOP_DB
    private var loudestHz: Float? = null
    private var loudestDb = FLOOR_DB
    private var loudestAge = 0

    /**
     * @param fft as [Visualizer.getFft] fills it: from the third byte on, a real and an imaginary
     * part for each bin
     * @param binHz how far apart the bins are
     */
    fun add(fft: ByteArray, binHz: Float): SpectrumSnapshot {
        val barDb = FloatArray(BARS) { FLOOR_DB }
        var frameDb = FLOOR_DB
        var frameHz = 0f
        for (bin in 1 until fft.size / 2) {
            val hz = bin * binHz
            if (hz < MIN_HZ || hz >= MAX_HZ) continue
            val db = decibels(hypot(fft[2 * bin].toFloat(), fft[2 * bin + 1].toFloat()))
            val bar = ((hz - MIN_HZ) / BAR_HZ).toInt().coerceAtMost(BARS - 1)
            barDb[bar] = max(barDb[bar], db)
            if (db > frameDb) {
                frameDb = db
                frameHz = hz
            }
        }

        // The graph scales itself to what plays: treble is far weaker in some tracks than in others.
        topDb = maxOf(frameDb, topDb - TOP_FALL_DB, QUIETEST_TOP_DB)
        for (bar in 0 until BARS) {
            val level = ((barDb[bar] - (topDb - SHOWN_DB)) / SHOWN_DB).coerceIn(0f, 1f)
            levels[bar] = max(level, levels[bar] - LEVEL_FALL)
            peaks[bar] = max(level, peaks[bar] - PEAK_FALL)
        }

        // Held for a moment, a number that changes with every picture can't be read.
        loudestAge++
        if (loudestAge > HOLD_FRAMES) {
            loudestHz = null
            loudestDb = FLOOR_DB
        }
        if (frameDb >= AUDIBLE_DB && frameDb >= loudestDb) {
            loudestHz = frameHz
            loudestDb = frameDb
            loudestAge = 0
        }
        return SpectrumSnapshot(levels.copyOf(), peaks.copyOf(), loudestHz)
    }

    private fun decibels(magnitude: Float): Float =
        if (magnitude <= 0f) FLOOR_DB else (20f * log10(magnitude / FULL_SCALE)).coerceAtLeast(FLOOR_DB)

    companion object {
        const val MIN_HZ = 2000f
        const val MAX_HZ = 14000f
        const val BARS = 48
        const val BAR_HZ = (MAX_HZ - MIN_HZ) / BARS

        /** Largest value of an FFT part, which is a signed byte. */
        private const val FULL_SCALE = 128f
        private const val FLOOR_DB = -48f
        /** Below this it is the noise of the 8-bit capture. */
        private const val AUDIBLE_DB = -36f
        /** The scale doesn't go lower, or the floor would show as bars. */
        private const val QUIETEST_TOP_DB = -12f
        private const val SHOWN_DB = 36f

        // Per picture.
        private const val TOP_FALL_DB = 0.3f
        private const val LEVEL_FALL = 0.09f
        private const val PEAK_FALL = 0.008f
        private const val HOLD_FRAMES = 20
    }
}

private const val TAG = "Spectrum"
private const val FRAME_MS = 50L
private const val CAPTURE_SIZE = 1024

/**
 * What the head unit plays, 20 times a second, for as long as it is collected. Reads the global output
 * mix (session 0), which Android only allows with [android.Manifest.permission.RECORD_AUDIO].
 */
fun outputSpectrum(): Flow<SpectrumSnapshot> = flow {
    val visualizer = Visualizer(0)
    try {
        // Another app may be reading the output already; its settings then stay.
        if (!visualizer.enabled) {
            visualizer.setCaptureSize(CAPTURE_SIZE.coerceAtMost(Visualizer.getCaptureSizeRange()[1]))
            // Independent of the volume, so quiet listening still fills the 8 bits.
            visualizer.setScalingMode(Visualizer.SCALING_MODE_NORMALIZED)
            check(visualizer.setEnabled(true) == Visualizer.SUCCESS) { "The capture could not be started" }
        }
        val fft = ByteArray(visualizer.captureSize)
        // The sampling rate is in mHz.
        val binHz = visualizer.samplingRate / 1000f / fft.size
        val meter = SpectrumMeter()
        while (true) {
            if (visualizer.getFft(fft) == Visualizer.SUCCESS) emit(meter.add(fft, binHz))
            delay(FRAME_MS)
        }
    } finally {
        visualizer.release()
    }
}.catch {
    Log.w(TAG, "Could not read the audio output", it)
    emit(SpectrumSnapshot(failed = true))
}.flowOn(Dispatchers.Default)
