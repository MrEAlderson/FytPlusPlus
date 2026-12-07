package de.marcely.fytplusplus

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import de.marcely.fytplusplus.assistant.AssistantButtonActivity
import de.marcely.fytplusplus.util.PreferenceManager
import de.marcely.fytplusplus.assistant.AssistantButton
import de.marcely.fytplusplus.assistant.ButtonRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class AssistantButtonTest {
    private val own = ComponentName("de.marcely.fytplusplus", "de.marcely.fytplusplus.assistant.AssistantButtonActivity")

    @Test
    fun route_isDerivedFromWhatTheButtonIntentResolvesTo() {
        assertEquals(ButtonRoute.FYT, AssistantButton.routeOf(own.packageName, own.className, own))
        assertEquals(ButtonRoute.SELECTOR, AssistantButton.routeOf("android", "com.android.internal.app.ResolverActivity", own))
        assertEquals(ButtonRoute.SELECTOR, AssistantButton.routeOf(null, null, own))
        assertEquals(ButtonRoute.OTHER_APP, AssistantButton.routeOf("org.stypox.dicio", "org.stypox.dicio.MainActivity", own))
    }

    @Before
    fun reset() = PreferenceManager.resetForTesting()

    @Test
    fun press_opensTheChosenAppDirectlyAndCloses() {
        PreferenceManager.getInstance(RuntimeEnvironment.getApplication()).assistantPackage = "org.stypox.dicio"

        val activity = Robolectric.buildActivity(AssistantButtonActivity::class.java).setup().get()

        val started = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_ASSIST, started.action)
        assertEquals("org.stypox.dicio", started.`package`)
        assertTrue(activity.isFinishing)
    }

    @Test
    fun buttonTarget_isEnabledOnlyWithTheFixOnAndAnAppChosen() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = PreferenceManager.getInstance(context)
        val component = ComponentName(context, AssistantButtonActivity::class.java)
        fun stateAfterSync(): Int {
            AssistantButton.sync(context)
            return context.packageManager.getComponentEnabledSetting(component)
        }

        prefs.isAssistantButtonFixEnabled = true
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, stateAfterSync())
        prefs.assistantPackage = "org.stypox.dicio"
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, stateAfterSync())
        prefs.isAssistantButtonFixEnabled = false
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, stateAfterSync())
    }

    @Test
    fun claimCommand_quotesEveryArgumentAndListsAllOfferedActivities() {
        val nested = ComponentName("a.b", "a.b.Main\$Voice")

        assertEquals(
            "CLASSPATH='/data/app/x==/base.apk' app_process /system/bin " +
                "de.marcely.fytplusplus.assistant.PreferredActivityTool 0 " +
                "'${own.flattenToString()}' '${own.flattenToString()}' 'a.b/a.b.Main\$Voice'",
            AssistantButton.claimCommand("/data/app/x==/base.apk", 0, own, listOf(own, nested))
        )
    }
}
