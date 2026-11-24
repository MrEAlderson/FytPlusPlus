package de.marcely.fytplusplus.ui.common

import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Upper bound for cached icon bitmaps (a 96 px ARGB icon is ~36 KB, so roughly 100+ icons). */
private const val ICON_CACHE_MAX_BYTES = 4 * 1024 * 1024

/**
 * Icons already decoded in this process, keyed by package and size. Rows of the "add app" list are
 * disposed when they scroll out of view; without this, scrolling back decoded every icon again.
 * Bounded by bytes; an icon changed by an app update shows up after FYT++ restarts.
 */
private val iconCache = object : LruCache<String, ImageBitmap>(ICON_CACHE_MAX_BYTES) {
    override fun sizeOf(key: String, value: ImageBitmap): Int = value.asAndroidBitmap().byteCount
}

private fun iconCacheKey(packageName: String, sizePx: Int) = "$packageName@$sizePx"

/**
 * Loads an app's icon as a [sizePx]×[sizePx] bitmap off the main thread.
 *
 * PackageManager icon lookups are binder calls plus resource decoding; doing them inside
 * composition blocked the UI thread for every visible row. Decoded icons are kept in a small
 * bounded cache, so no Drawables for all installed apps stay in ViewModel state.
 *
 * Returns null while loading or if the package has no loadable icon.
 */
@Composable
fun rememberAppIconBitmap(packageName: String, sizePx: Int): State<ImageBitmap?> {
    val context = LocalContext.current.applicationContext
    val key = iconCacheKey(packageName, sizePx)
    return produceState(initialValue = iconCache.get(key), packageName, sizePx) {
        iconCache.get(key)?.let {
            value = it
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            try {
                context.packageManager
                    .getApplicationIcon(packageName)
                    .toBitmap(width = sizePx, height = sizePx)
                    .asImageBitmap()
                    .also { iconCache.put(key, it) }
            } catch (_: Exception) {
                null
            }
        }
    }
}
