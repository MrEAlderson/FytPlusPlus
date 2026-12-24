package de.marcely.fytplusplus.ui.features

import de.marcely.fytplusplus.ui.features.androidauto.AndroidAutoFeature
import de.marcely.fytplusplus.ui.features.assistant.AssistantFeature
import de.marcely.fytplusplus.ui.features.audio.DeEsserFeature
import de.marcely.fytplusplus.ui.features.audio.LevelerFeature
import de.marcely.fytplusplus.ui.features.audio.LoudnessFeature
import de.marcely.fytplusplus.ui.features.audio.SpeedVolumeFeature
import de.marcely.fytplusplus.ui.features.battery.LowBatteryFeature
import de.marcely.fytplusplus.ui.features.canbox.CanboxFeature
import de.marcely.fytplusplus.ui.features.canbox.CanboxUpdateFeature
import de.marcely.fytplusplus.ui.features.deepsleep.DeepSleepFeature
import de.marcely.fytplusplus.ui.features.diagnostics.CallDiagnosticsFeature
import de.marcely.fytplusplus.ui.features.diagnostics.DiagnosticsFeature
import de.marcely.fytplusplus.ui.features.easyroot.EasyRootFeature
import de.marcely.fytplusplus.ui.features.extradim.ExtraDimFeature
import de.marcely.fytplusplus.ui.features.keepalive.KeepAliveFeature
import de.marcely.fytplusplus.ui.features.launcher.LauncherFeature
import de.marcely.fytplusplus.ui.features.mic.MicFeature
import de.marcely.fytplusplus.ui.features.privacy.PrivacyFeature
import de.marcely.fytplusplus.ui.features.soundchip.SoundChipFeature
import de.marcely.fytplusplus.ui.features.speedfusion.SpeedFusionFeature
import de.marcely.fytplusplus.ui.features.wifi.WifiBluetoothFeature

/** Everything the Features screen shows. The order within a category is the display order. */
val FEATURES: List<Feature> = listOf(
    SpeedFusionFeature,
    LowBatteryFeature,
    WifiBluetoothFeature,
    LauncherFeature,
    PrivacyFeature,
    AssistantFeature,
    SoundChipFeature,
    AndroidAutoFeature,
    ExtraDimFeature,
    LevelerFeature,
    LoudnessFeature,
    SpeedVolumeFeature,
    DeEsserFeature
)

/**
 * Tools for finding out what the unit does, or for one specific car. They are listed under
 * Settings > Developer instead of the Features screen, and are built like any other [Feature].
 */
val DEVELOPER_FEATURES: List<Feature> = listOf(
    EasyRootFeature,
    DeepSleepFeature,
    KeepAliveFeature,
    CanboxFeature,
    CanboxUpdateFeature,
    DiagnosticsFeature,
    CallDiagnosticsFeature,
    MicFeature,
    de.marcely.fytplusplus.ui.features.wifi.lab.WifiLabFeature
)
