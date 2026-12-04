package org.midorinext.android.adblock

import java.io.File
import java.util.concurrent.Executors
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class RustFilterEngineTest {
    private val resources get() = File("src/main/assets/adblock/redirect-resources.json").readText()

    @Test
    fun nativeBatchesPreserveRequestOrderExceptionsCspAndRewrittenUrls() {
        val filters = "||ads.example^${'$'}script\n@@||reader.example^${'$'}document\n" +
            "||news.example^${'$'}csp=img-src 'none'\n||news.example^${'$'}removeparam=campaign"
        RustFilterEngine.compile(listOf(filters)).use { original ->
            RustFilterEngine.restore(original.serialize()).use { restored ->
                val cases = listOf(
                    listOf("https://ads.example/a.js", "https://news.example/", "script"),
                    listOf("https://ads.example/a.js", "https://reader.example/", "script"),
                    listOf("https://news.example/story", "https://news.example/", "document"),
                    listOf("https://news.example/story?campaign=ads&id=1", "https://news.example/", "xmlhttprequest"),
                    listOf("https://ads.example/photo.jpg", "https://news.example/", "image"),
                )
                val inputs = List(32) { index ->
                    val (url, source, type) = cases[index % cases.size]
                    JSONObject().put("url", url).put("source", source).put("document", source)
                        .put("type", type).put("method", "GET")
                }
                for (engine in listOf(original, restored)) {
                    val responses = engine.queryBatch(inputs)
                    assertTrue(responses[0].getBoolean("cancel"))
                    assertFalse(responses[1].getBoolean("cancel"))
                    assertEquals("img-src 'none'", responses[2].getString("csp"))
                    assertEquals("https://news.example/story?id=1", responses[3].getString("redirectUrl"))
                    assertFalse(responses[4].getBoolean("cancel"))
                    for ((index, input) in inputs.withIndex()) {
                        val single = engine.query(input.getString("url"), input.getString("source"),
                            input.getString("type"), input.getString("method"), input.getString("document"))
                        assertEquals(single.toString(), responses[index].toString())
                    }
                    assertTrue(engine.queryBatch(emptyList()).isEmpty())
                    assertThrows(IllegalArgumentException::class.java) { engine.queryBatch(inputs + inputs.first()) }
                }
            }
        }
    }

    @Test
    fun cspFiltersAndTheirExceptionsPreserveThePageRequest() {
        RustFilterEngine.compile(listOf("||news.example^${'$'}csp=img-src 'none'\n@@||news.example/allowed^${'$'}csp")).use { engine ->
            val response = engine.query("https://news.example/article", "https://news.example/", "document")
            assertFalse(response.getBoolean("cancel"))
            assertEquals("img-src 'none'", response.getString("csp"))
            assertFalse(engine.query("https://news.example/allowed", "https://news.example/", "document").has("csp"))
        }
    }

    @Test
    fun bundledBinaryEnginesMatchTheCurrentSourcesAndPreserveBlocking() {
        val root = File("src/main/assets/adblock")
        val lists = OfficialFilterCatalog.all.filter { it.fallbackAsset != null }.map { source ->
            val rules = NativeFilterRules.fromCompiled(File(root, "compiled/${source.id}.json").readText()) { File(root, "compiled/${source.id}.engine") }
            val engine = checkNotNull(rules.engine) { source.id }
            assertEquals(source.id, engine.sha256, RustFilterEngine.sha256(engine.file.readBytes()))
            assertEquals(source.id, engine.length, engine.file.length())
            source to engine
        }
        for (selected in listOf(lists, lists.filter { it.first.tracker })) {
            val fingerprint = RustFilterEngine.fingerprint(selected.map { it.second }, RustFilterEngine.sha256(resources.toByteArray()))
            val file = File(root, "compiled/rust/$fingerprint.dat")
            assertTrue(file.path, file.isFile)
            RustFilterEngine.restoreFile(file, resources).use { engine ->
                assertTrue(engine.query("https://www.google-analytics.com/analytics.js", "https://news.example/", "script").let { it.optBoolean("cancel") || it.optBoolean("blocked") })
                assertFalse(engine.query("https://news.example/articles/story", "https://news.example/", "document").getBoolean("cancel"))
            }
        }
    }

    @Test
    fun enginesBuiltFromFilesBehaveLikeEnginesBuiltFromTextAndSurviveSerializationToDisk() {
        val directory = java.nio.file.Files.createTempDirectory("midori-engine").toFile()
        try {
            val lists = listOf("||ads.example^\n##.banner\n", "@@||reader.example^${'$'}document\n||tracker.example^${'$'}image\n")
            val files = lists.mapIndexed { index, text -> File(directory, "$index.engine").also { it.writeText(text) } }
            val saved = File(directory, "engine.dat")
            RustFilterEngine.compileFiles(files).use { it.serializeTo(saved) }
            val fromText = RustFilterEngine.compile(lists)
            val fromFile = RustFilterEngine.restoreFile(saved)
            try {
                for (engine in listOf(fromText, fromFile)) {
                    assertTrue(engine.query("https://ads.example/a.js", "https://news.example/", "script").getBoolean("cancel"))
                    assertTrue(engine.query("https://tracker.example/p.gif", "https://news.example/", "image").getBoolean("cancel"))
                    assertFalse(engine.query("https://tracker.example/p.js", "https://news.example/", "script").getBoolean("cancel"))
                    assertTrue(engine.cosmetics("https://reader.example/article").getBoolean("disabled"))
                }
            } finally { fromText.close(); fromFile.close() }
            assertThrows(IllegalStateException::class.java) { RustFilterEngine.compileFiles(listOf(File(directory, "missing"))) }
            File(directory, "truncated.dat").also { it.writeBytes(saved.readBytes().copyOf(12)) }
                .let { assertThrows(IllegalStateException::class.java) { RustFilterEngine.restoreFile(it) } }
        } finally { directory.deleteRecursively() }
    }

    @Test
    fun theFingerprintDependsOnTheContentAndOrderOfTheLists() {
        val first = EngineList(File("a"), "aa", 1)
        val second = EngineList(File("b"), "bb", 2)
        val base = RustFilterEngine.fingerprint(listOf(first, second), "resources")
        assertEquals(base, RustFilterEngine.fingerprint(listOf(first.copy(file = File("moved")), second), "resources"))
        assertNotEquals(base, RustFilterEngine.fingerprint(listOf(second, first), "resources"))
        assertNotEquals(base, RustFilterEngine.fingerprint(listOf(first, second.copy(sha256 = "cc")), "resources"))
        assertNotEquals(base, RustFilterEngine.fingerprint(listOf(first, second), "other"))
        assertNotEquals(base, RustFilterEngine.fingerprint(listOf(first), "resources"))
    }

    @Test
    fun networkRegexesAndBadfilterWorkAcrossListsRegardlessOfOptionOrder() {
        RustFilterEngine.compile(listOf(
            "/ads[0-9]+\\.js/${'$'}script\n||disabled.example^${'$'}script,third-party",
            "||disabled.example^${'$'}third-party,badfilter,script",
        )).use { engine ->
            assertTrue(engine.query("https://cdn.example/ads42.js", "https://news.example/", "script").getBoolean("cancel"))
            assertFalse(engine.query("https://cdn.example/article.js", "https://news.example/", "script").getBoolean("cancel"))
            assertFalse(engine.query("https://disabled.example/ad.js", "https://news.example/", "script").getBoolean("cancel"))
        }
    }

    @Test
    fun redirectsUseBundledAliasesAndRedirectRulesRequireABlockingMatch() {
        RustFilterEngine.compile(listOf("""
            ||ads.example^${'$'}script,redirect=noopjs
            ||cdn.example/player.js${'$'}script,redirect-rule=noopjs
            ||blocked.example^${'$'}script
            ||blocked.example^${'$'}script,redirect-rule=noopjs
            @@||ads.example/editorial.js${'$'}script
        """.trimIndent()), resources).use { engine ->
            val response = engine.query("https://ads.example/ad.js", "https://news.example/", "script")
            assertFalse(response.getBoolean("cancel"))
            assertTrue(response.getBoolean("blocked"))
            assertTrue(response.getString("redirectUrl").startsWith("data:application/javascript;base64,"))
            assertFalse(engine.query("https://cdn.example/player.js", "https://news.example/", "script").has("redirectUrl"))
            assertTrue(engine.query("https://blocked.example/player.js", "https://news.example/", "script").has("redirectUrl"))
            assertFalse(engine.query("https://ads.example/editorial.js", "https://news.example/", "script").has("redirectUrl"))
        }
    }

    @Test
    fun importantBlockingCannotBeBypassedByAnOrdinaryExceptionInAnotherSubscription() {
        RustFilterEngine.compile(listOf("||ads.example^${'$'}script,important", "@@||ads.example^${'$'}script")).use { engine ->
            assertTrue(engine.query("https://ads.example/ad.js", "https://news.example/", "script").getBoolean("cancel"))
            assertFalse(engine.query("https://ads.example/photo.jpg", "https://news.example/", "image").getBoolean("cancel"))
        }
    }

    @Test
    fun parameterCleaningKeepsContentParametersAndHonorsHttpMethods() {
        RustFilterEngine.compile(listOf("||news.example^${'$'}removeparam=utm_source", "||ads.example^${'$'}method=POST")).use { engine ->
            assertEquals("https://news.example/article?id=42", engine.query("https://news.example/article?id=42&utm_source=ads", "https://news.example/", "document").getString("redirectUrl"))
            assertFalse(engine.query("https://ads.example/api", "https://news.example/", "xmlhttprequest", "GET").getBoolean("cancel"))
            assertTrue(engine.query("https://ads.example/api", "https://news.example/", "xmlhttprequest", "POST").getBoolean("cancel"))
        }
    }

    @Test
    fun documentExceptionsApplyToDescendantFramesWhileResourceExceptionsKeepTheirScope() {
        RustFilterEngine.compile(listOf("""
            ||ads.example^${'$'}script
            @@||reader.example^${'$'}document
            @@||video.example/player.js${'$'}script
        """.trimIndent())).use { engine ->
            assertFalse(engine.query("https://ads.example/ad.js", "https://embedded.example/", "script", document = "https://reader.example/article").getBoolean("cancel"))
            assertTrue(engine.query("https://ads.example/ad.js", "https://video.example/player.js", "script", document = "https://video.example/player.js").getBoolean("cancel"))
            assertTrue(engine.cosmetics("https://reader.example/article").getBoolean("disabled"))
        }
        RustFilterEngine.compile(listOf("@@||reader.example^${'$'}document", "@@||reader.example^${'$'}document,badfilter", "||ads.example^")).use { engine ->
            assertTrue(engine.query("https://ads.example/ad.js", "https://reader.example/", "script", document = "https://reader.example/").getBoolean("cancel"))
        }
    }

    @Test
    fun privateSuffixesDetermineThirdPartyAndWebSocketsAreFiltered() {
        RustFilterEngine.compile(listOf("||cdn.blogspot.com^${'$'}third-party,script", "||ads.example^${'$'}websocket")).use { engine ->
            assertTrue(engine.query("https://cdn.blogspot.com/a.js", "https://user.blogspot.com/", "script").getBoolean("cancel"))
            assertFalse(engine.query("https://cdn.blogspot.com/a.js", "https://cdn.blogspot.com/", "script").getBoolean("cancel"))
            assertTrue(engine.query("wss://ads.example/channel", "https://news.example/", "websocket").getBoolean("cancel"))
        }
    }

    @Test
    fun cosmeticEntitiesProceduralActionsGenericTokensAndExceptionsSurviveSerialization() {
        RustFilterEngine.compile(listOf("""
            ##.generic-ad
            example.*##.sponsor
            news.example#@#.generic-ad
            news.example##article:has-text(Sponsored):upward(1)
            news.example##.overlay:remove()
            @@||reader.example^${'$'}generichide
        """.trimIndent())).use { original ->
            RustFilterEngine.restore(original.serialize()).use { engine ->
                val entity = engine.cosmetics("https://www.example.co.uk/", listOf("generic-ad"))
                assertTrue(entity.getJSONArray("hide_selectors").toString().contains(".sponsor"))
                assertTrue(entity.getJSONArray("hide_selectors").toString().contains(".generic-ad"))
                val news = engine.cosmetics("https://news.example/", listOf("generic-ad"))
                assertFalse(news.getJSONArray("hide_selectors").toString().contains(".generic-ad"))
                assertEquals(2, news.getJSONArray("procedural_actions").length())
                assertTrue(engine.cosmetics("https://reader.example/", listOf("generic-ad")).getBoolean("generichide"))
            }
        }
    }

    @Test
    fun fullSubscriptionsAcceptNetworkSyntaxThatThePreviousParserDiscarded() {
        val parsed = parseHostSource("/advert[0-9]+\\.js/${'$'}script\n0.0.0.0 ads.example tracker.example # local hosts")
        RustFilterEngine.compile(listOf(parsed.engineSource)).use { engine ->
            assertTrue(engine.query("https://cdn.example/advert9.js", "https://news.example/", "script").getBoolean("cancel"))
            assertTrue(engine.query("https://tracker.example/beacon", "https://news.example/", "image").getBoolean("cancel"))
        }
    }

    @Test
    fun concurrentQueriesUseSafeNativeOwnership() {
        RustFilterEngine.compile(listOf("||ads.example^")).use { engine ->
            val executor = Executors.newFixedThreadPool(4)
            try {
                val queries = (1..100).map { executor.submit<Boolean> {
                    engine.query("https://ads.example/ad.js", "https://news.example/", "script").getBoolean("cancel")
                } }
                assertTrue(queries.all { it.get() })
            } finally { executor.shutdownNow() }
        }
    }
}
