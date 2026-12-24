package de.marcely.fytplusplus.battery

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.annotation.MainThread
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.ui.common.OverlayOwner
import de.marcely.fytplusplus.ui.common.SwipeAwayLayout
import de.marcely.fytplusplus.ui.theme.FytPlusPlusTheme
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.str
import kotlin.math.roundToInt

/**
 * The warning, in a small window at the top above whatever else is on the screen. Everything next to it stays
 * usable. It goes away with its button, which is on the side of the driver, by swiping it off the screen, when
 * the car is switched off, or by itself after a while.
 *
 * Needs the "display over other apps" permission; without it, a short message has to do.
 */
object LowBatteryOverlay {
    private const val TAG = "LowBatteryOverlay"
    private const val WIDTH_DP = 520
    private const val MARGIN_DP = 24
    private const val VISIBLE_MS = 60_000L

    private val main = Handler(Looper.getMainLooper())
    private val closeLater = Runnable { closeNow() }

    // Main thread only.
    private var window: View? = null
    private var owner: OverlayOwner? = null

    fun isAllowed(context: Context): Boolean = Settings.canDrawOverlays(context)

    @MainThread
    fun show(context: Context, tenths: Int) {
        closeNow()
        val app = context.applicationContext
        if (!isAllowed(app) || !open(app, tenths)) {
            Toast.makeText(app, str(R.string.low_battery_overlay_car_battery_low, CarBattery.format(tenths)), Toast.LENGTH_LONG).show()
        }
    }

    /** From any thread. */
    fun close() {
        main.post(closeLater)
    }

    private fun open(app: Context, tenths: Int): Boolean {
        val screen = app.resources.displayMetrics
        val margin = (MARGIN_DP * screen.density).roundToInt()
        val params = WindowManager.LayoutParams(
            (WIDTH_DP * screen.density).roundToInt().coerceAtMost(screen.widthPixels - 2 * margin),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // Not focusable: keys and touches next to it still reach the app below.
            // No limits: it can be swiped off the screen.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).also {
            it.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            it.y = margin
            it.title = "FYT++ low battery"
        }
        val themeMode = PreferenceManager.getInstance(app).appThemeMode
        val viewOwner = OverlayOwner()
        val windows = app.getSystemService(WindowManager::class.java)
        val content = ComposeView(app)
        val isDriverOnRight = BatteryMonitor.isDriverOnRight
        content.setContent {
            FytPlusPlusTheme(themeMode = themeMode) { Content(tenths, isDriverOnRight) }
        }
        lateinit var view: SwipeAwayLayout
        view = SwipeAwayLayout(
            app,
            onMove = { x, y ->
                if (window === view) {
                    params.x = x
                    params.y = margin + y
                    windows.updateViewLayout(view, params)
                }
            },
            onSwipedAway = { if (window === view) closeNow() }
        )
        view.addView(content)
        view.setViewTreeLifecycleOwner(viewOwner)
        view.setViewTreeSavedStateRegistryOwner(viewOwner)
        return try {
            windows.addView(view, params)
            window = view
            owner = viewOwner
            viewOwner.lifecycle.currentState = Lifecycle.State.RESUMED
            main.postDelayed(closeLater, VISIBLE_MS)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Could not open the warning", e)
            false
        }
    }

    private fun closeNow() {
        main.removeCallbacks(closeLater)
        val view = window ?: return
        window = null
        owner?.lifecycle?.currentState = Lifecycle.State.DESTROYED
        owner = null
        try {
            view.context.getSystemService(WindowManager::class.java).removeView(view)
        } catch (e: Exception) {
            Log.w(TAG, "Could not close the warning", e)
        }
    }

    @Composable
    private fun Content(tenths: Int, isDriverOnRight: Boolean) {
        val scheme = MaterialTheme.colorScheme
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = scheme.errorContainer,
            contentColor = scheme.onErrorContainer
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Mirrored as a whole, so that the button always has the text next to it and not the icon.
                if (isDriverOnRight) Symbol() else OkButton()
                Text(
                    stringResource(R.string.low_battery_overlay_car_battery_low, CarBattery.format(tenths)),
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                if (isDriverOnRight) OkButton() else Symbol()
            }
        }
    }

    @Composable
    private fun Symbol() = Icon(Icons.Rounded.BatteryAlert, contentDescription = null, modifier = Modifier.size(44.dp))

    @Composable
    private fun OkButton() {
        val scheme = MaterialTheme.colorScheme
        Button(
            onClick = ::closeNow,
            modifier = Modifier.widthIn(min = 88.dp).heightIn(min = 56.dp),
            colors = ButtonDefaults.buttonColors(containerColor = scheme.error, contentColor = scheme.onError)
        ) {
            Text("OK", style = MaterialTheme.typography.titleMedium)
        }
    }
}
