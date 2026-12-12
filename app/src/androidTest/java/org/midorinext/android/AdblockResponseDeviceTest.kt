package org.midorinext.android

import android.os.Bundle
import android.os.Debug
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mozilla.components.browser.state.action.TabListAction
import mozilla.components.lib.state.ext.flow
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.midorinext.android.adblock.BlockingLevel
import org.midorinext.android.adblock.NativeFilterRules
import org.midorinext.android.adblock.NativeFilterSources
import org.midorinext.android.adblock.parseHostSource

class AdblockResponseDeviceTest {
    @Test
    fun geckoFiltersResponsesAndKeepsLargeDocumentsIntact(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as MidoriApplication
        val prefs = PreferenceManager.getDefaultSharedPreferences(app)
        val onboardingKey = app.getString(R.string.pref_key_show_onboarding)
        val onboarding = prefs.getBoolean(onboardingKey, true)
        val settings = app.adBlockSettings.get()
        val original = settings.current
        val source = "https://midori-response.invalid/${System.nanoTime()}"
        val server = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
        val clients = Executors.newCachedThreadPool()
        val adRequests = AtomicInteger()
        var fixtureTab: String? = null
        var scenario: ActivityScenario<MainActivity>? = null
        var originalSelection: String? = null
        clients.submit {
            while (!server.isClosed) {
                try {
                    val socket = server.accept()
                    clients.submit handle@ {
                        try {
                            socket.use {
                                it.soTimeout = 5_000
                                val reader = it.getInputStream().bufferedReader()
                                val path = reader.readLine()?.split(' ')?.getOrNull(1) ?: return@handle
                                while (!reader.readLine().isNullOrEmpty()) Unit
                                val resource = path.substringBefore('?')
                                val sample = path.substringAfter('?', "unknown")
                                val large = resource == "/large"
                                val contentType = when (resource) {
                                    "/ad-script.js" -> "application/javascript"
                                    "/fixture.json", "/exception.json" -> "application/json"
                                    else -> "text/html; charset=utf-8"
                                }
                                val raw = when (resource) {
                                    "/ad-script.js" -> {
                                        adRequests.incrementAndGet()
                                        Thread.sleep(130)
                                        "globalThis.adRan = true;"
                                    }
                                    "/fixture.json", "/exception.json" -> """{"placement":"advertising","message":"Bogotá"}"""
                                    else -> article(sample, large)
                                }.toByteArray()
                                val gzip = resource == "/compressed"
                                val body = if (gzip) ByteArrayOutputStream().apply {
                                    GZIPOutputStream(this).use { stream -> stream.write(raw) }
                                }.toByteArray() else raw
                                val encoding = if (gzip) "Content-Encoding: gzip\r\n" else ""
                                val refresh = if (resource == "/refresh") "Refresh: 0; url=/redirected?$sample\r\n" else ""
                                val cookie = if (contentType.startsWith("text/html")) "Set-Cookie: midori_response_${sample}=1; Path=/\r\n" else ""
                                val length = if (large) "" else "Content-Length: ${body.size}\r\n"
                                it.getOutputStream().apply {
                                    write(("HTTP/1.1 200 OK\r\nContent-Type: $contentType\r\nCache-Control: no-store\r\n" +
                                        "$length$encoding$refresh${cookie}Connection: close\r\n\r\n").toByteArray())
                                    write(body)
                                    flush()
                                }
                            }
                        } catch (_: IOException) { }
                    }
                } catch (_: IOException) { }
            }
        }
        try {
            prefs.edit().putBoolean(onboardingKey, false).commit()
            original.officialEnabled.forEach { settings.setOfficialEnabled(it, false) }
            original.sources.filter { it.enabled }.forEach { settings.setSourceEnabled(it.url, false) }
            settings.setSiteLevel("127.0.0.1", null)
            settings.setLevel(BlockingLevel.TRACKERS_AND_ADS)
            assertTrue(settings.addSource(source, tracker = false))
            instrumentation.runOnMainSync { app.initializeBrowser("adblock_response_test", restoreSession = true) }
            scenario = ActivityScenario.launch(MainActivity::class.java)
            val store = app.store.get()
            withTimeout(30_000) { store.flow().first { it.restoreComplete } }
            originalSelection = store.state.selectedTabId
            val feature = app.nativeContentBlockingFeature.get()
            val sources = feature.javaClass.getDeclaredField("sources").apply { isAccessible = true }.get(feature) as NativeFilterSources
            val putRules = sources.javaClass.getDeclaredMethod("putRules", String::class.java, NativeFilterRules::class.java)
                .apply { isAccessible = true }
            withTimeout(60_000) { sources.ready.await(); feature.ready.await() }
            sources.prepareEngines(settings.current)
            putRules.invoke(sources, source, parseHostSource("""
                127.0.0.1##^script#ad-script
                127.0.0.1##^responseheader(set-cookie)
                127.0.0.1##^responseheader(refresh)
                ||127.0.0.1^*/fixture.json${'$'}xhr,1p,replace=/advertising/editorial/
                ||127.0.0.1^*/exception.json${'$'}xhr,replace=/advertising/editorial/
                @@||127.0.0.1^*/exception.json${'$'}xhr,replace
                @@||127.0.0.1^*/excepted${'$'}document
            """.trimIndent(), trusted = true))

            suspend fun awaitPolicy() = withTimeout(30_000) {
                while (!feature.awaitConfiguration()) Unit
            }

            suspend fun load(path: String, sample: String): JSONObject {
                val url = "http://127.0.0.1:${server.localPort}/$path?$sample"
                instrumentation.runOnMainSync {
                    val tabId = fixtureTab
                    if (tabId == null) fixtureTab = app.tabsUseCases.get().addTab(url, selectTab = true, private = true)
                    else app.sessionUseCases.get().loadUrl(url, sessionId = tabId)
                }
                val tabId = checkNotNull(fixtureTab)
                val state = withTimeout(60_000) { store.flow().first { state ->
                    state.tabs.find { it.id == tabId }?.content?.title?.startsWith("{\"sample\":\"$sample\"") == true
                } }
                return JSONObject(state.tabs.first { it.id == tabId }.content.title).put("mainPssKiB", Debug.getPss())
            }

            val controls = mutableListOf<JSONObject>()
            val filtered = mutableListOf<JSONObject>()
            awaitPolicy()
            val warmup = load("article", "warmup")
            assertFalse(warmup.toString(), warmup.has("error"))
            val initialAdRequests = adRequests.get()
            repeat(6) { iteration ->
                for (enabled in listOf(iteration % 2 == 0, iteration % 2 != 0)) {
                    val row = load(if (enabled) "article" else "excepted", "sample${iteration}_$enabled")
                    assertFalse(row.toString(), row.has("error"))
                    if (enabled) {
                        assertTrue(row.toString(), row.getString("payload") in setOf("editorial", "advertising"))
                    } else {
                        assertTrue(row.toString(), row.getBoolean("ad"))
                        assertEquals(row.toString(), "advertising", row.getString("payload"))
                    }
                    assertEquals(row.toString(), "advertising", row.getString("exception"))
                    assertEquals(row.toString(), !enabled, row.getBoolean("cookie"))
                    assertTrue(row.toString(), row.getDouble("fcp") > 0)
                    (if (enabled) filtered else controls).add(row)
                }
            }
            val htmlApplied = filtered.count { !it.getBoolean("ad") }
            val replaceApplied = filtered.count { it.getString("payload") == "editorial" }
            assertTrue("HTML filtering applied in $htmlApplied of six loads: $filtered", htmlApplied >= 4)
            assertTrue("JSON replacement applied in $replaceApplied of six loads: $filtered", replaceApplied >= 4)
            assertEquals("Only complete pass-through pages fetch the ad script", 12 - htmlApplied, adRequests.get() - initialAdRequests)
            settings.setSiteLevel("127.0.0.1", BlockingLevel.OFF)
            awaitPolicy()
            val disabled = load("article", "site_off")
            assertTrue(disabled.toString(), disabled.getBoolean("ad"))
            assertTrue(disabled.toString(), disabled.getBoolean("cookie"))
            assertEquals(disabled.toString(), "advertising", disabled.getString("payload"))
            settings.setSiteLevel("127.0.0.1", null)
            awaitPolicy()
            val large = load("large", "large")
            assertTrue(large.toString(), large.getBoolean("ad"))
            assertTrue(large.toString(), large.getInt("padding") > 256 * 1024)
            val compressed = mutableListOf(load("compressed", "gzip"))
            if (compressed.single().getBoolean("ad")) compressed += load("compressed", "gzip_retry")
            assertTrue(compressed.toString(), compressed.any { !it.getBoolean("ad") })
            val refresh = load("refresh", "refresh")
            assertEquals(refresh.toString(), "/refresh", refresh.getString("path"))
            val excepted = load("excepted", "site_exception")
            assertTrue(excepted.toString(), excepted.getBoolean("ad"))
            assertTrue(excepted.toString(), excepted.getBoolean("cookie"))
            assertEquals(excepted.toString(), "advertising", excepted.getString("payload"))
            instrumentation.sendStatus(2, Bundle().apply {
                putString("adblock_response", JSONObject().put("control", JSONArray(controls)).put("filtered", JSONArray(filtered))
                    .put("htmlApplied", htmlApplied).put("replaceApplied", replaceApplied)
                    .put("large", large).put("compressed", JSONArray(compressed)).put("refresh", refresh)
                    .put("warmup", warmup).put("siteOff", disabled).put("documentException", excepted).toString())
            })
        } finally {
            val store = app.store.get()
            fixtureTab?.let { store.dispatch(TabListAction.RemoveTabAction(it)) }
            if (originalSelection != null && store.state.tabs.any { it.id == originalSelection }) {
                store.dispatch(TabListAction.SelectTabAction(checkNotNull(originalSelection)))
            }
            scenario?.close()
            settings.removeSource(source)
            original.officialEnabled.forEach { settings.setOfficialEnabled(it, true) }
            original.sources.filter { it.enabled }.forEach { settings.setSourceEnabled(it.url, true) }
            settings.setSiteLevel("127.0.0.1", original.siteLevels["127.0.0.1"])
            settings.setLevel(original.level)
            prefs.edit().putBoolean(onboardingKey, onboarding).commit()
            server.close()
            clients.shutdownNow()
        }
    }

