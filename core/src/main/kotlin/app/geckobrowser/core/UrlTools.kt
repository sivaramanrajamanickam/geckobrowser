package app.geckobrowser.core

import java.net.URI
import java.net.URLEncoder

/** Address-bar parsing, domain extraction and duplicate detection. */
object UrlTools {

    /** Query parameters that only exist for tracking; removed when comparing URLs or when cleaning links. */
    val TRACKING_PARAMS: Set<String> = setOf(
        "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content", "utm_id", "utm_name",
        "utm_reader", "utm_social", "utm_brand", "fbclid", "gclid", "gclsrc", "dclid", "msclkid",
        "mc_cid", "mc_eid", "yclid", "igshid", "si", "_hsenc", "_hsmi", "mkt_tok", "ref_src",
        "spm", "vero_id", "oly_anon_id", "oly_enc_id", "wickedid", "twclid", "ttclid", "srsltid",
    )

    private val SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
    private val HOST_LIKE = Regex("^(localhost|(\\d{1,3}\\.){3}\\d{1,3}|([a-z0-9-]+\\.)+[a-z]{2,63})(:\\d+)?(/.*)?$", RegexOption.IGNORE_CASE)

    /** Schemes the address bar may open directly. Everything else (javascript:, file:, intent:) is refused. */
    private val SAFE_SCHEMES = setOf("http", "https", "about", "view-source", "data", "moz-extension", "resource")

    sealed class Input {
        data class Url(val url: String) : Input()
        data class Search(val query: String) : Input()
        data class Blocked(val reason: String) : Input()
    }

    /**
     * Decide whether the typed text is a URL or a search. Plain hosts get https:// (HTTPS-first).
     */
    fun parseInput(raw: String): Input {
        val text = raw.trim()
        if (text.isEmpty()) return Input.Search("")
        if (text.contains(' ') && !SCHEME.containsMatchIn(text)) return Input.Search(text)
        if (SCHEME.containsMatchIn(text) && !HOST_LIKE.matches(text)) {
            val scheme = text.substringBefore(':').lowercase()
            if (scheme == "localhost") return Input.Url("https://$text")
            return if (scheme in SAFE_SCHEMES) Input.Url(text)
            else Input.Blocked("Links starting with \"$scheme:\" are blocked for your safety.")
        }
        if (HOST_LIKE.matches(text)) {
            val isLocal = text.startsWith("localhost") || text.matches(Regex("^(10|127|192\\.168|172\\.(1[6-9]|2\\d|3[01]))\\..*"))
            return Input.Url((if (isLocal) "http://" else "https://") + text)
        }
        return Input.Search(text)
    }

    fun searchUrl(template: String, query: String): String =
        template.replace("%s", URLEncoder.encode(query, "UTF-8"))

    fun host(url: String): String = try {
        (URI(url).host ?: "").lowercase().removePrefix("www.")
    } catch (_: Exception) {
        url.substringAfter("://", "").substringBefore('/').substringBefore(':').lowercase().removePrefix("www.")
    }

    /** Registrable-ish domain: last two labels, or three for common two-part TLDs (co.uk, com.my). */
    fun baseDomain(url: String): String {
        val h = host(url)
        if (h.isEmpty() || h.matches(Regex("[\\d.]+"))) return h
        val parts = h.split('.')
        if (parts.size <= 2) return h
        val secondLevel = setOf("co", "com", "net", "org", "gov", "edu", "ac", "my", "or", "ne", "go")
        return if (parts[parts.size - 2] in secondLevel && parts.last().length == 2) parts.takeLast(3).joinToString(".")
        else parts.takeLast(2).joinToString(".")
    }

    /** Remove tracking parameters and fragments; keeps everything else in original order. */
    fun stripTracking(url: String): String {
        val q = url.indexOf('?')
        if (q < 0) return url
        val hashIdx = url.indexOf('#', q)
        val base = url.substring(0, q)
        val query = if (hashIdx >= 0) url.substring(q + 1, hashIdx) else url.substring(q + 1)
        val frag = if (hashIdx >= 0) url.substring(hashIdx) else ""
        val kept = query.split('&').filter { it.isNotEmpty() && it.substringBefore('=').lowercase() !in TRACKING_PARAMS }
        return base + (if (kept.isEmpty()) "" else "?" + kept.joinToString("&")) + frag
    }

    /**
     * Key used to detect duplicate tabs: scheme-less, www-less, tracking-free, no fragment, no trailing slash.
     * Two URLs with the same key are "equivalent"; the user decides whether to merge them.
     */
    fun duplicateKey(url: String): String {
        val clean = stripTracking(url).substringBefore('#')
        val noScheme = clean.substringAfter("://", clean)
        return noScheme.removePrefix("www.").trimEnd('/').lowercase()
    }

    fun isDangerousDownload(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return ext in setOf("apk", "xapk", "apks", "exe", "msi", "bat", "cmd", "sh", "js", "jar", "vbs", "ps1", "scr", "com", "dex", "so")
    }
}
