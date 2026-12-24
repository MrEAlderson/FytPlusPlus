package de.marcely.fytplusplus

import androidx.test.ext.junit.runners.AndroidJUnit4
import de.marcely.fytplusplus.mic.MicApp
import de.marcely.fytplusplus.mic.MicAppResolver
import de.marcely.fytplusplus.mic.MicMeter
import de.marcely.fytplusplus.mic.MicRecorder
import de.marcely.fytplusplus.mic.RecordedMic
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.features.mic.MicSummary
import de.marcely.fytplusplus.ui.features.mic.MicUiState
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class) // For the texts.
class MicTest {
    // Captured from an Android 13 emulator while an app was recording.
    private val audioDump = """
        RecordActivityMonitor dump time: 5:19:00 PM
          session:105 -- source client=MIC, dev=2ch 16000Hz ENCODING_PCM_16BIT -- uid:10140 -- patch:17 -- pack:de.marcely.fytplusplus -- format client=1ch 16000Hz ENCODING_PCM_16BIT, dev=2ch 16000Hz ENCODING_PCM_16BIT -- silenced:false -- effects client=, dev=
          session:107 -- source client=VOICE_RECOGNITION, dev=2ch -- uid:1000 -- patch:18 -- pack:com.txznet.aipal -- silenced:true
        Audio event log: recording activity received by AudioService
        12-15 17:19:00:035 rec start riid:111 uid:10140 session:105 src:MIC not silenced pack:de.marcely.fytplusplus
    """.trimIndent()

    private val policyDump = """
         Outputs (2):
          1. Port ID: 1; session ID: 999; uid 1000
         Inputs (1):
          1. Port ID: 15; 0x0000 (AUDIO_INPUT_FLAG_NONE); I/O handle: 46
             Devices: AUDIO_DEVICE_IN_BUILTIN_MIC, @:bottom
             AudioRecord Clients (1):
              1. Port ID: 16; Session ID: 105; uid 10140; State: Active
                 Source: 1; Flags: 00000000; is soundtrigger: 0

         Total Effects CPU: 0.000000 MIPS
         Session ID: 5; uid 1
    """.trimIndent()

    @Test
    fun audioDumpGivesSessionOwnerAndPackage() {
        val clients = MicAppResolver.parseAudioDump(audioDump)
        // The event log line starts with a timestamp, not "session:", so it is not a second capture.
        assertEquals(listOf(105, 107), clients.map { it.sessionId })
        assertEquals("de.marcely.fytplusplus", clients[0].packageName)
        assertEquals(10140, clients[0].uid)
        assertEquals("com.txznet.aipal", clients[1].packageName)
    }

    @Test
    fun policyDumpOnlyReadsTheInputsSection() {
        val clients = MicAppResolver.parsePolicyDump(policyDump)
        assertEquals(1, clients.size)
        assertEquals(105, clients[0].sessionId)
        assertEquals(10140, clients[0].uid)
        assertNull(clients[0].packageName)
    }

    @Test
    fun nobodyRecordingIsFree() {
        val summary = MicSummary.of(MicUiState())
        assertEquals("Free", summary.title)
        assertEquals(StatusTone.NEUTRAL, summary.tone)
        assertTrue(summary.detail.contains("the unit's mic"))
    }

    @Test
    fun internalAndExternalAreNamedWhenTheUnitSaysSo() {
        assertTrue(MicSummary.of(MicUiState(isBackMic = false)).detail.contains("set to internal"))
        assertTrue(MicSummary.of(MicUiState(isBackMic = true)).detail.contains("set to external"))
    }

    @Test
    fun aSilencedAppNamesTheOneHoldingTheMic() {
        val assistant = MicRecorder(1, 6, false, null, MicApp(1000, "com.txznet.aipal", "TXZ AIPal", false))
        val victim = MicRecorder(2, 1, true, null, MicApp(10140, "com.example.rec", "Recorder", false))
        val summary = MicSummary.of(MicUiState(recorders = listOf(assistant, victim)))
        assertEquals("Blocked", summary.title)
        assertEquals(StatusTone.WARNING, summary.tone)
        assertEquals("Recorder hears silence because TXZ AIPal has the mic.", summary.detail)
    }

    @Test
    fun anUnnamedBlockerIsStillReported() {
        val victim = MicRecorder(2, 1, true, null)
        val summary = MicSummary.of(MicUiState(recorders = listOf(victim)))
        assertEquals("An app hears silence because another app has the mic.", summary.detail)
    }

    @Test
    fun aUnitThatRecordsBothMicsDoesNotClaimToUseOne() {
        val detail = MicSummary.of(MicUiState(isBackMic = true, recordsBothMics = true)).detail
        assertEquals("Apps will record from the unit's two mics at once.", detail)
    }

    /** Interleaves two channels of 1000 samples each. */
    private fun stereo(left: (Int) -> Int, right: (Int) -> Int) =
        ShortArray(2000) { (if (it % 2 == 0) left(it / 2) else right(it / 2)).toShort() }

    @Test
    fun differentChannelsAreTwoMics() {
        // As on the real unit: only noise on the left (-70 dB), speech on the right (-45 dB).
        val meter = MicMeter(2)
        val levels = meter.add(stereo({ it % 7 - 3 }, { (184 * sin(it / 5.0)).toInt() }), 2000)
        assertEquals(listOf(0, 1), meter.micChannels)
        assertEquals(2, levels.size)
        assertEquals(RecordedMic.Verdict.NOTHING, RecordedMic(0, meter.peak(0), ShortArray(0)).verdict)
        assertEquals(RecordedMic.Verdict.HEARD, RecordedMic(1, meter.peak(1), ShortArray(0)).verdict)
    }

    @Test
    fun oneMicOnBothChannelsCountsOnce() {
        val meter = MicMeter(2)
        val speech = { i: Int -> (184 * sin(i / 5.0)).toInt() }
        assertEquals(1, meter.add(stereo(speech, speech), 2000).size)
        assertEquals(listOf(0), meter.micChannels)
    }

    @Test
    fun anUnusedChannelIsNotAMic() {
        val meter = MicMeter(2)
        meter.add(stereo({ 0 }, { it % 50 }), 2000)
        assertEquals(listOf(1), meter.micChannels)
    }

    @Test
    fun monoIsOneMic() {
        val meter = MicMeter(1)
        assertEquals(1, meter.add(ShortArray(100) { 16384 }, 100).size)
        assertEquals(0.5f, meter.peak(0), 0.001f)
    }

    @Test
    fun speechMovesTheLevelBar() {
        assertEquals(0f, MicMeter.barPosition(0f), 0f)
        assertTrue(MicMeter.barPosition(0.0056f) in 0.35f..0.5f) // -45 dB
        assertEquals(1f, MicMeter.barPosition(1f), 0f)
    }
}
