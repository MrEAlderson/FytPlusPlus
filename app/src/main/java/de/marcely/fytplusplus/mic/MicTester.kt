package de.marcely.fytplusplus.mic

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.sqrt

/** What a recording test heard. */
data class MicTestResult(
    /** Loudest sample, 0..1. */
    val peak: Float = 0f,
    /** Average loudness (RMS), 0..1. */
    val rms: Float = 0f,
    /** Android delivered silence on purpose because another app has the mic. */
    val wasSilenced: Boolean = false,
    /** The input the system actually routed the test to, if it said. */
    val routedTo: AudioDeviceInfo? = null,
    val error: String? = null,
    /** What was recorded, for playback. Not part of equality: it is big. */
    val pcm: ShortArray = ShortArray(0)
) {
    /** Nothing but (near) silence came in. */
    val isSilent: Boolean get() = error == null && peak < SILENCE_PEAK

    override fun equals(other: Any?): Boolean =
        other is MicTestResult && peak == other.peak && rms == other.rms && wasSilenced == other.wasSilenced &&
            routedTo == other.routedTo && error == other.error && pcm.size == other.pcm.size

    override fun hashCode(): Int = 31 * peak.hashCode() + pcm.size

    companion object {
        /** Below this (about -50 dBFS) a mic that is picking up a quiet room still reads as silent. */
        const val SILENCE_PEAK = 0.003f
    }
}

/** Records a few seconds from a chosen input to show a level meter, and plays them back. */
object MicTester {
    const val SAMPLE_RATE = 16_000
    const val DURATION_MS = 4_000L

    /**
     * Records [DURATION_MS] from [device] (null = whatever the system picks for apps, which is what
     * matters for everyone else) and reports the loudness 20 times a second through [onLevel].
     * Needs the RECORD_AUDIO permission.
     */
    @SuppressLint("MissingPermission")
    suspend fun record(device: AudioDeviceInfo?, onLevel: (Float) -> Unit): MicTestResult =
        withContext(Dispatchers.IO) {
            val minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuffer <= 0) return@withContext MicTestResult(error = "This device can't record at 16 kHz.")

            val recorder = try {
                AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.MIC)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuffer * 4)
                    .build()
            } catch (e: Exception) {
                return@withContext MicTestResult(error = "Couldn't open the microphone: ${e.message}")
            }

            try {
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    return@withContext MicTestResult(error = "The microphone couldn't be opened. Is another app using it exclusively?")
                }
                if (device != null && !recorder.setPreferredDevice(device)) {
                    return@withContext MicTestResult(error = "The system refused to route to ${device.productName}.")
                }
                recorder.startRecording()
                if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    return@withContext MicTestResult(error = "The microphone refused to start.")
                }

                val total = (SAMPLE_RATE * DURATION_MS / 1000).toInt()
                val pcm = ShortArray(total)
                val chunk = ShortArray(SAMPLE_RATE / 20)
                var filled = 0
                var peak = 0
                var sumSquares = 0.0
                var silenced = false
                var routed: AudioDeviceInfo? = null
                var chunks = 0

                while (filled < total && currentCoroutineContext().isActive) {
                    val read = recorder.read(chunk, 0, minOf(chunk.size, total - filled))
                    if (read < 0) return@withContext MicTestResult(error = "Reading from the microphone failed ($read).")
                    if (read == 0) {
                        delay(10)
                        continue
                    }
                    var chunkPeak = 0
                    for (i in 0 until read) {
                        val v = abs(chunk[i].toInt())
                        if (v > chunkPeak) chunkPeak = v
                        sumSquares += chunk[i].toDouble() * chunk[i]
                    }
                    System.arraycopy(chunk, 0, pcm, filled, read)
                    filled += read
                    if (chunkPeak > peak) peak = chunkPeak
                    onLevel((chunkPeak / 32768f).coerceIn(0f, 1f))

                    // The routing settles a moment after the start, so ask a few times.
                    if (Build.VERSION.SDK_INT >= 29 && (chunks++ % 10 == 0 || routed == null)) {
                        recorder.activeRecordingConfiguration?.let {
                            if (it.isClientSilenced) silenced = true
                            routed = it.audioDevice ?: routed
                        }
                    }
                }
                onLevel(0f)
                MicTestResult(
                    peak = peak / 32768f,
                    rms = (sqrt(sumSquares / filled.coerceAtLeast(1)) / 32768.0).toFloat(),
                    wasSilenced = silenced,
                    routedTo = routed ?: recorder.routedDevice,
                    pcm = pcm.copyOf(filled)
                )
            } catch (e: Exception) {
                MicTestResult(error = "Recording failed: ${e.message}")
            } finally {
                try {
                    recorder.stop()
                } catch (_: IllegalStateException) {
                }
                recorder.release()
            }
        }

    /** Plays a finished test through the speakers. Returns when it is over or cancelled. */
    suspend fun play(pcm: ShortArray) = withContext(Dispatchers.IO) {
        if (pcm.isEmpty()) return@withContext
        val track = AudioTrack.Builder()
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
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
        try {
            track.write(pcm, 0, pcm.size)
            track.play()
            val lengthMs = pcm.size * 1000L / SAMPLE_RATE
            val start = System.currentTimeMillis()
            while (currentCoroutineContext().isActive && System.currentTimeMillis() - start < lengthMs + 150) {
                delay(50)
            }
        } finally {
            try {
                track.stop()
            } catch (_: IllegalStateException) {
            }
            track.release()
        }
    }
}
