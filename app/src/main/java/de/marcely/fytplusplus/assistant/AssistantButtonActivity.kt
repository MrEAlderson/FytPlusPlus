package de.marcely.fytplusplus.assistant

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import de.marcely.fytplusplus.R
import de.marcely.fytplusplus.util.AppScope
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Invisible target of the assistant button: opens the chosen assistant and closes itself.
 *
 * An assistant that is Android's digital assistant and has a voice interaction service is asked to
 * show its overlay. Every other app can only be started as a normal screen.
 *
 * With root the overlay is opened by a shell command and this activity closes before it is ever
 * shown. Without it, showAssist() needs a visible window, which Android animates along with the
 * overlay.
 */
class AssistantButtonActivity : Activity() {
    private var isStarted = false
    private var overlayDeadline = 0L
    private var pendingStep: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val packageName = PreferenceManager.getInstance(this).assistantPackage ?: return
        if (!intent.getBooleanExtra(EXTRA_WITHOUT_ROOT, false) &&
            isOverlayPossible(packageName) && AssistantButton.canShowOverlayAsRoot(this)
        ) {
            // Finishing here means no window and therefore no animation.
            isStarted = true
            showOverlayAsRoot(applicationContext)
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        if (isStarted) return
        isStarted = true

        val packageName = PreferenceManager.getInstance(this).assistantPackage
        if (packageName == null) {
            finish()
        } else if (isOverlayPossible(packageName)) {
            overlayDeadline = SystemClock.uptimeMillis() + OVERLAY_TIMEOUT_MS
            requestOverlay(packageName)
        } else {
            openDirectly(packageName)
        }
    }

    private fun isOverlayPossible(packageName: String): Boolean =
        AssistantButton.hasOverlay(this, packageName) && AssistantButton.isSystemAssistant(this, packageName)

    /** Outlives this activity. If root fails after all, comes back to do it the visible way. */
    private fun showOverlayAsRoot(context: Context) {
        AppScope.scope.launch(Dispatchers.IO) {
            if (!AssistantButton.showOverlayAsRoot()) {
                context.startActivity(
                    Intent(context, AssistantButtonActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra(EXTRA_WITHOUT_ROOT, true)
                )
            }
        }
    }

    override fun onDestroy() {
        pendingStep?.let(window.decorView::removeCallbacks)
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    /**
     * The system rejects showAssist() until it considers this activity visible, a moment after
     * onResume and even after window focus. So ask again every few milliseconds until it agrees.
     */
    private fun requestOverlay(packageName: String) {
        if (showAssist(Bundle())) {
            // Finishing at once can cancel the request before the system has handled it.
            later(FINISH_DELAY_MS) { finish() }
        } else if (SystemClock.uptimeMillis() < overlayDeadline) {
            later(RETRY_DELAY_MS) { requestOverlay(packageName) }
        } else {
            openDirectly(packageName)
        }
    }

    private fun later(delayMs: Long, step: () -> Unit) {
        val runnable = Runnable(step)
        pendingStep = runnable
        window.decorView.postDelayed(runnable, delayMs)
    }

    private fun openDirectly(packageName: String) {
        val isOpened = AssistantButton.launchIntents(this, packageName).any { intent ->
            try {
                startActivity(intent)
                true
            } catch (_: Exception) {
                false
            }
        }
        if (!isOpened) {
            Toast.makeText(this, str(R.string.assistant_button_activity_fyt_plus_plus_could_not), Toast.LENGTH_LONG).show()
        }
        finish()
    }

    private companion object {
        const val EXTRA_WITHOUT_ROOT = "without_root"
        const val RETRY_DELAY_MS = 25L
        const val OVERLAY_TIMEOUT_MS = 1_000L
        const val FINISH_DELAY_MS = 150L
    }
}
