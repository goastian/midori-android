package org.midorinext.android

import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.midorinext.android.adblock.*

class PaywallDefaultsDeviceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext

    private fun withPreferences(test: (Context) -> Unit) {
        val preferences = "paywall-defaults-${UUID.randomUUID()}"
        val context = object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(preferences, mode)
        }
        try {
            test(context)
        } finally {
            app.deleteSharedPreferences(preferences)
        }
    }

    @Test
    fun existingProfilesReceiveTheDefaultOnceAndKeepLaterDisabling() = withPreferences { context ->
        context.getSharedPreferences("native_adblock", Context.MODE_PRIVATE).edit()
            .putStringSet("official_sources", setOf("easylist"))
            .putString("level", BlockingLevel.OFF.name)
            .commit()
        val settings = AdBlockSettings(context)
        val paywalls = OfficialFilterCatalog.BYPASS_PAYWALLS_ID
        assertEquals(setOf("easylist", paywalls), settings.current.officialEnabled)
        assertEquals(BlockingLevel.OFF, settings.current.level)
        settings.setOfficialEnabled(paywalls, false)
        assertEquals(setOf("easylist"), AdBlockSettings(context).current.officialEnabled)
        settings.setOfficialEnabled(paywalls, true)
        assertEquals(setOf("easylist", paywalls), AdBlockSettings(context).current.officialEnabled)
    }

    @Test
    fun newProfilesIncludePaywallFiltersAndPreserveAnExplicitOptOut() = withPreferences { context ->
        val settings = AdBlockSettings(context)
        val paywalls = OfficialFilterCatalog.BYPASS_PAYWALLS_ID
        assertTrue(paywalls in settings.current.officialEnabled)
        settings.setOfficialEnabled(paywalls, false)
        assertFalse(paywalls in AdBlockSettings(context).current.officialEnabled)
    }

    @Test
    fun packagedPaywallFiltersRunOnTheAndroidNativeLibrary() {
        val file = File.createTempFile("paywall-", ".engine", app.cacheDir)
        try {
            app.assets.open("adblock/compiled/bypass-paywalls-clean.engine").use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
            RustFilterEngine.compileFiles(listOf(file)).use { engine ->
                assertTrue(engine.query("https://axate.io/paywall.js", "https://example.org/", "script").getBoolean("cancel"))
                assertFalse(engine.query("https://axate.io/photo.jpg", "https://example.org/", "image").getBoolean("cancel"))
                assertTrue(engine.cosmetics("https://asia.nikkei.com/story").getJSONArray("hide_selectors").toString().contains("div.tp-modal"))
                assertFalse(engine.cosmetics("https://example.org/story").getJSONArray("hide_selectors").toString().contains("div.tp-modal"))
            }
        } finally {
            file.delete()
        }
    }
}
