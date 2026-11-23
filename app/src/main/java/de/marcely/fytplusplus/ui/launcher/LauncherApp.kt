package de.marcely.fytplusplus.ui.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap

/**
 * Model representing an installed launcher application on the system.
 */
data class LauncherApp(
    val label: String,
    val packageName: String,
    val activityName: String,
    val isDefault: Boolean = false,
    val icon: Drawable? = null,
    val isSystemApp: Boolean = false
) {
    val componentNameString: String
        get() = "$packageName/$activityName"
}

private const val MAX_ICON_PX = 192

/**
 * Safely converts an Android [Drawable] to a Jetpack Compose [ImageBitmap].
 */
fun Drawable.toImageBitmap(): ImageBitmap {
    if (this is BitmapDrawable && this.bitmap != null) {
        return this.bitmap.asImageBitmap()
    }
    // Cap the size: some vector/adaptive launcher icons report very large intrinsic sizes.
    val width = if (intrinsicWidth > 0) intrinsicWidth.coerceAtMost(MAX_ICON_PX) else 48
    val height = if (intrinsicHeight > 0) intrinsicHeight.coerceAtMost(MAX_ICON_PX) else 48
    val bitmap = createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    setBounds(0, 0, canvas.width, canvas.height)
    draw(canvas)
    return bitmap.asImageBitmap()
}
