package com.jono.nowwidget.core

/**
 * The `obsidian://` links that open his own notes (obsidian.md/help/uri), and where those notes are.
 * This app never writes into his notes: a link opens one, or has Obsidian itself make a new one.
 */
object ObsidianUri {
    /** Percent-encoded UTF-8, spaces as %20 and slashes as %2F, as Obsidian asks. */
    fun enc(s: String): String {
        val sb = StringBuilder()
        s.toByteArray(Charsets.UTF_8).forEach { b ->
            val c = (b.toInt() and 0xFF).toChar()
            if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '-' || c == '_' || c == '.' || c == '~') sb.append(c)
            else sb.append('%').append("%02X".format(b.toInt() and 0xFF))
        }
        return sb.toString()
    }

    /** The same as Obsidian's "Daily notes: Open today's daily note" (his template and folder apply). */
    fun daily(vault: String): String = "obsidian://daily?vault=" + enc(vault)

    /** Opens the note at [file], its path in the vault without `.md`. */
    fun open(vault: String, file: String): String = "obsidian://open?vault=" + enc(vault) + "&file=" + enc(file)

    /** Has Obsidian make a note at [file] holding [content]. Only for a note that isn't there: it's never told to overwrite or append. */
    fun new(vault: String, file: String, content: String): String =
        "obsidian://new?vault=" + enc(vault) + "&file=" + enc(file) + "&content=" + enc(content)

    /** A note in the index: its document id and file name. */
    data class Note(val docId: String, val name: String)

    /**
     * A note's path in the vault, without `.md`. On shared storage a document id is its path, so it
     * starts with the vault root's id; for a provider whose ids say nothing, just the file name
     * (Obsidian finds that anywhere, like a link).
     */
    fun path(note: Note, rootDocId: String): String {
        val rel = if (note.docId.startsWith("$rootDocId/")) note.docId.substring(rootDocId.length + 1) else note.name
        val p = if (rel.substringAfterLast('/') == note.name) rel else note.name
        return if (p.endsWith(".md", ignoreCase = true)) p.dropLast(3) else p
    }

    /** The folder part of [path] ("" at the root). */
    fun folder(path: String): String = path.substringBeforeLast('/', "")

    private val DAY = Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})$")

    /** The date of a plain daily note's title, padded or not (`2026-1-5`, `2026-01-05`); null for anything else ("2026-1-5 (now)"). */
    fun dayOf(title: String): Triple<Int, Int, Int>? {
        val (y, m, d) = DAY.matchEntire(title.trim())?.destructured ?: return null
        return Triple(y.toInt(), m.toInt(), d.toInt()).takeIf { it.second in 1..12 && it.third in 1..31 }
    }

    /** His daily note for a date among [notes]: his usual unpadded name first, then the shallowest. */
    fun dayNote(notes: List<Note>, date: Triple<Int, Int, Int>): Note? {
        val plain = ObsidianDay.key(date.first, date.second, date.third) + ".md"
        return notes.filter { VaultNotes.titleOf(it.name)?.let { t -> dayOf(t) } == date }
            .minWithOrNull(compareBy<Note>({ if (it.name == plain) 0 else 1 }, { it.docId.count { c -> c == '/' } }, { it.docId }))
    }
}
