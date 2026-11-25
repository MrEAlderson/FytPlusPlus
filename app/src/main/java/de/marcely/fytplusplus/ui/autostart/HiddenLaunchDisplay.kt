package de.marcely.fytplusplus.ui.autostart

import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display

/**
 * An invisible virtual display that auto-start apps can be launched on, so their start-up never
 * covers the real screen (experimental, see [AutoStartExecutor.HIDDEN_HOLD_MS]).
 *
 * It is a private display owned by FYT++. Frames rendered to it go into an [ImageReader] and are
 * thrown away right away (the reader must be drained, or the app's rendering would stall). It has
 * the same size and density as the main display, so apps don't get a configuration change when
 * they are moved over.
 *
 * Launching another app onto it needs `am start --display` from a caller with
 * INTERNAL_SYSTEM_WINDOW (root has it) and a firmware that allows activities on secondary displays.
 *
 * When it is [release]d, Android moves the apps on it to the main display (they are not closed).
 */
class HiddenLaunchDisplay private constructor(
    private val virtualDisplay: VirtualDisplay,
    private val imageReader: ImageReader,
    private val thread: HandlerThread
) {
    val displayId: Int = virtualDisplay.display.displayId

    @Volatile
    private var released = false

    fun release() {
        if (released) return
        released = true
        try { virtualDisplay.release() } catch (e: Exception) { Log.w(TAG, "Releasing virtual display failed", e) }
        try { imageReader.close() } catch (_: Exception) {}
        try { thread.quitSafely() } catch (_: Exception) {}
        Log.i(TAG, "Hidden display $displayId released.")
    }

    companion object {
        private const val TAG = "HiddenLaunchDisplay"
        private const val NAME = "FytPlusPlus-hidden-launch"

        /** Returns null if the display can't be created (it is then simply not used). */
        fun create(context: Context): HiddenLaunchDisplay? {
            var thread: HandlerThread? = null
            var reader: ImageReader? = null
            return try {
                val dm = context.getSystemService(DisplayManager::class.java) ?: return null
                val main = dm.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
                val metrics = DisplayMetrics()
                @Suppress("DEPRECATION")
                main.getRealMetrics(metrics)
                val width = metrics.widthPixels.coerceAtLeast(1)
                val height = metrics.heightPixels.coerceAtLeast(1)

                thread = HandlerThread("FytPlusPlus-HiddenDisplay").apply { start() }
                val handler = Handler(thread.looper)
                reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2).apply {
                    setOnImageAvailableListener({ r ->
                        try { r.acquireLatestImage()?.close() } catch (_: Exception) {}
                    }, handler)
                }

                // Flags 0 = private display: never mirrored, nothing else can show up on it.
                val vd = dm.createVirtualDisplay(NAME, width, height, metrics.densityDpi, reader.surface, 0)
                    ?: throw IllegalStateException("createVirtualDisplay returned null")
                HiddenLaunchDisplay(vd, reader, thread).also {
                    Log.i(TAG, "Hidden display ${it.displayId} created (${width}x$height @ ${metrics.densityDpi}dpi).")
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not create hidden display; launching normally.", e)
                try { reader?.close() } catch (_: Exception) {}
                try { thread?.quitSafely() } catch (_: Exception) {}
                null
            }
        }
    }
}
