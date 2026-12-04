package org.midorinext.android.adblock

internal object PaywallCompatibility {
    private val rules by lazy {
        listOf(checkNotNull(parseScriptletRule(
            "nytimes.com##+js(set-constant, __preloadedData.config.isOptimisticallyTruncated, false)",
            trusted = true,
        )))
    }

    fun scriptlets(config: AdBlockConfiguration): List<ScriptletRule> =
        if (OfficialFilterCatalog.BYPASS_PAYWALLS_ID in config.officialEnabled && config.hasAdBlockingSites()) rules
        else emptyList()
}
