package de.marcely.fytplusplus.mic

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import android.util.Log
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.log10

/** One microphone in a recording test. */
class RecordedMic(
    /** The channel it was recorded on: 0 = left, 1 = right. */
    val channel: Int,
    /** Loudest sample, 0..1. */
    val peak: Float,
    /** What it recorded, for playback. */
    val pcm: ShortArray
) {
    enum class Verdict { NOTHING, FAINT, HEARD }

    val verdict: Verdict
        get() = when {
            peak < NOTHING_PEAK -> Verdict.NOTHING
            peak < HEARD_PEAK -> Verdict.FAINT
            else -> Verdict.HEARD
        }

    companion object {
        // Measured on a UIS7870 unit: speech peaks around -45 dB, a quiet room around -58 dB and an
        // input that picks up nothing around -70 dB.
        /** -65 dB: below this there is only the noise of the electronics. */
        const val NOTHING_PEAK = 0.00056f

        /** -50 dB */
        const val HEARD_PEAK = 0.0032f
    }
}

/** What a recording test heard. */
class MicTestResult(
    /** The separate microphones in the recording. Two if the unit records both of its mics at once. */
    val mics: List<RecordedMic> = emptyList(),
    /** Android delivered silence on purpose because another app has the mic. */
    val wasSilenced: Boolean = false,
    /** The input the system actually routed the test to, if it said. */
    val routedTo: AudioDeviceInfo? = null,
    val error: String? = null
)

/**
 * Measures a recording while it runs and tells whether its two channels are separate microphones.
 * FYT units put one mic on the left channel and the other one on the right; elsewhere both channels
 * carry the same mic.
 */
class MicMeter(private val channels: Int) {
    private val peaks = IntArray(channels)
    private val energy = DoubleArray(channels)
    private var difference = 0.0

    /** The channels that carry a microphone of their own, going by everything heard so far. */
    val micChannels: List<Int>
        get() = when {
            channels == 1 || energy[1] == 0.0 -> listOf(0)
            energy[0] == 0.0 -> listOf(1)
            difference <= SAME_MIC_DIFFERENCE * (energy[0] + energy[1]) -> listOf(0)
            else -> listOf(0, 1)
        }

    fun peak(channel: Int): Float = peaks[channel] / FULL_SCALE

    /** Takes in [count] interleaved samples and returns the loudness of each mic in them, 0..1. */
    fun add(samples: ShortArray, count: Int): List<Float> {
        val chunkPeaks = IntArray(channels)
        for (i in 0 until count) {
            val channel = i % channels
            val value = samples[i].toInt()
            chunkPeaks[channel] = maxOf(chunkPeaks[channel], abs(value))
            energy[channel] += value.toDouble() * value
            if (channel == 1) {
                val delta = (value - samples[i - 1]).toDouble()
                difference += delta * delta
            }
        }
        for (channel in 0 until channels) peaks[channel] = maxOf(peaks[channel], chunkPeaks[channel])
        return micChannels.map { (chunkPeaks[it] / FULL_SCALE).coerceAtMost(1f) }
    }

    companion object {
        private const val FULL_SCALE = 32768f
        private const val SAME_MIC_DIFFERENCE = 0.01

        /** Where a loudness belongs on a level bar: -70 dB is empty, -10 dB is full. */
        fun barPosition(level: Float): Float = ((toDb(level) + 70f) / 60f).coerceIn(0f, 1f)

        fun toDb(level: Float): Float = 20 * log10(level.coerceAtLeast(0.00001f))
    }
}

/** Records a few seconds from a chosen input to show a level meter, and plays them back. */
object MicTester {
    private const val TAG = "MicTester"
    const val SAMPLE_RATE = 16_000
    const val DURATION_MS = 4_000L

