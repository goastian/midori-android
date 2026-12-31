package org.midorinext.android.newtab

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.runBlocking
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.MutableHeaders
import mozilla.components.concept.fetch.Request
import mozilla.components.concept.fetch.Response
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class HomeAdsRepositoryTest {
    private data class Reply(val status: Int, val body: String = "", val headers: Map<String, String> = emptyMap())
    private data class Call(val path: String, val method: Request.Method, val etag: String?, val body: String?, val contract: String?)

    private class Fixture(vararg responses: Reply, resultPilot: Boolean = false) {
        private val queue = ArrayDeque(responses.toList())
        val calls = mutableListOf<Call>()
        val waits = mutableListOf<Long>()
        val stored = mutableMapOf<String, String?>()

        private val client = object : Client() {
            override fun fetch(request: Request): Response {
                calls += Call(URI(request.url).path, request.method, request.headers?.get("If-None-Match"),
                    request.body?.useStream { it.bufferedReader().readText() }, request.headers?.get("X-Ads-Contract"))
                val reply = queue.removeFirst()
                val headers = MutableHeaders().apply { reply.headers.forEach { (key, value) -> append(key, value) } }
                return Response(request.url, reply.status, headers, Response.Body(reply.body.byteInputStream()))
            }
        }
        private val editor = proxy(SharedPreferences.Editor::class.java) { self, name, args ->
            when (name) {
                "putString" -> self.also { stored[args[0] as String] = args[1] as String? }
                "remove" -> self.also { stored.remove(args[0] as String) }
                "apply" -> null
                else -> error(name)
            }
        }
        private val prefs = lazy {
            proxy(SharedPreferences::class.java) { _, name, args ->
                when (name) {
                    "getString" -> stored[args[0] as String] ?: args[1]
                    "edit" -> editor
                    else -> error(name)
                }
            }
        }
        val repository = HomeAdsRepository({ client }, prefs, { "mobile" }, { waits.add(it) }, resultPilot)

        private fun <T> proxy(type: Class<T>, run: (Any, String, Array<out Any?>) -> Any?): T =
            requireNotNull(type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
                run(self, method.name, args ?: emptyArray())
            }))
    }

    @Test fun result_pilot_accepts_android_cpa_and_cpi_without_charging_the_click() = runBlocking {
        for ((model, scope) in listOf("cpa" to "confirmed_action", "cpi" to "confirmed_acquisition")) {
            val payload = JSONObject(decision(1, "a".repeat(64)))
                .put("contract_version", "ads-channel-v2").put("surface", "android_home")
            val billing = payload.getJSONObject("billing").put("model", model).put("charge_scope", scope)
                .put("impression_charge_micros", 0).put("click_charge_micros", 0)
            if (model == "cpi") {
                payload.put("attribution_token", JSONObject.NULL)
                    .put("destination", JSONObject().put("type", "app_store").put("platform", "android"))
            }
            val valid = payload.toString()
            billing.put("click_charge_micros", 1)
            val f = Fixture(Reply(200, valid), Reply(200, payload.toString()), resultPilot = true)
            assertEquals("decision-1", f.repository.decision("bookmark", Locale.ENGLISH)?.decisionId)
            assertEquals("ads-channel-v2", f.calls.first().contract)
            assertTrue(runCatching { f.repository.decision("bookmark", Locale.ENGLISH) }.isFailure)
            assertTrue(runCatching { parseHomeAdDecision(JSONObject(valid), "bookmark") }.isFailure)
        }
    }

    private fun decision(id: Int, version: String, compact: Boolean = false): String {
        val json = JSONObject().put("contract_version", "ads-channel-v1").put("ad_id", 42)
            .put("creative_contract", "ads-creative-v1").put("creative_version", version)
            .put("creative_unchanged", compact).put("decision_id", "decision-$id")
            .put("request_id", "request-$id").put("opportunity_id", "opportunity-$id")
            .put("impression_token", "token-$id").put("attribution_token", "attribution-$id")
            .put("expires_at", System.currentTimeMillis() / 1000 + 3600)
            .put("destination_url", "$HOME_ADS_ORIGIN/api/v1/ads/click/$id")
            .put("billing", JSONObject("""{"model":"vcpm","funding_type":"house","amount_micros":0,"currency":"USD"}"""))
        if (!compact) json.put("title", "Title $id").put("bookmark_key", "bookmark").put("format_id", "newtab_icon_v1")
            .put("placement", "new_tab").put("channel", "midori_tab").put("icon_url", "$HOME_ADS_ORIGIN/icon")
            .put("disclosure_required", false)
        return json.toString()
    }

    @Test fun catalog_and_creative_revalidation_issue_distinct_decisions() = runBlocking {
        val catalog = """{"contract_version":"ads-bookmarks-v1","bookmarks":[{"key":"bookmark","title":"Title","url":"https://example.org","category":"general","icon_url":"$HOME_ADS_ORIGIN/icon","default":true,"suggested":true}]}"""
        val version = "a".repeat(64)
        val f = Fixture(Reply(200, catalog, mapOf("ETag" to "\"one\"")), Reply(304),
            Reply(200, decision(1, version)), Reply(200, decision(2, version, true)), Reply(200, decision(3, "b".repeat(64))))
        val first = f.repository.catalog(Locale.ENGLISH)
        assertEquals("bookmark", first.single().key)
        assertEquals(first, f.repository.catalog(Locale.ENGLISH))
        assertEquals("\"one\"", f.calls[1].etag)
        val decisions = (1..3).map { requireNotNull(f.repository.decision("bookmark", Locale.ENGLISH)) }
        assertEquals(listOf("Title 1", "Title 1", "Title 3"), decisions.map { it.title })
        assertEquals(listOf("decision-1", "decision-2", "decision-3"), decisions.map { it.decisionId })
        assertEquals(listOf("catalog", "catalog", "newtab", "lease", "lease"), f.calls.map { it.path.substringAfterLast('/') })
        assertEquals(listOf(Request.Method.GET, Request.Method.POST, Request.Method.POST), f.calls.drop(2).map { it.method })
        assertEquals(version, JSONObject(f.calls[3].body!!).getString("creative_version"))
        assertFalse(f.stored.values.any { it?.contains("impression_token") == true || it?.contains("decision_id") == true })
    }

    @Test fun retries_keep_the_event_id_and_honor_seconds_and_http_dates() = runBlocking {
        for (status in listOf(429, 503)) {
            val f = Fixture(Reply(status, headers = mapOf("Retry-After" to "9")), Reply(201))
            val ad = parseHomeAdDecision(JSONObject(decision(1, "a".repeat(64))), "bookmark")
            assertTrue(f.repository.dismissed(ad))
            assertEquals(listOf(9000L), f.waits)
            assertEquals(f.calls.first().body, f.calls.last().body)
            assertTrue(JSONObject(f.calls.first().body!!).getString("event_id").isNotEmpty())
        }
        assertEquals(12000L, homeAdsRetryDelay("Thu, 01 Jan 1970 00:00:12 GMT", 0))
    }

    @Test fun delivery_retries_a_rejection_and_stops_on_a_definitive_error() = runBlocking {
        for (status in listOf(429, 503)) {
            val f = Fixture(Reply(status, headers = mapOf("Retry-After" to "2")), Reply(204))
            assertNull(f.repository.decision("bookmark", Locale.ENGLISH))
            assertEquals(listOf(2000L), f.waits)
            assertEquals(f.calls.first(), f.calls.last())
        }
        val f = Fixture(Reply(403))
        assertTrue(runCatching { f.repository.decision("bookmark", Locale.ENGLISH) }.isFailure)
        assertEquals(1, f.calls.size)
    }

    @Test fun permanent_errors_and_retry_delays_past_expiry_stop_the_impression() = runBlocking {
        for (reply in listOf(Reply(422), Reply(503, headers = mapOf("Retry-After" to "99999")))) {
            val f = Fixture(reply)
            val ad = parseHomeAdDecision(JSONObject(decision(1, "a".repeat(64))), "bookmark")
            assertFalse(f.repository.impression(ad))
            assertEquals(1, f.calls.size)
            assertTrue(f.waits.isEmpty())
        }
    }
}
