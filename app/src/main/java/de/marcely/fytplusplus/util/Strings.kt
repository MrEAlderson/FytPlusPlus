package de.marcely.fytplusplus.util

import android.annotation.SuppressLint
import android.content.Context
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes

/**
 * The app's texts in the system's language, for code outside of composables: view models, services and
 * the event history. Composables use `stringResource`.
 *
 * Android gives the application context the new resources when the language changes, so a text must be
 * read when it is shown and not be kept in a `val` that is only set once.
 */
@SuppressLint("StaticFieldLeak") // The application context lives as long as the process.
object Strings {
    @Volatile
    internal var context: Context? = null
        private set

    /** Must run before anything asks for a text. */
    fun init(application: Context) {
        context = application
    }
}

/** Empty only where there is no app, such as in the previews of Android Studio. */
fun str(@StringRes id: Int, vararg args: Any?): String {
    val context = Strings.context ?: return ""
    return if (args.isEmpty()) context.getString(id) else context.getString(id, *args)
}

/** A text with a number in it, which many languages word in more than two ways. */
fun plural(@PluralsRes id: Int, count: Int, vararg args: Any?): String =
    Strings.context?.resources?.getQuantityString(id, count, *args).orEmpty()
