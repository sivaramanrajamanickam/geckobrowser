package app.geckobrowser.core

import kotlinx.serialization.Serializable

enum class FilterCategory(val label: String) {
    ADS("Advertising"),
    TRACKERS("Trackers & analytics"),
    MALWARE("Malicious domains"),
    SOCIAL("Social media trackers"),
    ANNOYANCES("Cookie banners & pop-ups"),
    CUSTOM("My own rules"),
}

@Serializable
data class FilterListSource(
    val id: String,
    val name: String,
    val url: String,
    val category: FilterCategory,
    val enabledByDefault: Boolean,
)

object DefaultFilterLists {
    val all = listOf(
        FilterListSource("easylist", "EasyList", "https://easylist.to/easylist/easylist.txt", FilterCategory.ADS, true),
        FilterListSource("easyprivacy", "EasyPrivacy", "https://easylist.to/easylist/easyprivacy.txt", FilterCategory.TRACKERS, true),
        FilterListSource("peterlowe", "Peter Lowe's list", "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=0&mimetype=plaintext", FilterCategory.ADS, true),
        FilterListSource("urlhaus", "URLhaus malicious URLs", "https://malware-filter.gitlab.io/malware-filter/urlhaus-filter-hosts.txt", FilterCategory.MALWARE, true),
        FilterListSource("fanboy-social", "Fanboy's Social", "https://easylist.to/easylist/fanboy-social.txt", FilterCategory.SOCIAL, false),
        FilterListSource("cookies", "EasyList Cookie", "https://secure.fanboy.co.nz/fanboy-cookiemonster.txt", FilterCategory.ANNOYANCES, false),
    )
}

/** Compiled, compact rules handed to the built-in Shield extension that does the request blocking. */
@Serializable
data class CompiledFilters(
    /** host -> category ordinal. Subdomains match too. */
    val blockHosts: Map<String, Int> = emptyMap(),
    /** hosts only blocked when loaded by another site */
    val thirdPartyHosts: Map<String, Int> = emptyMap(),
    val allowHosts: Set<String> = emptySet(),
    /** sites where blocking is switched off by a list rule ($document exception) */
    val allowSites: Set<String> = emptySet(),
    /** Simplified URL patterns as regex sources, with category. */
    val patterns: List<Pattern> = emptyList(),
    val genericCosmetic: List<String> = emptyList(),
    val siteCosmetic: Map<String, List<String>> = emptyMap(),
    val ruleCount: Int = 0,
) {
    @Serializable
    data class Pattern(val re: String, val cat: Int, val thirdParty: Boolean = false)
}

object FilterEngine {
    private const val MAX_PATTERNS = 6000
    private const val MAX_GENERIC_COSMETIC = 3000
    private val HOST = Regex("^[a-z0-9.-]+\\.[a-z0-9-]{2,}$")
    private val UNSUPPORTED_OPTIONS = setOf("redirect", "redirect-rule", "csp", "removeparam", "replace", "header", "permissions", "urlskip", "badfilter")

    data class Parsed(
        val blockHosts: MutableMap<String, Int> = HashMap(),
        val thirdPartyHosts: MutableMap<String, Int> = HashMap(),
        val allowHosts: MutableSet<String> = HashSet(),
        val allowSites: MutableSet<String> = HashSet(),
        val patterns: MutableList<CompiledFilters.Pattern> = ArrayList(),
        val genericCosmetic: MutableList<String> = ArrayList(),
        val siteCosmetic: MutableMap<String, MutableList<String>> = HashMap(),
        var count: Int = 0,
        var skipped: Int = 0,
    )

    fun newParsed() = Parsed()

