package de.marcely.fytplusplus.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Loads an app's icon as a [sizePx]×[sizePx] bitmap off the main thread.
 *
 * PackageManager icon lookups are binder calls plus resource decoding; doing them inside
 * composition blocked the UI thread for every visible row. The result is held only while the
 * row is composed, so no Drawables for all installed apps stay in ViewModel state.
 *
 * Returns null while loading or if the package has no loadable icon.
 */
@Composable
fun rememberAppIconBitmap(packageName: String, sizePx: Int): State<ImageBitmap?> {
    val context = LocalContext.current.applicationContext
    return produceState<ImageBitmap?>(initialValue = null, packageName, sizePx) {
        value = withContext(Dispatchers.IO) {
            try {
                context.packageManager
                    .getApplicationIcon(packageName)
                    .toBitmap(width = sizePx, height = sizePx)
                    .asImageBitmap()
            } catch (_: Exception) {
                null
            }
        }
    }
}
