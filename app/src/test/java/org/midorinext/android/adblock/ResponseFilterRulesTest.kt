package org.midorinext.android.adblock

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResponseFilterRulesTest {
    @Test
    fun scopedRulesSurviveCompilationAndRespectExceptionsAndTrust() {
        val lines = """
            example.org,~shop.example.org##^script:has-text(AdProbe)
            guest.example.org#@#^script:has-text(AdProbe)
            example.org##^responseheader(Refresh)
            example.org##^responseheader(content-security-policy)
            !#if cap_html_filtering
            ||example.org/payload${'$'}xhr,1p,replace=/before,after/clean/g
            !#endif
            ||example.org/payload${'$'}xhr,replace=/ignored/bad/
            ||example.org/payload${'$'}xhr,replace=/ignored/bad/,badfilter
            @@||example.org/payload-exception${'$'}xhr,replace
            !#if env_desktop
            example.org##^script#desktop
            !#endif
        """.trimIndent()
        val compiled = parseHostSource(lines, trusted = true).compiled().toString()
        val rules = ResponseFilterRules(NativeFilterRules.fromCompiled(compiled).responseRules)
        val document = rules.decision(request("https://example.org/", "document"), JSONObject())!!
        assertEquals("script:has-text(AdProbe)", document.getJSONArray("html").getString(0))
        assertEquals("refresh", document.getJSONArray("removeHeaders").getString(0))
        assertEquals(1, document.getJSONArray("removeHeaders").length())
        for (host in listOf("shop.example.org", "guest.example.org")) {
            assertFalse(rules.decision(request("https://$host/", "document"), JSONObject())!!.has("html"))
        }
        assertNull(rules.decision(request("https://example.org/", "document"), JSONObject().put("documentException", true)))
        val payload = request("https://example.org/payload", "xmlhttprequest")
        assertEquals("/before,after/clean/g", rules.decision(payload, JSONObject())!!.getJSONArray("replace").getString(0))
        assertNull(rules.decision(payload, JSONObject().put("thirdParty", true)))
        assertNull(rules.decision(request("https://example.org/payload-exception", "xmlhttprequest"), JSONObject()))
        val custom = ResponseFilterRules(parseHostSource(lines).responseRules)
        assertTrue(custom.replacementHosts.isEmpty())
        assertNull(custom.decision(payload, JSONObject()))
    }

    private fun request(url: String, type: String) = JSONObject()
        .put("url", url).put("type", type).put("method", "GET").put("source", "https://example.org/")
}