    /** Parse one list (ABP/uBlock syntax or hosts file) into [into]. */
    fun parse(text: String, category: FilterCategory, into: Parsed = Parsed()): Parsed {
        val cat = category.ordinal
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("!") || line.startsWith("[") || line.startsWith("#") && !line.startsWith("##")) return@forEach
            if (parseHostsLine(line, cat, into)) return@forEach
            when {
                line.contains("#@#") || line.contains("#?#") || line.contains("#$#") || line.contains("#%#") || line.contains("##+js") || line.contains("##^") -> into.skipped++
                line.contains("##") -> parseCosmetic(line, into)
                line.startsWith("@@") -> parseException(line.substring(2), into)
                else -> parseBlock(line, cat, into)
            }
        }
        return into
    }

    private fun parseHostsLine(line: String, cat: Int, p: Parsed): Boolean {
        val parts = line.split(Regex("\\s+"))
        if (parts.size >= 2 && (parts[0] == "0.0.0.0" || parts[0] == "127.0.0.1")) {
            val h = parts[1].lowercase()
            if (h != "localhost" && h != "0.0.0.0" && HOST.matches(h)) { p.blockHosts[h] = cat; p.count++ }
            return true
        }
        if (parts.size == 1 && HOST.matches(line.lowercase()) && !line.contains('/')) {
            p.blockHosts[line.lowercase()] = cat; p.count++
            return true
        }
        return false
    }

    private fun parseCosmetic(line: String, p: Parsed) {
        val domains = line.substringBefore("##")
        val selector = line.substringAfter("##").trim()
        if (selector.isEmpty() || selector.contains(":has-text") || selector.contains(":-abp") || selector.contains(":style(") || selector.contains(":matches-")) { p.skipped++; return }
        if (domains.isEmpty()) {
            if (p.genericCosmetic.size < MAX_GENERIC_COSMETIC) { p.genericCosmetic += selector; p.count++ } else p.skipped++
        } else {
            domains.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() && !it.startsWith("~") }.forEach { d ->
                p.siteCosmetic.getOrPut(d) { ArrayList() } += selector
                p.count++
            }
        }
    }

    private fun splitOptions(rule: String): Pair<String, List<String>> {
        val idx = rule.lastIndexOf('$')
        if (idx <= 0 || rule.substring(idx).contains('/')) return rule to emptyList()
        return rule.substring(0, idx) to rule.substring(idx + 1).split(',').map { it.trim().lowercase() }
    }

    private fun parseException(rule: String, p: Parsed) {
        val (pattern, opts) = splitOptions(rule)
        val host = anchoredHost(pattern) ?: run { p.skipped++; return }
        if (opts.any { it == "document" || it == "elemhide" || it == "generichide" }) p.allowSites += host else p.allowHosts += host
        p.count++
    }

    private fun parseBlock(rule: String, cat: Int, p: Parsed) {
        val (pattern, opts) = splitOptions(rule)
        if (opts.any { o -> UNSUPPORTED_OPTIONS.any { o.startsWith(it) } } || opts.any { it.startsWith("domain=") }) { p.skipped++; return }
        if (opts.any { it == "~third-party" || it == "first-party" || it == "1p" }) { p.skipped++; return }
        val thirdParty = opts.any { it == "third-party" || it == "3p" }
        val host = anchoredHost(pattern)
        if (host != null) {
            if (thirdParty) p.thirdPartyHosts[host] = cat else p.blockHosts[host] = cat
            p.count++
            return
        }
        if (pattern.length < 5 || pattern.startsWith("/") && pattern.endsWith("/")) { p.skipped++; return } // raw regex rules: too costly
        if (p.patterns.size >= MAX_PATTERNS) { p.skipped++; return }
        p.patterns += CompiledFilters.Pattern(toRegex(pattern), cat, thirdParty)
        p.count++
    }

    /** "||example.com^" -> example.com ; anything with a path or wildcard -> null */
    fun anchoredHost(pattern: String): String? {
        if (!pattern.startsWith("||")) return null
        val body = pattern.removePrefix("||").removeSuffix("^").removeSuffix("|")
        val h = body.lowercase()
        return if (HOST.matches(h)) h else null
    }

    /** ABP pattern to JS-compatible regex source. */
    fun toRegex(pattern: String): String {
        val sb = StringBuilder()
        var p = pattern
        var startAnchor = false
        var hostAnchor = false
        if (p.startsWith("||")) { hostAnchor = true; p = p.substring(2) } else if (p.startsWith("|")) { startAnchor = true; p = p.substring(1) }
        val endAnchor = p.endsWith("|")
        if (endAnchor) p = p.dropLast(1)
        if (hostAnchor) sb.append("^[a-z-]+:\\/\\/([^\\/]*\\.)?") else if (startAnchor) sb.append("^")
        for (c in p) {
            when (c) {
                '*' -> sb.append(".*")
                '^' -> sb.append("(?:[^\\w.%-]|$)")
                '.', '+', '?', '$', '{', '}', '(', ')', '[', ']', '\\', '|', '/' -> sb.append('\\').append(c)
                else -> sb.append(c)
            }
        }
        if (endAnchor) sb.append("$")
        return sb.toString()
    }

    fun compile(p: Parsed, disabledCategories: Set<FilterCategory> = emptySet()): CompiledFilters {
        val off = disabledCategories.map { it.ordinal }.toSet()
        return CompiledFilters(
            blockHosts = p.blockHosts.filterValues { it !in off },
            thirdPartyHosts = p.thirdPartyHosts.filterValues { it !in off },
            allowHosts = p.allowHosts,
            allowSites = p.allowSites,
            patterns = p.patterns.filter { it.cat !in off },
            genericCosmetic = if (FilterCategory.ADS in disabledCategories) emptyList() else p.genericCosmetic,
            siteCosmetic = p.siteCosmetic,
            ruleCount = p.count,
        )
    }

    /** Same matching the Shield extension does, used by tests and by the "test a URL" tool in Settings. */
    fun matches(c: CompiledFilters, url: String, pageHost: String): Int? {
        val host = UrlTools.host(url)
        if (hostIn(host, c.allowHosts) != null || hostIn(pageHost, c.allowSites) != null) return null
        val thirdParty = UrlTools.baseDomain("https://$host") != UrlTools.baseDomain("https://$pageHost")
        hostIn(host, c.blockHosts.keys)?.let { return c.blockHosts[it] }
        if (thirdParty) hostIn(host, c.thirdPartyHosts.keys)?.let { return c.thirdPartyHosts[it] }
        for (pt in c.patterns) {
            if (pt.thirdParty && !thirdParty) continue
            if (Regex(pt.re, RegexOption.IGNORE_CASE).containsMatchIn(url)) return pt.cat
        }
        return null
    }

    private fun hostIn(host: String, set: Collection<String>): String? {
        var h = host
        while (true) {
            if (h in set) return h
            val dot = h.indexOf('.')
            if (dot < 0) return null
            h = h.substring(dot + 1)
        }
    }
}