    /**
     * Records [DURATION_MS] from [device] (null = whatever the system picks for apps, which is what
     * matters for everyone else) and reports the loudness of each mic 20 times a second through
     * [onLevels]. Needs the RECORD_AUDIO permission.
     */
    suspend fun record(device: AudioDeviceInfo?, onLevels: (List<Float>) -> Unit): MicTestResult =
        withContext(Dispatchers.IO) {
            // Stereo keeps the unit's two mics apart. Inputs that can't do it are recorded in mono.
            var channels = 2
            val recorder = open(AudioFormat.CHANNEL_IN_STEREO)
                ?: open(AudioFormat.CHANNEL_IN_MONO)?.also { channels = 1 }
                ?: return@withContext MicTestResult(
                    error = str(R.string.mic_tester_microphone_couldnt_be_opened_another)
                )

            try {
                if (device != null && !recorder.setPreferredDevice(device)) {
                    return@withContext MicTestResult(error = str(R.string.mic_tester_system_refused_route, device.productName))
                }
                recorder.startRecording()
                if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    return@withContext MicTestResult(error = str(R.string.mic_tester_microphone_refused_start))
                }

                val total = (SAMPLE_RATE * DURATION_MS / 1000).toInt() * channels
                val samples = ShortArray(total)
                val chunk = ShortArray(SAMPLE_RATE / 20 * channels)
                val meter = MicMeter(channels)
                var filled = 0
                var silenced = false
                var routed: AudioDeviceInfo? = null
                var chunks = 0

                while (filled < total && currentCoroutineContext().isActive) {
                    val read = recorder.read(chunk, 0, minOf(chunk.size, total - filled))
                    if (read < 0) return@withContext MicTestResult(error = str(R.string.mic_tester_reading_from_microphone_failed, read))
                    if (read == 0) {
                        delay(10)
                        continue
                    }
                    System.arraycopy(chunk, 0, samples, filled, read)
                    filled += read
                    onLevels(meter.add(chunk, read))

                    // The routing settles a moment after the start, so ask a few times.
                    if (Build.VERSION.SDK_INT >= 29 && (chunks++ % 10 == 0 || routed == null)) {
                        recorder.activeRecordingConfiguration?.let {
                            if (it.isClientSilenced) silenced = true
                            routed = it.audioDevice ?: routed
                        }
                    }
                }
                MicTestResult(
                    mics = meter.micChannels.map { channel ->
                        RecordedMic(
                            channel = channel,
                            peak = meter.peak(channel),
                            pcm = ShortArray(filled / channels) { samples[it * channels + channel] }
                        )
                    },
                    wasSilenced = silenced,
                    routedTo = routed ?: recorder.routedDevice
                )
            } catch (e: Exception) {
                MicTestResult(error = str(R.string.mic_tester_recording_failed, e.message))
            } finally {
                try {
                    recorder.stop()
                } catch (_: IllegalStateException) {
                }
                recorder.release()
            }
        }

    @SuppressLint("MissingPermission")
    private fun open(channelMask: Int): AudioRecord? {
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, channelMask, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) return null
        val recorder = try {
            AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.MIC)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(channelMask)
                        .build()
                )
                .setBufferSizeInBytes(minBuffer * 4)
                .build()
        } catch (_: Exception) {
            return null
        }
        if (recorder.state == AudioRecord.STATE_INITIALIZED) return recorder
        recorder.release()
        return null
    }

    /**
     * Plays a finished test through the speakers. Returns when it is over or cancelled; false if the
     * audio system refused, as it may while it restarts.
     */
    suspend fun play(pcm: ShortArray): Boolean = withContext(Dispatchers.IO) {
        if (pcm.isEmpty()) return@withContext true
        val track = try {
            createTrack(pcm.size)
        } catch (e: Exception) {
            Log.w(TAG, "No audio track", e)
            return@withContext false
        }
        try {
            if (track.write(pcm, 0, pcm.size) < 0) return@withContext false
            track.play()
            val lengthMs = pcm.size * 1000L / SAMPLE_RATE
            val start = SystemClock.elapsedRealtime()
            while (currentCoroutineContext().isActive && SystemClock.elapsedRealtime() - start < lengthMs + 150) {
                delay(50)
            }
            true
        } catch (e: IllegalStateException) {
            // Being cancelled is one of these, too.
            if (e is CancellationException) throw e
            Log.w(TAG, "Playing failed", e)
            false
        } finally {
            try {
                track.stop()
            } catch (_: IllegalStateException) {
            }
            track.release()
        }
    }

    private fun createTrack(samples: Int): AudioTrack =
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples * 2)
            .build()
}