    private fun article(sample: String, large: Boolean): String = """
        <!doctype html><html lang="es"><head><meta charset="utf-8"><title>Crónica de Bogotá</title>
        <script id="ad-script" src="/ad-script.js"></script>
        <style>body{color:#263431;background:#f1f4ed;font:18px system-ui;margin:32px}article{max-width:44rem}</style>
        </head><body><article><h1>Crónica de Bogotá</h1>
        <p>Los recorridos a pie conectan los barrios con parques, bibliotecas y mercados locales.</p></article>
        <div id="padding" hidden>${if (large) "B".repeat(270 * 1024) else ""}</div>
        <script>
        const sample = "$sample";
        (async () => {
          const payload = await (await fetch("/fixture.json")).json();
          const exception = await (await fetch("/exception.json")).json();
          const deadline = performance.now() + 2500;
          let fcp = 0;
          while (!fcp && performance.now() < deadline) {
            fcp = performance.getEntriesByName('first-contentful-paint')[0]?.startTime || 0;
            if (!fcp) await new Promise(resolve => setTimeout(resolve, 25));
          }
          const nav = performance.getEntriesByType('navigation')[0];
          document.title = JSON.stringify({sample, fcp, dom: nav.domContentLoadedEventEnd, path: location.pathname,
            ad: globalThis.adRan === true, payload: payload.placement, exception: exception.placement,
            cookie: document.cookie.includes("midori_response_" + sample + "="),
            padding: document.querySelector("#padding").textContent.length});
        })().catch(error => { document.title = JSON.stringify({sample, error: String(error)}); });
        </script></body></html>
    """.trimIndent()
}
