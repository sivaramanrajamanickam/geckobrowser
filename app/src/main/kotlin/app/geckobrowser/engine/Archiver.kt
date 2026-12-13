package app.geckobrowser.engine

import android.app.ActivityManager
import android.content.Context
import app.geckobrowser.data.BrowserDb
import app.geckobrowser.data.SnapshotEntity
import app.geckobrowser.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** What can be saved from a page, and how. */
enum class SaveKind(val label: String, val detail: String) {
    READER("Reader copy", "Text, headings, links and pictures of the article. Smallest, easy to read and search."),
    HTML("Full page (offline)", "The page as it looks, with styles, pictures and fonts in one file. Scripts are removed."),
    IMAGE("Full-page picture", "One long picture of the whole page, exactly as shown."),
    PDF("PDF", "The engine's printable version. Good for sharing and printing."),
}

/**
 * Saves pages in every format the archive supports. Uses the Shield extension for the reader copy and
 * the full offline copy (the page's own DOM), and GeckoView for the picture and the PDF.
 */
class Archiver(
    private val context: Context,
    private val db: BrowserDb,
    private val settings: SettingsStore,
    private val snapshots: Snapshots,
) {
    lateinit var tabs: TabManager
    lateinit var shield: Shield

    class Result(val snapshot: SnapshotEntity?, val message: String)

    suspend fun save(t: BrowserTab, kind: SaveKind, protected: Boolean = true): Result {
        val s = t.session ?: return Result(null, "Open the tab first, then save it.")
        val url = t.entity.url; val title = t.entity.title.ifBlank { url }
        val r = when (kind) {
            SaveKind.PDF -> {
                val lang = pageLang(s)
                snapshots.savePdf(s, url, title, protected, lang)?.let { snapshots.indexText(url, title, snapshots.extractText(s)); Result(it, "Saved as PDF") }
                    ?: Result(null, "This page couldn't be printed to PDF.")
            }
            SaveKind.READER -> {
                val a = shield.ask(s, "article", timeoutMs = 20_000)?.optJSONObject("data")
                if (a == null) Result(null, "This page has no readable article (or it is still loading).")
                else snapshots.saveReader(a, protected)?.let { Result(it, "Saved reader copy") } ?: Result(null, "Nothing readable was found on this page.")
            }
            SaveKind.HTML -> {
                val cap = shield.ask(s, "capture", JSONObject().put("maxEach", 4 * 1024 * 1024).put("maxTotal", 30 * 1024 * 1024), timeoutMs = 120_000)?.optJSONObject("data")
                when {
                    cap == null -> Result(null, "The page didn't answer in time. Try again when it has finished loading.")
                    cap.has("error") -> Result(null, "Couldn't save: " + cap.optString("error"))
                    else -> {
                        val text = snapshots.extractText(s)
                        val snap = snapshots.saveHtml(cap.optString("html"), url, title, cap.optString("lang"), text, protected)
                        val skipped = cap.optInt("skipped")
                        Result(snap, if (skipped > 0) "Saved full page ($skipped item(s) couldn't be downloaded and stay online-only)" else "Saved full page for offline use")
                    }
                }
            }
            SaveKind.IMAGE -> fullPicture(t, protected)
        }
        r.snapshot?.let { snap -> tabs.update(t) { it.copy(snapshotId = snap.id) } }
        return r
    }

    private suspend fun pageLang(s: org.mozilla.geckoview.GeckoSession): String? =
        shield.ask(s, "article", timeoutMs = 5000)?.optJSONObject("data")?.optString("lang")?.ifBlank { null }

    /**
     * Full-page picture. GeckoView renders the whole page into one bitmap, so very long pages are
     * refused rather than risking running out of memory on small phones; the full offline copy works for those.
     */
    private suspend fun fullPicture(t: BrowserTab, protected: Boolean): Result {
        val s = t.session ?: return Result(null, "Open the tab first.")
        val view = withContext(Dispatchers.Main) { tabs.viewFor(t) } ?: return Result(null, "Switch to this tab to take a picture of it.")
        val size = shield.ask(s, "pageSize")?.optJSONObject("data")
        if (size != null) {
            val dpr = size.optDouble("dpr", 2.0)
            val px = size.optDouble("width") * dpr * size.optDouble("height") * dpr
            val am = context.getSystemService(ActivityManager::class.java)
            val budget = (if (am.isLowRamDevice) 60L else 150L) * 1024 * 1024 / 4
            if (px > budget) return Result(null, "This page is too long for one picture on this phone. Use \"Full page (offline)\" instead.")
        }
        val bmp = try { withContext(Dispatchers.Main) { view.captureFullPage().await() } } catch (e: Exception) { null }
            ?: return Result(null, "The engine couldn't draw the whole page.")
        val quality = when (settings.current.compressionProfile().name) { "MAXIMUM" -> 55; "HIGH" -> 85; else -> 72 }
        val snap = snapshots.saveImage(bmp, t.entity.url, t.entity.title, quality, protected)
        bmp.recycle()
        s.let { snapshots.indexText(t.entity.url, t.entity.title, snapshots.extractText(it)) }
        return Result(snap, if (snap != null) "Saved full-page picture" else "Couldn't save the picture.")
    }

    /** For the extension's offline viewer. */
    suspend fun htmlForViewer(id: String): JSONObject {
        val r = snapshots.html(id) ?: return JSONObject().put("error", "This saved copy no longer exists.")
        val (s, html) = r
        return JSONObject().put("html", html).put("title", s.title).put("url", s.url).put("savedAt", s.createdAt)
    }
}
