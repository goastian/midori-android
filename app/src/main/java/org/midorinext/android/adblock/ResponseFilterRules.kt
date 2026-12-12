package org.midorinext.android.adblock

import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

private val responseTypes = setOf("document", "subdocument", "script", "stylesheet", "xmlhttprequest")
private val documentTypes = setOf("document", "subdocument")
private val removableHeaders = setOf("refresh", "set-cookie", "nel", "report-to", "reporting-endpoints")
private val domainName = Regex("[a-z0-9]+(?:[a-z0-9.-]*[a-z0-9])?")
private val replacementHost = Regex("""^\|\|([a-zA-Z0-9.-]+)(?=[/:^])""")
private val headerRule = Regex("""responseheader\(([a-zA-Z-]+)\)""")
private val scriptRule = Regex("""script(?:[.#][\w-]+|\[src(?:[*^$]?=(?:"[^"]+"|'[^']+'))?])?(?::has-text\((.+)\))?""")

internal class ResponseFilterRules(lines: List<String>) {
    private val documents = mutableMapOf<String, MutableList<DocumentRule>>()
    private val replacements = mutableMapOf<String, MutableList<ReplaceRule>>()
    private val replaceExceptions = mutableListOf<ReplaceRule>()
    val hasRules get() = documents.isNotEmpty() || replacements.isNotEmpty()
    val replacementHosts get() = replacements.filterValues { rules -> rules.any { !it.scope.allow } }.keys

    init {
        val seen = lines.distinct()
        val disabled = seen.filter { it.endsWith(",badfilter") }.mapTo(hashSetOf()) { it.removeSuffix(",badfilter") }
        for (line in seen) {
            if (line in disabled || line.endsWith(",badfilter")) continue
            parseDocumentRule(line)?.let { rule ->
                rule.domains.forEach { documents.getOrPut(it) { mutableListOf() }.add(rule) }
            }
            parseReplaceRule(line)?.let { (host, rule) ->
                if (host != null) replacements.getOrPut(host) { mutableListOf() }.add(rule)
                else if (rule.scope.allow) replaceExceptions += rule
            }
        }
    }

    fun decision(request: JSONObject, answer: JSONObject): JSONObject? {
        if (answer.optBoolean("documentException") || answer.has("redirectUrl")) return null
        val type = request.optString("type")
        if (type !in responseTypes) return null
        val url = request.optString("url")
        val host = hostOf(url) ?: return null
        val hosts = generateSequence(host) { domain -> domain.substringAfter('.', "").ifEmpty { null } }
        val selected = JSONObject()
        if (type in documentTypes && documents.isNotEmpty()) {
            val matching = hosts.flatMap { documents[it].orEmpty().asSequence() }
                .distinct().filter { rule -> rule.excluded.none { host == it || host.endsWith(".$it") } }.toList()
            val exceptions = matching.filter { it.exception }.mapTo(hashSetOf()) { it.value }
            val enabled = matching.asSequence().filterNot { it.exception || it.value in exceptions }.distinctBy { it.value }
            val (headers, html) = enabled.partition { it.header }
            if (headers.isNotEmpty()) selected.put("removeHeaders", JSONArray(headers.map { it.value }.take(8)))
            if (html.isNotEmpty()) selected.put("html", JSONArray(html.map { it.value }.take(16)))
        }
        if (replacements.isNotEmpty() && request.optString("method").equals("GET", ignoreCase = true)) {
            val candidates = hosts.flatMap { replacements[it].orEmpty().asSequence() }.toList()
            if (candidates.any { !it.scope.allow }) {
                val origin = hostOf(request.optString("source"))
                val lowercaseUrl = url.lowercase(Locale.ROOT)
                val thirdParty = answer.optBoolean("thirdParty")
                val matching = (candidates + replaceExceptions).filter {
                    it.scope.matches(url, lowercaseUrl, origin, type, thirdParty)
                }
                val exceptions = matching.filter { it.scope.allow }.mapTo(hashSetOf()) { it.directive }
                val enabled = matching.asSequence().filterNot { it.scope.allow || it.directive in exceptions }
                    .map { it.directive }.distinct().take(8).toList()
                if ("" !in exceptions && enabled.isNotEmpty()) selected.put("replace", JSONArray(enabled))
            }
        }
        return selected.takeIf { it.length() != 0 }
    }
}

