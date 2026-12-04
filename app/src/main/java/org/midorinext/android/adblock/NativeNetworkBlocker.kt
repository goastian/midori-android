package org.midorinext.android.adblock

import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NativeNetworkBlocker @Inject constructor(
    private val settings: AdBlockSettings,
    private val sources: NativeFilterSources,
) {

    internal suspend fun blocks(message: JSONObject): Boolean = withTimeoutOrNull(1_200L) {
        decision(message).optBoolean("cancel")
    } ?: false

    internal suspend fun decision(message: JSONObject): JSONObject = decisions(listOf(message)).single()

    internal suspend fun decisions(messages: List<JSONObject>): List<JSONObject> = withTimeoutOrNull(1_200L) {
        require(messages.size <= 32)
        val answers = messages.map { JSONObject().put("cancel", false) }.toMutableList()
        val groups = linkedMapOf<BlockingLevel, MutableList<Pair<Int, JSONObject>>>()
        val config = settings.current
        for ((index, message) in messages.withIndex()) {
            val type = resourceType(message.optString("resourceType"))
            if (type !in RESOURCE_TYPES) continue
            val url = message.optString("url").takeIf { it.length <= 16_384 } ?: continue
            val siteUrl = message.optString("siteUrl").takeIf { it.length <= 16_384 } ?: continue
            if (hostOf(siteUrl) == null) continue
            val level = config.levelFor(siteUrl)
            if (level == BlockingLevel.OFF) continue
            val origin = message.optString("originUrl").takeIf { hostOf(it) != null } ?: siteUrl
            val input = JSONObject().put("url", url).put("source", origin).put("type", type)
                .put("method", message.optString("method", "GET")).put("document", siteUrl)
            groups.getOrPut(level) { mutableListOf() }.add(index to input)
        }
        if (groups.isNotEmpty()) sources.ready.await()
        for ((level, requests) in groups) {
            val decisions = sources.networkDecisions(config, level, requests.map { it.second })
            for ((offset, request) in requests.withIndex()) answers[request.first] = decisions[offset]
        }
        answers
    } ?: messages.map { JSONObject().put("cancel", true).put("saturated", true) }

    private companion object {
        val RESOURCE_TYPES = setOf("script", "image", "stylesheet", "font", "media", "object",
            "xmlhttprequest", "ping", "websocket", "other", "subdocument", "document")
    }
}
