package de.marcely.fytplusplus

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.DialogProperties

object FytPlatformChecker {
    /**
     * Optional mock parameter to override platform detection for testing or previews.
     */
    var mockSupported: Boolean? = null

    /**
     * Checks whether the current device is a supported FYT platform by verifying the existence
     * of `ro.fyt.platform` or `syu.fyt.platform` system properties.
     *
     * @param allowOverride when true, [mockSupported] will be returned if set.
     */
    fun isSupportedDevice(allowOverride: Boolean = true): Boolean {
        if (allowOverride && mockSupported != null) {
            return mockSupported!!
        }
        return SystemProperties.exists("ro.fyt.platform") || SystemProperties.exists("syu.fyt.platform")
    }

    /**
     * Gets the FYT platform identifier if present.
     */
    fun getPlatformName(): String? {
        val roFyt = SystemProperties.get("ro.fyt.platform")
        if (!roFyt.isNullOrEmpty()) return roFyt
        val syuFyt = SystemProperties.get("syu.fyt.platform")
        if (!syuFyt.isNullOrEmpty()) return syuFyt
        return null
    }
}

/**
 * Launch compatibility gate composable.
 * Displays a compatibility warning dialog if the device is not a supported FYT platform,
 * allowing the user to acknowledge and proceed at their own risk.
 *
 * @param isSupported whether the device is supported. Defaults to [FytPlatformChecker.isSupportedDevice()].
 * @param content normal UI content to render.
 */
@Composable
fun FytCompatibilityGate(
    isSupported: Boolean = FytPlatformChecker.isSupportedDevice(),
    content: @Composable () -> Unit
) {
    var isIgnored by rememberSaveable { mutableStateOf(false) }

    if (!isSupported && !isIgnored) {
        AlertDialog(
            onDismissRequest = {
                isIgnored = true
            },
            title = {
                Text(text = "Device Not Supported")
            },
            text = {
                Text(
                    text = "This application is designed for FYT-based Android head units and relies on system properties such as 'ro.fyt.platform' or 'syu.fyt.platform'.\n\n" +
                            "Neither property was detected on this device, meaning it is not officially recognized as an FYT head unit. You can proceed at your own risk, but some hardware-specific integrations may not function correctly."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        isIgnored = true
                    }
                ) {
                    Text("I understand")
                }
            },
            properties = DialogProperties(
                dismissOnBackPress = true,
                dismissOnClickOutside = true
            )
        )
    }

    content()
}
