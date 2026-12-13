package app.geckobrowser.engine

import android.content.Context
import android.util.Log
import app.geckobrowser.core.CompiledFilters
import app.geckobrowser.core.DefaultFilterLists
import app.geckobrowser.core.FilterCategory
import app.geckobrowser.core.FilterEngine
import app.geckobrowser.core.UrlTools
import app.geckobrowser.data.BrowserDb
import app.geckobrowser.data.CustomFilterEntity
import app.geckobrowser.data.FilterListEntity
import app.geckobrowser.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Downloads filter lists, compiles them (core.FilterEngine) and hands the result to the Shield. */
class Filters(private val context: Context, private val db: BrowserDb, private val shield: Shield) {
    private val dir = File(context.filesDir, "filters").apply { mkdirs() }
    private val compiledFile = File(dir, "compiled.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()

    @Volatile var compiled: CompiledFilters = CompiledFilters()
        private set
    val status = MutableStateFlow("")

    suspend fun ensureDefaults() {
        val existing = db.filters().all().associateBy { it.id }
        DefaultFilterLists.all.forEach { d ->
            if (d.id !in existing) db.filters().upsert(FilterListEntity(d.id, d.name, d.url, d.category.name, d.enabledByDefault, builtIn = true))
        }
    }

    /** Start-up: reuse the last compiled rules if present, so blocking works offline and instantly. */
    suspend fun loadCached(prefs: Prefs) = withContext(Dispatchers.IO) {
        if (compiledFile.exists()) {
            runCatching {
                val text = compiledFile.readText()
                compiled = json.decodeFromString(CompiledFilters.serializer(), text)
                shield.sendRules(text)
            }.onFailure { compiledFile.delete() }
        }
        if (!compiledFile.exists()) rebuild(prefs, downloadMissing = true)
    }

    fun disabledCategories(p: Prefs): Set<FilterCategory> = buildSet {
        if (!p.adBlock) add(FilterCategory.ADS)
        if (!p.trackerBlock) add(FilterCategory.TRACKERS)
        if (!p.blockMalware) add(FilterCategory.MALWARE)
        if (!p.blockSocial) add(FilterCategory.SOCIAL)
        if (!p.blockAnnoyances) add(FilterCategory.ANNOYANCES)
    }

    suspend fun update(prefs: Prefs, force: Boolean): String = withContext(Dispatchers.IO) {
        var ok = 0; var failed = 0
        for (l in db.filters().all().filter { it.enabled }) {
            val f = File(dir, "${l.id}.txt")
            if (!force && f.exists() && System.currentTimeMillis() - l.lastUpdated < 6L * 24 * 3600 * 1000) continue
            status.value = "Updating ${l.name}…"
            try {
                val text = download(l.url)
                f.writeText(text)
                val count = FilterEngine.parse(text, FilterCategory.valueOf(l.category)).count
                db.filters().upsert(l.copy(lastUpdated = System.currentTimeMillis(), ruleCount = count, lastError = null))
                ok++
            } catch (e: Exception) {
                Log.w("Filters", "Update failed for ${l.name}", e)
                db.filters().upsert(l.copy(lastError = e.message ?: "Download failed"))
                failed++
            }
        }
        rebuild(prefs, downloadMissing = false)
        val msg = if (failed == 0) "Filter lists up to date" else "$ok updated, $failed failed"
        status.value = msg
        msg
    }

    private fun download(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        c.setRequestProperty("User-Agent", "GeckoBrowser/1.0 (filter list updater)")
        try {
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    suspend fun rebuild(prefs: Prefs, downloadMissing: Boolean) {
        if (downloadMissing && db.filters().all().any { it.enabled && !File(dir, "${it.id}.txt").exists() }) {
            update(prefs, force = false) // downloads, then calls rebuild(downloadMissing = false)
            return
        }
        withContext(Dispatchers.Default) { lock.withLock {
            status.value = "Compiling filters…"
            val p = FilterEngine.newParsed()
            for (l in db.filters().all().filter { it.enabled }) {
                val f = File(dir, "${l.id}.txt")
                if (f.exists()) runCatching { FilterEngine.parse(f.readText(), FilterCategory.valueOf(l.category), p) }
            }
            val custom = db.filters().custom().joinToString("\n") { it.rule }
            if (custom.isNotBlank()) FilterEngine.parse(custom, FilterCategory.CUSTOM, p)
            val c = FilterEngine.compile(p, disabledCategories(prefs))
            val text = json.encodeToString(CompiledFilters.serializer(), c)
            withContext(Dispatchers.IO) { compiledFile.writeText(text) }
            compiled = c
            shield.sendRules(text)
            status.value = "${"%,d".format(c.ruleCount)} rules active"
        } }
    }

    suspend fun addCustom(rule: String, prefs: Prefs) {
        db.filters().addCustom(CustomFilterEntity(rule = rule.trim(), createdAt = System.currentTimeMillis()))
        rebuild(prefs, false)
    }

    suspend fun addList(name: String, url: String, category: FilterCategory, prefs: Prefs) {
        val id = "custom-" + url.hashCode().toUInt().toString(16)
        db.filters().upsert(FilterListEntity(id, name, url, category.name, enabled = true, builtIn = false))
        update(prefs, force = false)
    }

    /** Main-frame check: a site on a malware list gets a warning page instead of loading. */
    fun isMalicious(url: String): Boolean {
        val c = compiled
        var h = UrlTools.host(url)
        while (h.isNotEmpty()) {
            if (c.blockHosts[h] == FilterCategory.MALWARE.ordinal) return true
            val i = h.indexOf('.')
            if (i < 0) break
            h = h.substring(i + 1)
        }
        return false
    }

    fun test(url: String, page: String): String {
        val cat = FilterEngine.matches(compiled, url, UrlTools.host(page)) ?: return "Allowed"
        return "Blocked (" + FilterCategory.entries[cat].label + ")"
    }

    fun bytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L
}
