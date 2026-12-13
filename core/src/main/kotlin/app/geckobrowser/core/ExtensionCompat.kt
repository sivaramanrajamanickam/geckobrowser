package app.geckobrowser.core

/**
 * Honest pre-install compatibility check for WebExtensions running in GeckoView on Android.
 * Based on Mozilla's "Browser support for JavaScript APIs" tables for Firefox for Android; anything not
 * listed is reported as "unknown" rather than guessed.
 */
object ExtensionCompat {
    enum class Level { SUPPORTED, PARTIAL, UNSUPPORTED, UNKNOWN }
    data class Item(val name: String, val level: Level, val note: String)
    data class Report(val items: List<Item>, val verdict: Level, val summary: String)

    private val supported = setOf(
        "alarms", "storage", "unlimitedStorage", "tabs", "activeTab", "webRequest", "webRequestBlocking", "webRequestFilterResponse",
        "webNavigation", "cookies", "contextualIdentities", "dns", "notifications", "privacy", "proxy", "scripting", "declarativeNetRequest",
        "declarativeNetRequestWithHostAccess", "declarativeNetRequestFeedback", "management", "permissions", "runtime", "i18n", "idle",
        "browsingData", "theme", "clipboardWrite", "clipboardRead", "geolocation", "menus.overrideContext",
    )
    private val partial = mapOf(
        "downloads" to "Partly supported: downloads are handed to the browser's own download manager.",
        "history" to "Limited on Android.",
        "menus" to "Context menus from extensions are not shown on Android.",
        "contextMenus" to "Context menus from extensions are not shown on Android.",
        "search" to "Limited on Android.",
        "topSites" to "Limited on Android.",
        "sessions" to "Limited on Android.",
        "webRequestAuthProvider" to "Partly supported.",
    )
    private val unsupported = mapOf(
        "nativeMessaging" to "Talks to desktop programs; there are none on Android.",
        "bookmarks" to "The engine has no bookmarks API on Android (the browser keeps its own bookmarks).",
        "devtools" to "Desktop developer-tools panels don't exist on Android.",
        "pkcs11" to "Not available on Android.",
        "captivePortal" to "Not available on Android.",
        "find" to "Not available on Android.",
        "sidebarAction" to "Sidebars don't exist on Android.",
        "tabHide" to "Not available on Android.",
        "userScripts" to "Use the browser's own userscript manager instead.",
        "debugger" to "Not available.",
        "pageCapture" to "Chrome-only API.",
        "tabCapture" to "Chrome-only API.",
        "desktopCapture" to "Chrome-only API.",
        "enterprise.platformKeys" to "Chrome-only API.",
        "offscreen" to "Chrome-only API.",
        "sidePanel" to "Chrome-only API.",
        "tts" to "Not available.",
    )

    fun check(permissions: Collection<String>, manifestVersion: Int, manifestKeys: Collection<String>, signedByMozilla: Boolean?): Report {
        val items = ArrayList<Item>()
        val apis = permissions.filter { !it.contains("://") && it != "<all_urls>" && !it.startsWith("*") }
        for (p in apis.distinct()) items += when {
            p in supported -> Item(p, Level.SUPPORTED, "Supported")
            p in partial -> Item(p, Level.PARTIAL, partial.getValue(p))
            p in unsupported -> Item(p, Level.UNSUPPORTED, unsupported.getValue(p))
            else -> Item(p, Level.UNKNOWN, "Not checked; it may or may not work.")
        }
        if ("sidebar_action" in manifestKeys) items += Item("sidebar_action", Level.UNSUPPORTED, unsupported.getValue("sidebarAction"))
        if ("devtools_page" in manifestKeys) items += Item("devtools_page", Level.UNSUPPORTED, unsupported.getValue("devtools"))
        if ("chrome_url_overrides" in manifestKeys) items += Item("chrome_url_overrides", Level.PARTIAL, "New-tab/history page overrides are ignored on Android.")
        if ("commands" in manifestKeys) items += Item("commands", Level.PARTIAL, "Keyboard shortcuts only work with a hardware keyboard.")
        if (manifestVersion == 3) items += Item("Manifest V3", Level.SUPPORTED, "Supported by this engine (Firefox flavour of MV3).")
        if (signedByMozilla == false) items += Item("Signature", Level.UNSUPPORTED, "Not signed by Mozilla, so the engine will refuse to install it. Sign it for free (see the add-on guide).")
        val verdict = when {
            items.any { it.level == Level.UNSUPPORTED && (it.name == "Signature" || it.name == "nativeMessaging") } -> Level.UNSUPPORTED
            items.any { it.level == Level.UNSUPPORTED } -> Level.PARTIAL
            items.any { it.level == Level.PARTIAL || it.level == Level.UNKNOWN } -> Level.PARTIAL
            else -> Level.SUPPORTED
        }
        val summary = when (verdict) {
            Level.SUPPORTED -> "Everything this extension asks for is supported."
            Level.PARTIAL -> "Some features of this extension won't work here (listed below). The rest should."
            Level.UNSUPPORTED -> "This extension can't work in this browser."
            Level.UNKNOWN -> ""
        }
        return Report(items.sortedBy { it.level.ordinal }.reversed(), verdict, summary)
    }

    /** Chrome Web Store packages (.crx) are a different format; we say so instead of pretending. */
    fun isChromePackage(url: String, firstBytes: ByteArray): Boolean =
        url.substringBefore('?').endsWith(".crx", true) || (firstBytes.size >= 4 && String(firstBytes, 0, 4, Charsets.ISO_8859_1) == "Cr24")
}
