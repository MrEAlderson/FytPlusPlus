package de.marcely.fytplusplus.util

import android.app.Service
import android.content.Intent
import android.os.IBinder

/**
 * Exists only to be found. When the unit goes to sleep, FYT's `com.syu.ms` force-stops every running
 * app, except (among a few others) packages that answer a query for input method services. A
 * force-stopped app loses its alarms and receivers, so ACC ON reaches nobody.
 *
 * It is not a keyboard: Android ignores an input method service that does not require
 * BIND_INPUT_METHOD, so this never shows up anywhere and is never started.
 *
 * `persist.lsec.appid_ignore` (see [SleepCleanupExemption]) is not consulted by that cleanup.
 */
class SleepKillExemption : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
}
