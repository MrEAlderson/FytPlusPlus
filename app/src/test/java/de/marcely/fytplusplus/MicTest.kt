package de.marcely.fytplusplus

import de.marcely.fytplusplus.mic.MicApp
import de.marcely.fytplusplus.mic.MicAppResolver
import de.marcely.fytplusplus.mic.MicRecorder
import de.marcely.fytplusplus.ui.components.StatusTone
import de.marcely.fytplusplus.ui.features.mic.MicSummary
import de.marcely.fytplusplus.ui.features.mic.MicUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
        assertTrue(summary.detail.contains("built-in mic"))
    }

    @Test
    fun internalAndExternalAreNamedWhenTheUnitSaysSo() {
        assertTrue(MicSummary.of(MicUiState(isBackMic = false)).detail.contains("internal mic"))
        assertTrue(MicSummary.of(MicUiState(isBackMic = true)).detail.contains("external mic"))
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
}