private data class DocumentRule(
    val domains: List<String>,
    val excluded: List<String>,
    val value: String,
    val exception: Boolean,
    val header: Boolean,
)

private fun parseDocumentRule(line: String): DocumentRule? {
    val start = line.indexOf('#')
    if (start <= 0) return null
    val exception = line.startsWith("#@#^", start)
    val marker = if (exception) "#@#^" else "##^"
    if (!line.startsWith(marker, start)) return null
    val domains = line.substring(0, start).lowercase(Locale.ROOT).split(',')
    if (domains.size > 128 || domains.any { !domainName.matches(it.removePrefix("~")) }) return null
    val (excluded, included) = domains.partition { it.startsWith('~') }
    if (included.isEmpty()) return null
    val value = line.substring(start + marker.length)
    val header = headerRule.matchEntire(value)?.groupValues?.get(1)?.lowercase(Locale.ROOT)
    if (header != null) {
        if (header !in removableHeaders) return null
    } else if (!scriptRule.matches(value) || value == "script") return null
    return DocumentRule(included, excluded.map { it.removePrefix("~") }, header ?: value, exception, header != null)
}

private data class ReplaceRule(val scope: ScopedRule, val directive: String)

private fun parseReplaceRule(line: String): Pair<String?, ReplaceRule>? {
    val exception = line.startsWith("@@")
    val body = line.removePrefix("@@")
    val separator = body.indexOf('$')
    if (separator <= 0) return null
    val pattern = body.substring(0, separator)
    val host = replacementHost.find(pattern)?.groupValues?.get(1)?.lowercase(Locale.ROOT)
    if (host == null && !(exception && pattern == "*")) return null
    if (host != null && !domainName.matches(host)) return null
    val options = mutableListOf<String>()
    var directive: String? = null
    var position = separator + 1
    while (position < body.length) {
        val end = body.indexOf(',', position).takeIf { it >= 0 } ?: body.length
        when {
            body.startsWith("replace=/", position) -> {
                if (directive != null) return null
                val start = position + "replace=".length
                val patternEnd = closingSlash(body, start + 1) ?: return null
                if (patternEnd == start + 1) return null
                val replacementEnd = closingSlash(body, patternEnd + 1) ?: return null
                position = body.indexOf(',', replacementEnd + 1).takeIf { it >= 0 } ?: body.length
                val flags = body.substring(replacementEnd + 1, position)
                if (flags.any { it !in "gimsu" } || flags.toSet().size != flags.length) return null
                directive = body.substring(start, position)
                position++
                continue
            }
            exception && body.substring(position, end) == "replace" -> {
                if (directive != null) return null
                directive = ""
            }
            body.substring(position, end) == "badfilter" && end == body.length -> Unit
            else -> options += body.substring(position, end)
        }
        position = end + 1
    }
    val conditions = parseOptions(options.joinToString(",")) ?: return null
    val scope = ScopedRule(exception, NetworkPattern(pattern, conditions.matchCase), conditions.includeSites,
        conditions.excludeSites, conditions.includeTypes, conditions.excludeTypes, conditions.thirdParty, conditions.important)
    return host to ReplaceRule(scope, directive ?: return null)
}

private fun closingSlash(value: String, start: Int): Int? {
    var position = start
    while (position < value.length) {
        when (value[position]) {
            '/' -> return position
            '\\' -> position++
        }
        position++
    }
    return null
}

internal fun collectResponseRules(lines: Sequence<String>, trusted: Boolean): List<String> =
    activeFilterLines(lines, responseFiltering = true).filter { isResponseRule(it, trusted) }.distinct().take(4096).toList()

private fun isResponseRule(line: String, trusted: Boolean): Boolean {
    if (line.length > 1024) return false
    if (line.contains("##^") || line.contains("#@#^")) return parseDocumentRule(line) != null
    if ((!trusted && !line.startsWith("@@") && !line.endsWith(",badfilter")) || !line.contains("replace")) return false
    return parseReplaceRule(line) != null
}
