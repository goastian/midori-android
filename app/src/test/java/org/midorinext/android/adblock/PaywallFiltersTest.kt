package org.midorinext.android.adblock

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class PaywallFiltersTest {
    private val root = File("src/main/assets/adblock")

    @Test
    fun compatibilityScriptletsRequireThePaywallSubscriptionAndAdBlocking() {
        val config = AdBlockConfiguration(officialEnabled = setOf(OfficialFilterCatalog.BYPASS_PAYWALLS_ID))
        val rule = PaywallCompatibility.scriptlets(config).single()
        assertEquals(listOf("nytimes.com"), rule.included)
        assertEquals("ubo/set-constant.js", rule.id)
        assertEquals(listOf("__preloadedData.config.isOptimisticallyTruncated", "false"), rule.args)
        assertTrue(PaywallCompatibility.scriptlets(config.copy(officialEnabled = emptySet())).isEmpty())
        assertTrue(PaywallCompatibility.scriptlets(config.copy(level = BlockingLevel.OFF)).isEmpty())
        assertTrue(PaywallCompatibility.scriptlets(config.copy(level = BlockingLevel.TRACKERS)).isEmpty())
    }

    @Test
    fun paywallFilteringIsEnabledByDefaultAndKeepsSiteExceptions() {
        val source = checkNotNull(OfficialFilterCatalog.get("bypass-paywalls-clean"))
        assertFalse(source.tracker)
        assertTrue(source.defaultEnabled)
        assertNotNull(source.fallbackAsset)
        for (language in listOf("en", "es", "pt", "fr", "de")) {
            assertTrue(source.id in OfficialFilterCatalog.defaults(language))
        }
        val config = AdBlockConfiguration(officialEnabled = setOf(source.id),
            siteLevels = mapOf("asia.nikkei.com" to BlockingLevel.OFF))
        assertEquals(BlockingLevel.OFF, config.levelFor("https://asia.nikkei.com/story"))
        assertEquals(BlockingLevel.TRACKERS_AND_ADS, config.levelFor("https://example.org/story"))
        assertTrue(config.copy(officialEnabled = config.officialEnabled - source.id).officialEnabled.isEmpty())
    }

    @Test
    fun bundledPaywallRulesBlockScriptsAndPreserveScopedCosmeticsAndScriptlets() {
        val rules = parseHostSource(File(root, "bpc-paywall-filter.txt").readText(), trusted = true)
        assertTrue(rules.scriptlets.any {
            "asia.nikkei.com" in it.included && it.id == "ubo/remove-class.js" &&
                it.args == listOf("tp-modal-open", "body.tp-modal-open", "stay")
        })
        val compiled = NativeFilterRules.fromCompiled(File(root, "compiled/bypass-paywalls-clean.json").readText()) {
            File(root, "compiled/bypass-paywalls-clean.engine")
        }
        assertEquals(rules.scriptlets, compiled.scriptlets)
        RustFilterEngine.compileFiles(listOf(checkNotNull(compiled.engine).file)).use { original ->
            RustFilterEngine.restore(original.serialize()).use { restored ->
                for (engine in listOf(original, restored)) {
                    assertTrue(engine.query("https://axate.io/paywall.js", "https://example.org/", "script").getBoolean("cancel"))
                    assertFalse(engine.query("https://axate.io/photo.jpg", "https://example.org/", "image").getBoolean("cancel"))
                    val selectors = engine.cosmetics("https://asia.nikkei.com/story").getJSONArray("hide_selectors").toString()
                    assertTrue(selectors.contains("div.tp-modal"))
                    assertTrue(selectors.contains("div.tp-backdrop"))
                    assertFalse(engine.cosmetics("https://example.org/story").getJSONArray("hide_selectors").toString().contains("div.tp-modal"))
                }
            }
        }
    }
}
