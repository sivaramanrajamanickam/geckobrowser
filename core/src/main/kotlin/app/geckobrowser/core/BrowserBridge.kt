package app.geckobrowser.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** Universal Browser Bridge: detects, parses and writes interoperable browser data formats. */

enum class ImportKind { BOOKMARK, TAB, HISTORY }

enum class ImportFormat(val label: String) {
    NETSCAPE_HTML("Bookmarks HTML (Chrome, Edge, Firefox, Safari export)"),
    CHROME_JSON("Chrome/Edge Bookmarks JSON"),
    FIREFOX_JSON("Firefox bookmarks backup JSON"),
    SESSION_JSON("Gecko Browser session"),
    SEALED_SESSION("Encrypted Gecko Browser session"),
    CSV("CSV (url, title)"),
    TEXT("List of links"),
    UNKNOWN("Unknown"),
}

@Serializable
data class ImportItem(
    val url: String,
    val title: String = "",
    val folder: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val addedAt: Long = 0,
    val kind: ImportKind = ImportKind.BOOKMARK,
    val group: String? = null,
    val state: String? = null,
    val pinned: Boolean = false,
)

/** Portable session format. Never contains cookies, logins or passwords. */
@Serializable
data class SessionPackage(
    val format: String = "geckobrowser-session",
    val version: Int = 1,
    val exportedAt: Long,
    val app: String = "Gecko Browser",
    val workspaces: List<WorkspaceOut> = emptyList(),
    val groups: List<GroupOut> = emptyList(),
    val tabs: List<TabOut> = emptyList(),
    val bookmarks: List<ImportItem> = emptyList(),
    val history: List<ImportItem> = emptyList(),
) {
    @Serializable data class WorkspaceOut(val id: String, val name: String, val color: Long, val isolated: Boolean)
    @Serializable data class GroupOut(val id: String, val name: String, val color: Long, val workspaceId: String?)
    @Serializable data class TabOut(
        val url: String, val title: String, val state: String, val groupId: String?, val workspaceId: String?,
        val pinned: Boolean, val createdAt: Long, val lastAccessedAt: Long, val scrollY: Int = 0,
        val desktopMode: Boolean = false, val tags: List<String> = emptyList(),
    )
}

data class ImportResult(val format: ImportFormat, val items: List<ImportItem>, val errors: List<String>, val session: SessionPackage? = null)

