package de.marcely.fytplusplus

import android.app.Application
import android.content.Context
import de.marcely.fytplusplus.util.Strings

/** What Robolectric runs instead of [FytApplication]: gives the tests the app's texts and nothing else. */
class TestApplication : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        Strings.init(this)
    }
}
