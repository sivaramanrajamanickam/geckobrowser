package app.geckobrowser.core

import kotlinx.serialization.Serializable

/**
 * Userscript support compatible with the common "==UserScript==" header used by Greasemonkey,
 * Tampermonkey and Violentmonkey. Supported keys are listed in docs/BUILDING_ADDONS.md.
 */
@Serializable
data class UserScriptMeta(
    val name: String,
    val namespace: String = "",
    val version: String = "0.0.0",
    val description: String = "",
    val author: String = "",
    val matches: List<String> = emptyList(),
    val includes: List<String> = emptyList(),
    val excludes: List<String> = emptyList(),
    val excludeMatches: List<String> = emptyList(),
    val runAt: String = "document-idle",
    val grants: List<String> = emptyList(),
    val updateUrl: String? = null,
    val downloadUrl: String? = null,
    val icon: String? = null,
    val noFrames: Boolean = false,
    /** Gecko Browser extra: which page world to run in. "page" (default) or "isolated". */
    val world: String = "page",
)

object UserScripts {
    val SUPPORTED_GRANTS = setOf("none", "GM_addStyle", "GM_getValue", "GM_setValue", "GM_deleteValue", "GM_listValues",
        "GM_notification", "GM_openInTab", "GM_setClipboard", "GM_info", "GM.getValue", "GM.setValue", "GM.deleteValue",
        "GM.listValues", "GM.addStyle", "GM.notification", "GM.openInTab", "GM.setClipboard", "GM.info", "GM_xmlhttpRequest", "GM.xmlHttpRequest")

    class InvalidScript(msg: String) : Exception(msg)

    fun parse(source: String): UserScriptMeta {
        val start = source.indexOf("==UserScript==")
        val end = source.indexOf("==/UserScript==")
        if (start < 0 || end < start) throw InvalidScript("Missing the // ==UserScript== header block.")
        val lines = source.substring(start, end).lines()
        val map = mutableMapOf<String, MutableList<String>>()
        val re = Regex("""^\s*//\s*@([\w:.-]+)\s*(.*)$""")
        for (l in lines) {
            val m = re.find(l) ?: continue
            map.getOrPut(m.groupValues[1].lowercase()) { mutableListOf() } += m.groupValues[2].trim()
        }
        val name = map["name"]?.firstOrNull()?.takeIf { it.isNotBlank() } ?: throw InvalidScript("The header needs an @name.")
        val matches = map["match"].orEmpty()
        val includes = map["include"].orEmpty()
        if (matches.isEmpty() && includes.isEmpty()) throw InvalidScript("Add at least one @match (for example: // @match https://example.com/*).")
        matches.forEach { if (!isValidMatchPattern(it)) throw InvalidScript("Invalid @match pattern: $it") }
        return UserScriptMeta(
            name = name,
            namespace = map["namespace"]?.firstOrNull().orEmpty(),
            version = map["version"]?.firstOrNull() ?: "0.0.0",
            description = map["description"]?.firstOrNull().orEmpty(),
            author = map["author"]?.firstOrNull().orEmpty(),
            matches = matches,
            includes = includes,
            excludes = map["exclude"].orEmpty(),
            excludeMatches = map["exclude-match"].orEmpty(),
            runAt = map["run-at"]?.firstOrNull()?.takeIf { it in setOf("document-start", "document-end", "document-idle") } ?: "document-idle",
            grants = map["grant"].orEmpty(),
            updateUrl = map["updateurl"]?.firstOrNull(),
            downloadUrl = map["downloadurl"]?.firstOrNull(),
            icon = (map["icon"] ?: map["iconurl"])?.firstOrNull(),
            noFrames = map.containsKey("noframes"),
            world = map["inject-into"]?.firstOrNull()?.let { if (it == "content") "isolated" else "page" } ?: "page",
        )
    }

    fun unsupportedGrants(meta: UserScriptMeta): List<String> = meta.grants.filter { it !in SUPPORTED_GRANTS }

    fun appliesTo(meta: UserScriptMeta, url: String): Boolean {
        if (meta.excludeMatches.any { matchPattern(it, url) }) return false
        if (meta.excludes.any { globMatch(it, url) }) return false
        return meta.matches.any { matchPattern(it, url) } || meta.includes.any { globMatch(it, url) }
    }

    private val MATCH_RE = Regex("""^(\*|https?|file|ftp)://(\*|\*\.[^/*]+|[^/*]+)?(/.*)$""")

    fun isValidMatchPattern(p: String): Boolean = p == "<all_urls>" || MATCH_RE.matches(p)

    /** WebExtensions match pattern semantics. */
    fun matchPattern(p: String, url: String): Boolean {
        if (p == "<all_urls>") return url.startsWith("http://") || url.startsWith("https://")
        val m = MATCH_RE.find(p) ?: return false
        val (scheme, host, path) = m.destructured
        val uScheme = url.substringBefore("://", "")
        val rest = url.substringAfter("://", "")
        val uHost = rest.substringBefore('/').substringBefore(':').lowercase()
        val uPath = "/" + rest.substringAfter('/', "").substringBefore('#')
        val schemeOk = if (scheme == "*") uScheme == "http" || uScheme == "https" else scheme == uScheme
        val hostOk = when {
            host == "*" -> true
            host.startsWith("*.") -> uHost == host.substring(2) || uHost.endsWith(host.substring(1))
            else -> uHost == host.lowercase()
        }
        return schemeOk && hostOk && globMatch(path, uPath)
    }

    /** Greasemonkey @include globs: '*' matches anything. "/regex/" form is also accepted. */
    fun globMatch(glob: String, text: String): Boolean {
        if (glob.length > 2 && glob.startsWith("/") && glob.endsWith("/")) {
            return try { Regex(glob.substring(1, glob.length - 1)).containsMatchIn(text) } catch (_: Exception) { false }
        }
        val re = buildString {
            append('^')
            glob.forEach { c -> if (c == '*') append(".*") else append(Regex.escape(c.toString())) }
            append('$')
        }
        return Regex(re).matches(text)
    }

    /** Compare dotted versions: returns >0 when a is newer. */
    fun compareVersions(a: String, b: String): Int {
        val pa = a.split('.', '-'); val pb = b.split('.', '-')
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrNull(i)?.toIntOrNull() ?: 0
            val y = pb.getOrNull(i)?.toIntOrNull() ?: 0
            if (x != y) return x - y
        }
        return 0
    }
}