object BrowserBridge {
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }
    private val URL_RE = Regex("""https?://[^\s"'<>()\[\]{}]+""")

    fun detect(text: String): ImportFormat {
        val t = text.trimStart('﻿', ' ', '\n', '\r', '\t')
        val head = t.take(4000).lowercase()
        return when {
            head.contains("netscape-bookmark-file") || head.contains("<dl>") && head.contains("<a href") -> ImportFormat.NETSCAPE_HTML
            t.startsWith("{") && head.contains("\"geckobrowser-sealed\"") -> ImportFormat.SEALED_SESSION
            t.startsWith("{") && head.contains("\"geckobrowser-session\"") -> ImportFormat.SESSION_JSON
            t.startsWith("{") && head.contains("\"roots\"") -> ImportFormat.CHROME_JSON
            t.startsWith("{") && (head.contains("text/x-moz-place") || head.contains("\"guid\"") && head.contains("\"children\"")) -> ImportFormat.FIREFOX_JSON
            looksLikeCsv(t) -> ImportFormat.CSV
            URL_RE.containsMatchIn(t) -> ImportFormat.TEXT
            else -> ImportFormat.UNKNOWN
        }
    }

    private fun looksLikeCsv(t: String): Boolean {
        val lines = t.lineSequence().filter { it.isNotBlank() }.take(3).toList()
        val first = lines.firstOrNull()?.lowercase() ?: return false
        if (!first.contains(",")) return false
        val headerCells = splitCsv(first).map { it.trim() }
        if (headerCells.any { it == "url" || it == "link" || it == "href" }) return true
        return lines.size >= 2 && lines.all { it.contains(",") && it.contains("http") }
    }

    fun parse(text: String): ImportResult = when (val f = detect(text)) {
        ImportFormat.NETSCAPE_HTML -> ImportResult(f, parseNetscape(text), emptyList())
        ImportFormat.CHROME_JSON -> safe(f) { parseChrome(text) }
        ImportFormat.FIREFOX_JSON -> safe(f) { parseFirefox(text) }
        ImportFormat.SESSION_JSON -> try {
            val s = json.decodeFromString(SessionPackage.serializer(), text)
            ImportResult(f, sessionItems(s), emptyList(), s)
        } catch (e: Exception) { ImportResult(f, emptyList(), listOf("Session file is damaged: ${e.message}")) }
        ImportFormat.CSV -> ImportResult(f, parseCsv(text), emptyList())
        ImportFormat.TEXT -> ImportResult(f, parseText(text), emptyList())
        ImportFormat.SEALED_SESSION -> ImportResult(f, emptyList(), listOf("This file is encrypted. Enter its password."))
        ImportFormat.UNKNOWN -> ImportResult(f, emptyList(), listOf("No links or bookmarks were found in this file."))
    }

    private fun safe(f: ImportFormat, block: () -> List<ImportItem>): ImportResult = try {
        ImportResult(f, block(), emptyList())
    } catch (e: Exception) { ImportResult(f, emptyList(), listOf("Could not read file: ${e.message}")) }

    fun sessionItems(s: SessionPackage): List<ImportItem> {
        val groups = s.groups.associateBy { it.id }
        return s.tabs.map { ImportItem(it.url, it.title, kind = ImportKind.TAB, addedAt = it.createdAt, group = it.groupId?.let { g -> groups[g]?.name }, state = it.state, pinned = it.pinned, tags = it.tags) } +
            s.bookmarks + s.history
    }

    // ---- Netscape bookmark HTML ----
    private val TAG_RE = Regex("""<(/?)(dl|h3|a)\b([^>]*)>(?:([^<]*))?""", RegexOption.IGNORE_CASE)
    private val ATTR_RE = Regex("""([a-zA-Z_]+)\s*=\s*"([^"]*)"""")

    fun parseNetscape(html: String): List<ImportItem> {
        val out = mutableListOf<ImportItem>()
        val path = ArrayDeque<String>()
        var pendingFolder: String? = null
        for (m in TAG_RE.findAll(html)) {
            val closing = m.groupValues[1] == "/"
            val tag = m.groupValues[2].lowercase()
            val attrs = ATTR_RE.findAll(m.groupValues[3]).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
            val text = decodeEntities(m.groupValues[4].trim())
            when {
                tag == "h3" && !closing -> pendingFolder = text
                tag == "dl" && !closing -> { if (pendingFolder != null) path.addLast(pendingFolder!!) else path.addLast(""); pendingFolder = null }
                tag == "dl" && closing -> if (path.isNotEmpty()) path.removeLast()
                tag == "a" && !closing -> {
                    val href = attrs["href"] ?: continue
                    if (!href.startsWith("http")) continue
                    out += ImportItem(
                        url = decodeEntities(href), title = text.ifEmpty { href },
                        folder = path.filter { it.isNotEmpty() },
                        tags = attrs["tags"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList(),
                        addedAt = (attrs["add_date"]?.toLongOrNull() ?: 0L).let { if (it in 1..9_999_999_999L) it * 1000 else it },
                    )
                }
            }
        }
        return out
    }

    fun exportNetscape(items: List<ImportItem>): String {
        val sb = StringBuilder()
        sb.append("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n<TITLE>Bookmarks</TITLE>\n<H1>Bookmarks</H1>\n<DL><p>\n")
        fun write(prefix: List<String>, depth: Int) {
            val here = items.filter { it.folder.size >= prefix.size && it.folder.take(prefix.size) == prefix }
            val indent = "    ".repeat(depth)
            here.filter { it.folder.size == prefix.size }.forEach {
                val tags = if (it.tags.isEmpty()) "" else " TAGS=\"${escape(it.tags.joinToString(","))}\""
                sb.append("$indent<DT><A HREF=\"${escape(it.url)}\" ADD_DATE=\"${it.addedAt / 1000}\"$tags>${escape(it.title)}</A>\n")
            }
            here.filter { it.folder.size > prefix.size }.map { it.folder[prefix.size] }.distinct().forEach { name ->
                sb.append("$indent<DT><H3>${escape(name)}</H3>\n$indent<DL><p>\n")
                write(prefix + name, depth + 1)
                sb.append("$indent</DL><p>\n")
            }
        }
        write(emptyList(), 1)
        sb.append("</DL><p>\n")
        return sb.toString()
    }

    // ---- Chrome / Edge JSON ----
    fun parseChrome(text: String): List<ImportItem> {
        val root = json.parseToJsonElement(text).jsonObject["roots"]?.jsonObject ?: return emptyList()
        val out = mutableListOf<ImportItem>()
        fun walk(node: JsonElement, path: List<String>) {
            val o = node as? JsonObject ?: return
            when (o["type"]?.jsonPrimitive?.contentOrNull) {
                "url" -> {
                    val url = o["url"]?.jsonPrimitive?.contentOrNull ?: return
                    // Chrome stores microseconds since 1601-01-01.
                    val added = o["date_added"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()?.let { it / 1000 - 11_644_473_600_000L } ?: 0L
                    out += ImportItem(url, o["name"]?.jsonPrimitive?.contentOrNull ?: url, path, addedAt = maxOf(0, added))
                }
                "folder" -> {
                    val name = o["name"]?.jsonPrimitive?.contentOrNull ?: ""
                    (o["children"] as? JsonArray)?.forEach { walk(it, path + name) }
                }
            }
        }
        root.values.forEach { r ->
            val o = r as? JsonObject ?: return@forEach
            val name = o["name"]?.jsonPrimitive?.contentOrNull ?: ""
            (o["children"] as? JsonArray)?.forEach { walk(it, listOf(name)) }
        }
        return out
    }

    // ---- Firefox JSON backup ----
    fun parseFirefox(text: String): List<ImportItem> {
        val out = mutableListOf<ImportItem>()
        fun walk(o: JsonObject, path: List<String>) {
            val uri = o["uri"]?.jsonPrimitive?.contentOrNull
            val title = o["title"]?.jsonPrimitive?.contentOrNull ?: ""
            if (uri != null && uri.startsWith("http")) {
                val added = o["dateAdded"]?.jsonPrimitive?.longOrNull?.let { it / 1000 } ?: 0L
                val tags = o["tags"]?.jsonPrimitive?.contentOrNull?.split(',')?.filter { it.isNotBlank() } ?: emptyList()
                out += ImportItem(uri, title.ifEmpty { uri }, path, tags, added)
            }
            o["children"]?.jsonArray?.forEach { c -> (c as? JsonObject)?.let { walk(it, if (uri == null && title.isNotEmpty()) path + title else path) } }
        }
        walk(json.parseToJsonElement(text).jsonObject, emptyList())
        return out
    }

    // ---- CSV ----
    fun parseCsv(text: String): List<ImportItem> {
        val rows = text.lineSequence().filter { it.isNotBlank() }.map { splitCsv(it) }.toList()
        if (rows.isEmpty()) return emptyList()
        val header = rows.first().map { it.lowercase().trim() }
        val hasHeader = header.any { it == "url" || it == "title" || it == "name" }
        val urlCol = if (hasHeader) header.indexOfFirst { it == "url" || it == "link" || it == "href" } else rows.first().indexOfFirst { it.startsWith("http") }
        val titleCol = if (hasHeader) header.indexOfFirst { it == "title" || it == "name" } else -1
        val folderCol = if (hasHeader) header.indexOfFirst { it == "folder" } else -1
        return rows.drop(if (hasHeader) 1 else 0).mapNotNull { r ->
            val url = r.getOrNull(urlCol)?.trim() ?: r.firstOrNull { it.startsWith("http") } ?: return@mapNotNull null
            if (!url.startsWith("http")) return@mapNotNull null
            ImportItem(url, r.getOrNull(titleCol)?.trim().orEmpty().ifEmpty { url }, r.getOrNull(folderCol)?.split('/')?.filter { it.isNotBlank() } ?: emptyList())
        }
    }

    fun splitCsv(line: String): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && quoted && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> { out += sb.toString(); sb.clear() }
                else -> sb.append(c)
            }
            i++
        }
        out += sb.toString()
        return out
    }

    fun exportCsv(items: List<ImportItem>): String = buildString {
        append("url,title,folder,added\n")
        items.forEach { append(csv(it.url)).append(',').append(csv(it.title)).append(',').append(csv(it.folder.joinToString("/"))).append(',').append(it.addedAt).append('\n') }
    }

    private fun csv(s: String) = if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    // ---- Plain text ----
    /**
     * Links pasted from a share sheet, a note or a numbered list. `&amp;` and other entities are decoded.
     * A line with no link that starts with `#` (or ends with `:`) names a group for the links under it,
     * so several Chrome/Brave tab groups can be pasted in one go:
     *
     *     # Reading
     *     https://a.com
     *     Work:
     *     https://b.com
     */
    fun parseText(text: String): List<ImportItem> {
        val out = ArrayList<ImportItem>()
        val seen = HashSet<String>()
        var group: String? = null
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val urls = URL_RE.findAll(line).toList()
            if (urls.isEmpty()) {
                val name = when {
                    line.startsWith("#") -> line.trimStart('#').trim()
                    line.endsWith(":") && line.length <= 61 -> line.dropLast(1).trim()
                    else -> ""
                }
                if (name.isNotEmpty()) group = name.take(60)
                continue
            }
            for (m in urls) {
                val url = decodeEntities(m.value).trimEnd('.', ',', ';')
                if (seen.add(url)) out += ImportItem(url, url, kind = ImportKind.TAB, group = group)
            }
        }
        return out
    }

    /** Mark which incoming items already exist (by duplicate key), for the wizard's conflict view. */
    fun duplicates(items: List<ImportItem>, existingUrls: Collection<String>): Set<Int> {
        val existing = existingUrls.map { UrlTools.duplicateKey(it) }.toHashSet()
        val seen = HashSet<String>()
        val dup = HashSet<Int>()
        items.forEachIndexed { i, it ->
            val k = UrlTools.duplicateKey(it.url)
            if (k in existing || !seen.add(k + "|" + it.kind)) dup += i
        }
        return dup
    }

    fun encodeSession(s: SessionPackage): String = json.encodeToString(SessionPackage.serializer(), s)

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    fun decodeEntities(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&#x27;", "'").replace("&amp;", "&")
}
