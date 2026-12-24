package de.marcely.fytplusplus.mic

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.StringRes
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A microphone input the system knows about. */
data class MicInput(
    val device: AudioDeviceInfo,
    val kind: MicKind,
    /** What to show: the device's name, or the generic kind if it has none. */
    val name: String
)

/** Where a microphone sits, as far as Android can tell. */
enum class MicKind(@param:StringRes private val labelRes: Int) {
    BUILT_IN(R.string.mic_monitor_built_mic),
    WIRED(R.string.mic_monitor_wired_headset_mic),
    USB(R.string.common_usb_mic),
    BLUETOOTH(R.string.mic_monitor_bluetooth_mic),
    OTHER(R.string.mic_monitor_other_input);

    val label: String get() = str(labelRes)

    companion object {
        fun of(type: Int): MicKind = when (type) {
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> BUILT_IN
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_LINE_ANALOG -> WIRED
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> USB
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> BLUETOOTH
            else -> OTHER
        }
    }
}

/** One app (or one of ours) that is recording right now. */
data class MicRecorder(
    val sessionId: Int,
    /** A [MediaRecorder.AudioSource] constant. */
    val source: Int,
    /** Android hands this app silence because another app has the mic. */
    val isSilenced: Boolean,
    /** The input it is routed to, when the system says. */
    val device: AudioDeviceInfo?,
    /** Filled in when the app could be identified; see [MicAppResolver]. */
    val app: MicApp? = null
) {
    val kind: MicKind? get() = device?.let { MicKind.of(it.type) }

    val sourceName: String
        get() = when (source) {
            MediaRecorder.AudioSource.MIC -> str(R.string.mic_monitor_microphone)
            MediaRecorder.AudioSource.CAMCORDER -> str(R.string.mic_monitor_camcorder)
            MediaRecorder.AudioSource.VOICE_RECOGNITION -> str(R.string.mic_monitor_voice_recognition)
            MediaRecorder.AudioSource.VOICE_COMMUNICATION -> str(R.string.mic_monitor_call_voice_chat)
            MediaRecorder.AudioSource.UNPROCESSED -> str(R.string.mic_monitor_raw_microphone)
            MediaRecorder.AudioSource.VOICE_PERFORMANCE -> str(R.string.mic_monitor_performance)
            else -> str(R.string.mic_monitor_audio)
        }
}

/** An app that was identified as a recorder. */
data class MicApp(val uid: Int, val packageName: String, val label: String, val isSelf: Boolean)

/**
 * Follows which microphones exist and who is recording from them, without any special access:
 * both come from public callbacks. Who an app is needs more; see [MicAppResolver].
 */
class MicMonitor(context: Context) {
    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val handler = Handler(Looper.getMainLooper())

    private val _inputs = MutableStateFlow<List<MicInput>>(emptyList())
    val inputs: StateFlow<List<MicInput>> = _inputs.asStateFlow()

    private val _recorders = MutableStateFlow<List<MicRecorder>>(emptyList())
    val recorders: StateFlow<List<MicRecorder>> = _recorders.asStateFlow()

    private var isRunning = false

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refreshInputs()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refreshInputs()
    }

    private val recordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
            _recorders.value = configs.map { it.toRecorder() }
        }
    }

    fun start() {
        if (isRunning) return
        isRunning = true
        audioManager.registerAudioDeviceCallback(deviceCallback, handler)
        audioManager.registerAudioRecordingCallback(recordingCallback, handler)
        refreshInputs()
        _recorders.value = audioManager.activeRecordingConfigurations.map { it.toRecorder() }
    }

    fun stop() {
        if (!isRunning) return
        isRunning = false
        audioManager.unregisterAudioDeviceCallback(deviceCallback)
        audioManager.unregisterAudioRecordingCallback(recordingCallback)
    }

    private fun refreshInputs() {
        _inputs.value = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            // Telephony/FM/loopback style ports are not microphones a person picks.
            .filter { it.isSource && MicKind.of(it.type) != MicKind.OTHER || it.type == AudioDeviceInfo.TYPE_BUS }
            .map { device ->
                val kind = MicKind.of(device.type)
                val product = device.productName?.toString().orEmpty()
                // The built-in mic reports the phone's model, which says nothing; others say what they are.
                val name = if (kind == MicKind.BUILT_IN || product.isBlank()) kind.label else product
                MicInput(device, kind, name)
            }
            // FYT units list the front and the back mic, but record both whichever one is asked for.
            .distinctBy { if (it.kind == MicKind.BUILT_IN) MicKind.BUILT_IN else it.device.id }
            .sortedBy { it.kind.ordinal }
    }

    private fun AudioRecordingConfiguration.toRecorder() = MicRecorder(
        sessionId = clientAudioSessionId,
        source = clientAudioSource,
        isSilenced = Build.VERSION.SDK_INT >= 29 && isClientSilenced,
        device = audioDevice
    )
}
