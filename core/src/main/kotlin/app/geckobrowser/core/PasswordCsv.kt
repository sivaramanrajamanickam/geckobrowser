package app.geckobrowser.core

import java.security.SecureRandom

/**
 * Password CSV import/export compatible with the files Chrome, Firefox, Bitwarden and most password
 * managers produce. CSV files are NOT encrypted: the UI warns before writing one.
 */
object PasswordCsv {
    data class Row(val title: String, val url: String, val username: String, val password: String, val notes: String)

    /** RFC 4180 parser: quoted fields may contain commas, quotes ("") and new lines. */
    fun parseRecords(text: String): List<List<String>> {
        val out = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var i = 0
        var quoted = false
        val t = text.removePrefix("﻿")
        while (i < t.length) {
            val ch = t[i]
            if (quoted) {
                if (ch == '"') {
                    if (i + 1 < t.length && t[i + 1] == '"') { cell.append('"'); i++ } else quoted = false
                } else cell.append(ch)
            } else when (ch) {
                '"' -> quoted = true
                ',' -> { row.add(cell.toString()); cell.setLength(0) }
                '\r' -> {}
                '\n' -> { row.add(cell.toString()); cell.setLength(0); if (row.any { it.isNotEmpty() }) out.add(row); row = ArrayList() }
                else -> cell.append(ch)
            }
            i++
        }
        row.add(cell.toString())
        if (row.any { it.isNotEmpty() }) out.add(row)
        return out
    }

    fun parse(text: String): List<Row> {
        val recs = parseRecords(text)
        if (recs.size < 2) return emptyList()
        val h = recs[0].map { it.trim().lowercase() }
        fun col(vararg names: String) = names.firstNotNullOfOrNull { n -> h.indexOf(n).takeIf { it >= 0 } }
        val url = col("url", "login_uri", "website", "web site", "origin", "hostname") ?: throw IllegalArgumentException("No URL column found.")
        val user = col("username", "login_username", "user", "login", "email") ?: throw IllegalArgumentException("No username column found.")
        val pass = col("password", "login_password") ?: throw IllegalArgumentException("No password column found.")
        val title = col("name", "title")
        val notes = col("note", "notes", "extra")
        return recs.drop(1).mapNotNull { r ->
            fun g(i: Int?) = if (i == null || i >= r.size) "" else r[i]
            val p = g(pass)
            if (p.isEmpty() && g(user).isEmpty()) null
            else Row(g(title).ifBlank { UrlTools.host(g(url)).ifBlank { g(url) } }, g(url), g(user), p, g(notes))
        }
    }

    private fun esc(s: String): String = if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    /** Chrome-compatible columns: name,url,username,password,note */
    fun write(rows: List<Row>): String = buildString {
        append("name,url,username,password,note\n")
        rows.forEach { r -> append(listOf(r.title, r.url, r.username, r.password, r.notes).joinToString(",") { esc(it) }).append('\n') }
    }
}

/** Offline vault recovery key: 160 random bits shown once as 8 groups of 4 Crockford base32 characters. */
object RecoveryKey {
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    fun generate(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(20).also { random.nextBytes(it) }
        return format(encode(bytes))
    }

    fun encode(bytes: ByteArray): String {
        val sb = StringBuilder()
        var buffer = 0; var bits = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF); bits += 8
            while (bits >= 5) { sb.append(ALPHABET[(buffer shr (bits - 5)) and 31]); bits -= 5 }
        }
        if (bits > 0) sb.append(ALPHABET[(buffer shl (5 - bits)) and 31])
        return sb.toString()
    }

    fun format(raw: String): String = raw.chunked(4).joinToString("-")

    /** Accepts lower case, spaces, missing dashes and the usual look-alikes (O→0, I/L→1). Null if malformed. */
    fun normalize(input: String): String? {
        val s = input.uppercase().filter { !it.isWhitespace() && it != '-' }.map { when (it) { 'O' -> '0'; 'I', 'L' -> '1'; else -> it } }.joinToString("")
        if (s.length != 32 || s.any { it !in ALPHABET }) return null
        return format(s)
    }
}
