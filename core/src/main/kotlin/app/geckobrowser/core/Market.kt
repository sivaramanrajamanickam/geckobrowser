package app.geckobrowser.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The personal add-on market: a catalog.json file in a GitHub repository (or any HTTPS host)
 * listing userscripts and extensions. Format documented in docs/BUILDING_ADDONS.md.
 */
@Serializable
data class MarketCatalog(
    val format: String = "geckobrowser-market",
    val version: Int = 1,
    val name: String = "My add-ons",
    val updated: String = "",
    val items: List<MarketItem> = emptyList(),
)

@Serializable
data class MarketItem(
    val id: String,
    val type: String, // "userscript" | "extension"
    val name: String,
    val version: String,
    val summary: String = "",
    val description: String = "",
    val author: String = "",
    val icon: String? = null,
    /** Raw URL of the .user.js file or the signed .xpi file. Relative paths resolve against the catalog URL. */
    val url: String,
    val sha256: String? = null,
    val permissions: List<String> = emptyList(),
    val matches: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val minBrowserVersion: String? = null,
    val homepage: String? = null,
    val changelog: String = "",
)

object Market {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    val ID_RE = Regex("^[a-z0-9][a-z0-9._-]{1,63}$")

    fun parse(text: String): MarketCatalog {
        val c = json.decodeFromString(MarketCatalog.serializer(), text)
        require(c.format == "geckobrowser-market") { "Not a Gecko Browser market catalog (format must be \"geckobrowser-market\")." }
        require(c.version == 1) { "Unsupported catalog version ${c.version}." }
        c.items.forEach { validate(it) }
        return c
    }

    fun validate(it: MarketItem) {
        require(ID_RE.matches(it.id)) { "Item id \"${it.id}\" must be lowercase letters, digits, dot, dash or underscore." }
        require(it.type == "userscript" || it.type == "extension") { "Item ${it.id}: type must be userscript or extension." }
        require(it.name.isNotBlank()) { "Item ${it.id}: name is required." }
        require(it.url.isNotBlank()) { "Item ${it.id}: url is required." }
        if (it.type == "extension") require(it.url.substringBefore('?').endsWith(".xpi")) { "Item ${it.id}: extensions must point to a signed .xpi file." }
        if (it.type == "userscript") require(it.url.substringBefore('?').endsWith(".user.js")) { "Item ${it.id}: userscripts must point to a .user.js file." }
        it.sha256?.let { h -> require(h.matches(Regex("^[0-9a-f]{64}$"))) { "Item ${it.id}: sha256 must be 64 lowercase hex characters." } }
    }

    fun resolve(catalogUrl: String, itemUrl: String): String = when {
        itemUrl.startsWith("https://") || itemUrl.startsWith("http://") -> itemUrl
        itemUrl.startsWith("/") -> catalogUrl.substringBefore("://") + "://" + catalogUrl.substringAfter("://").substringBefore('/') + itemUrl
        else -> catalogUrl.substringBeforeLast('/') + "/" + itemUrl.removePrefix("./")
    }

    /** "github.com/user/repo" or a full URL -> raw catalog URL on the default branch. */
    fun catalogUrlFrom(input: String): String {
        val t = input.trim().removeSuffix("/")
        val gh = Regex("""^(?:https?://)?github\.com/([\w.-]+)/([\w.-]+)(?:/tree/([\w./-]+))?$""").find(t)
        if (gh != null) {
            val (user, repo, branch) = gh.destructured
            return "https://raw.githubusercontent.com/$user/$repo/${branch.ifEmpty { "main" }}/market/catalog.json"
        }
        return if (t.startsWith("http")) t else "https://$t"
    }
}
