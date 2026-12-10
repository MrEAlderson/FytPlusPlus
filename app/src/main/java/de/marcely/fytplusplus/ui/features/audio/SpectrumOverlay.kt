package de.marcely.fytplusplus.ui.features.audio

import android.content.Context
import android.graphics.PixelFormat
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import de.marcely.fytplusplus.ui.theme.FytPlusPlusTheme
import de.marcely.fytplusplus.util.PreferenceManager
import kotlin.math.roundToInt

/**
 * The spectrum in a window of its own, above whatever else is on the screen, to watch while the music
 * app is open. It can be dragged around and closed, and is gone when the process ends.
 *
 * Needs the "display over other apps" permission. All calls belong on the main thread.
 */
object SpectrumOverlay {
    private const val TAG = "SpectrumOverlay"
    private const val WIDTH_DP = 420

    /** The sibilance range marked in the window, which the slider keeps up to date. */
    var range by mutableStateOf(5000f..12000f)

    var isShown by mutableStateOf(false)
        private set

    private var window: ComposeView? = null
    private var owner: OverlayOwner? = null

    // Where it was left, in pixels.
    private var x = 40
    private var y = 80

    /** @return whether the window is up */
    fun show(context: Context): Boolean {
        if (isShown) return true
        val app = context.applicationContext
        val windows = app.getSystemService(WindowManager::class.java)
        val density = app.resources.displayMetrics.density
        val params = WindowManager.LayoutParams(
            (WIDTH_DP * density).roundToInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // Not focusable: keys and touches next to it still reach the app below.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).also {
            it.gravity = Gravity.TOP or Gravity.START
            it.x = x
            it.y = y
        }

        val themeMode = PreferenceManager.getInstance(app).appThemeMode
        val viewOwner = OverlayOwner()
        val view = ComposeView(app)
        view.setViewTreeLifecycleOwner(viewOwner)
        view.setViewTreeSavedStateRegistryOwner(viewOwner)

        // Raw coordinates: the window moves under the finger, so those within it would jump.
        var grabX = 0f
        var grabY = 0f
        fun drag(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    grabX = event.rawX - params.x
                    grabY = event.rawY - params.y
                }

                MotionEvent.ACTION_MOVE -> if (isShown) {
                    val screen = app.resources.displayMetrics
                    x = (event.rawX - grabX).roundToInt().coerceIn(0, (screen.widthPixels - view.width).coerceAtLeast(0))
                    y = (event.rawY - grabY).roundToInt().coerceIn(0, (screen.heightPixels - view.height).coerceAtLeast(0))
                    params.x = x
                    params.y = y
                    windows.updateViewLayout(view, params)
                }
            }
            return true
        }

        view.setContent {
            FytPlusPlusTheme(themeMode = themeMode) {
                Content(::drag)
            }
        }

        return try {
            windows.addView(view, params)
            window = view
            owner = viewOwner
            viewOwner.lifecycle.currentState = Lifecycle.State.RESUMED
            isShown = true
            true
        } catch (e: Exception) {
            Log.w(TAG, "Could not open the overlay", e)
            false
        }
    }

    fun close() {
        val view = window ?: return
        isShown = false
        window = null
        // Ends the capture.
        owner?.lifecycle?.currentState = Lifecycle.State.DESTROYED
        owner = null
        view.context.getSystemService(WindowManager::class.java).removeView(view)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Content(onDrag: (MotionEvent) -> Boolean) {
        val draggable = Modifier.pointerInteropFilter(onTouchEvent = onDrag)
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 6.dp
        ) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).then(draggable).padding(vertical = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.DragIndicator, contentDescription = null)
                            Text("Drag to move", style = MaterialTheme.typography.titleSmall)
                        }
                    }
                    IconButton(onClick = ::close) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close the overlay")
                    }
                }
                Box(draggable) {
                    LiveSpectrum(range, graphHeight = 120.dp)
                }
            }
        }
    }

    /** What Compose needs of its host, which for a bare window is nobody else. */
    private class OverlayOwner : LifecycleOwner, SavedStateRegistryOwner {
        override val lifecycle = LifecycleRegistry(this)
        private val savedState = SavedStateRegistryController.create(this).also { it.performRestore(null) }
        override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry
    }
}
