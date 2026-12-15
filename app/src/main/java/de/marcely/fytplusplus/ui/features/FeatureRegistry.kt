package de.marcely.fytplusplus.ui.features

import de.marcely.fytplusplus.ui.features.androidauto.AndroidAutoFeature
import de.marcely.fytplusplus.ui.features.assistant.AssistantFeature
import de.marcely.fytplusplus.ui.features.audio.DeEsserFeature
import de.marcely.fytplusplus.ui.features.audio.LevelerFeature
import de.marcely.fytplusplus.ui.features.audio.LoudnessFeature
import de.marcely.fytplusplus.ui.features.audio.SpeedVolumeFeature
import de.marcely.fytplusplus.ui.features.canbox.CanboxFeature
import de.marcely.fytplusplus.ui.features.diagnostics.DiagnosticsFeature
import de.marcely.fytplusplus.ui.features.extradim.ExtraDimFeature
import de.marcely.fytplusplus.ui.features.keepalive.KeepAliveFeature
import de.marcely.fytplusplus.ui.features.launcher.LauncherFeature
import de.marcely.fytplusplus.ui.features.mic.MicFeature
import de.marcely.fytplusplus.ui.features.speedfusion.SpeedFusionFeature
import de.marcely.fytplusplus.ui.features.wifi.WifiBluetoothFeature

/** Everything the Features screen shows. The order within a category is the display order. */
val FEATURES: List<Feature> = listOf(
    WifiBluetoothFeature,
    AndroidAutoFeature,
    CanboxFeature,
    SpeedFusionFeature,
    LauncherFeature,
    ExtraDimFeature,
    LevelerFeature,
    LoudnessFeature,
    SpeedVolumeFeature,
    DeEsserFeature,
    MicFeature,
    AssistantFeature,
    KeepAliveFeature,
    DiagnosticsFeature
)
