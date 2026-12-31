package com.jono.nowwidget.core

import java.text.Normalizer
import java.util.Base64
import java.util.Locale
import java.util.zip.GZIPInputStream

/**
 * Movies, between Jono Dash (the hub's `movie` records) and his own two notes in the vault: one with
 * what he's seen, one with what he wants to see. Both ways:
 *  - in the notes, the app only ever touches its own section, under [HEADING]. Everything else in the
 *    note stays exactly as it was, character for character;
 *  - his own lines are read, and what he added, ticked or wrote there since last time becomes a change
 *    to that movie, like one made on the page.
 * No Android in here; MovieSync does the reading, writing and sending.
 */
object MovieNotes {
    const val HEADING = "# From Jono Dash #ai-gen"
    const val SEEN = "seen"
    const val WANT = "want"
    const val GONE = "gone"
    private const val PRE = "jonodash:movie:"
    private const val MAX_TITLE = 120
    private const val MAX_NOTE = 1000

    // --- The movies, as the hub has them ---

    /** One movie: the list's entry with the changes on top. [changes] is only what was changed (the `movie` record's `c`). */
    class Movie(val key: String, val base: Map<String, Any?>, val changes: Map<String, Any?>) {
        private fun v(k: String): Any? = if (k in changes) changes[k] else base[k]
        val title: String get() = (v("t") as? String)?.trim().orEmpty().ifEmpty { key }
        val year: Int? get() = (v("y") as? Number)?.toInt()
        val status: String get() = (v("st") as? String) ?: WANT
        /** The note about it, when the list came from one ("Heat (movie)"). */
        val src: String? get() = (v("src") as? String)?.trim()?.ifEmpty { null }
        val on: String get() = (v("on") as? String).orEmpty()
        val note: String get() = flat((v("note") as? String).orEmpty())
        val with: List<String> get() = strings(v("with"))
        fun changed(k: String): Any? = changes[k]
    }

    fun recId(key: String) = PRE + key
    private fun strings(v: Any?): List<String> = (v as? List<*>)?.mapNotNull { (it as? String)?.trim()?.ifEmpty { null } } ?: emptyList()
    private fun flat(s: String) = s.replace(Regex("\\s+"), " ").trim()

    /** The packed list ([pieces]: the `movies` records of the set "list"); null when a piece is missing. */
    @Suppress("UNCHECKED_CAST")
    fun unpack(pieces: Collection<Map<String, Any?>>): Map<String, Any?>? {
        val by = pieces.filter { it["set"] == "list" && it["del"] != true }.associateBy { HubRecords.long(it, "i") }
        val first = by[0L] ?: return null
        val n = HubRecords.long(first, "n") ?: return null
        val z = StringBuilder()
        for (i in 0 until n) {
            val p = by[i] ?: return null
            if (HubRecords.long(p, "at") != HubRecords.long(first, "at") || HubRecords.long(p, "n") != n) return null
            z.append(p["z"] as? String ?: return null)
        }
        return try {
            val text = GZIPInputStream(Base64.getDecoder().decode(z.toString()).inputStream()).use { it.readBytes().toString(Charsets.UTF_8) }
            Json.parse(text) as? Map<String, Any?>
        } catch (e: Exception) {
            null
        }
    }

    /** Every movie: [list] is the unpacked list, [records] the `movie` records by id. */
    @Suppress("UNCHECKED_CAST")
    fun movies(list: Map<String, Any?>, records: Map<String, Map<String, Any?>>): List<Movie> {
        val base = (list["movies"] as? Map<String, Any?>) ?: emptyMap()
        val changes = HashMap<String, Map<String, Any?>>()
        for (r in records.values) {
            val id = r["id"] as? String ?: continue
            if (r["del"] == true || !id.startsWith(PRE)) continue
            changes[id.removePrefix(PRE)] = (r["c"] as? Map<String, Any?>) ?: emptyMap()
        }
        return (base.keys + changes.keys).filter { it != "_prefs" }.map { k ->
            Movie(k, (base[k] as? Map<String, Any?>) ?: emptyMap(), changes[k] ?: emptyMap())
        }
    }

    // --- His lines ---

    /** One movie line of his. [on] is YYYY-MM-DD or blank; [note] is whatever else the line says. */
    data class Line(val title: String, val year: Int?, val status: String, val on: String = "", val with: List<String> = emptyList(), val note: String = "", val src: String? = null)

    private val BULLET = Regex("^(\\s*)[-*+] (?:\\[(.)] ?)?(.*)$")
    private val WIKI = Regex("^\\[\\[([^\\]|]+)(?:\\|([^\\]]+))?]]")
    private val LINK = Regex("^\\[([^\\]]+)]\\(([^)]*)\\)")
    private val ANY_WIKI = Regex("\\[\\[([^\\]|]+)(?:\\|([^\\]]+))?]]")
    private val DATE = Regex("\\[\\[(\\d{4})-(\\d{1,2})-(\\d{1,2})]]")
    private val WITH = Regex("(?:^|\\s)w(?:ith)?\\.? ((?:\\[\\[[^\\]]+]](?:, | & | and | )?)+)")
    private val YEAR = Regex("\\((\\d{4})\\)")
    private val KIND = Regex("\\s*\\((?:\\d{4} )?(?:movies?|film)\\)$", RegexOption.IGNORE_CASE)
    private val END = Regex(" [-–—] | \\(|\\s\\[\\[| https?://")
    private val WORDS = Regex("^(?:(?:liked|didn’t like|favorite|watch again)(?:, |$| - ))+")

    /** Reads one bullet; null when it isn't a movie. [seenNote]: a plain bullet there is a movie he's seen. */
    fun line(text: String, seenNote: Boolean): Line? {
        val m = BULLET.find(text.trimEnd()) ?: return null
        val box = m.groupValues[2]
        val status = when {
            box.equals("x", ignoreCase = true) -> SEEN
            box == " " -> if (seenNote) return null else WANT
            box.isEmpty() && seenNote -> SEEN
            else -> return null // a plain bullet among the to-see ones, or a box he uses for something else
        }
        val body = m.groupValues[3].trim()
        var src: String? = null
        var title: String
        var rest: String
        val w = WIKI.find(body)
        val l = LINK.find(body)
        if (w != null) {
            src = w.groupValues[1].trim()
            title = w.groupValues[2].ifEmpty { src }
            rest = body.substring(w.range.last + 1)
        } else if (l != null) {
            title = l.groupValues[1]
            rest = body.substring(l.range.last + 1)
        } else {
            if (body.startsWith("http://") || body.startsWith("https://") || body.startsWith("![[")) return null
            val end = END.find(body)?.range?.first ?: body.length
            title = body.substring(0, end)
            rest = body.substring(end)
        }
        title = title.trim().replace(KIND, "")
        var year: Int? = null
        YEAR.find(title)?.takeIf { it.range.last == title.length - 1 }?.let { year = it.groupValues[1].toInt(); title = title.substring(0, it.range.first).trim() }
        if (year == null) YEAR.find(rest)?.let { year = it.groupValues[1].toInt(); rest = rest.removeRange(it.range) }
        title = title.trim()
        if (title.length > MAX_TITLE || title.none { it.isLetterOrDigit() }) return null
        var on = ""
        DATE.find(rest)?.let {
            on = "%04d-%02d-%02d".format(Locale.US, it.groupValues[1].toInt(), it.groupValues[2].toInt(), it.groupValues[3].toInt())
            rest = rest.removeRange(it.range)
        }
        var with = emptyList<String>()
        WITH.find(rest)?.let { x ->
            with = ANY_WIKI.findAll(x.groupValues[1]).map { it.groupValues[2].ifEmpty { it.groupValues[1] }.trim() }.toList()
            rest = rest.removeRange(x.range)
        }
        return Line(title, year, status, on, with, tidy(rest), src)
    }

    /** What's left of a line, as words: links as their names, and without the marks around it. */
    private fun tidy(rest: String): String {
        var s = flat(ANY_WIKI.replace(rest) { it.groupValues[2].ifEmpty { it.groupValues[1] } })
        fun edges(x: String) = x.trim(' ', '-', '–', '—', ',', ':', ';')
        s = edges(s).replace(WORDS, "")
        s = edges(s)
        if (s.startsWith("(") && s.endsWith(")") && s.count { it == '(' } == 1) s = s.substring(1, s.length - 1)
        return s.trim().take(MAX_NOTE)
    }

    // --- A note, split into his part and the app's ---

    /** [his]: his lines (with any he wrote in the app's section); [kept]: those last ones as they are; [text] is untouched. */
    class Split(val text: String, val his: List<String>, val kept: List<String>, val from: Int, val to: Int) {
        val hasSection: Boolean get() = from >= 0
    }

    /**
     * Finds the app's section: its heading and the bullets right under it. A bullet there that isn't one
     * the app wrote ([ours]) is his: he added it or changed it, so it's kept, and read like the rest.
     */
    fun split(text: String, ours: Set<String>): Split {
        val his = ArrayList<String>()
        val kept = ArrayList<String>()
        var from = -1
        var to = -1
        var pos = 0
        var inside = false
        while (pos <= text.length) {
            val nl = text.indexOf('\n', pos)
            val end = if (nl < 0) text.length else nl
            val line = text.substring(pos, end).trimEnd('\r')
            val next = if (nl < 0) text.length else nl + 1
            if (from < 0 && line.trim() == HEADING) {
                from = pos
                to = next
                inside = true
            } else if (inside && BULLET.matches(line)) {
                to = next
                if (line.trimEnd() !in ours) {
                    kept.add(line.trimEnd())
                    his.add(line)
                }
            } else if (!(inside && line.isBlank())) {
                inside = false
                his.add(line)
            }
            if (nl < 0) break
            pos = next
        }
        return Split(text, his, kept, from, to)
    }

    /**
     * The whole note with the app's section made of [lines] (and his [Split.kept] ones after them): in the
     * same place, or at the end when it's new. Nothing to say and nothing there: the note as it was.
     */
    fun withSection(s: Split, lines: List<String>): String {
        val all = lines + s.kept
        val nl = if (s.text.contains("\r\n")) "\r\n" else "\n"
        val body = if (all.isEmpty()) "" else (listOf(HEADING) + all).joinToString(nl)
        if (s.hasSection) {
            val after = s.text.substring(s.to)
            if (body.isEmpty()) return s.text.substring(0, s.from) + after
            val ended = s.text.substring(s.from, s.to).endsWith("\n")
            return s.text.substring(0, s.from) + body + (if (ended || after.isNotEmpty()) nl else "") + after
        }
        if (body.isEmpty()) return s.text
        val gap = when {
            s.text.isEmpty() -> ""
            s.text.endsWith("\n$nl") || s.text.endsWith("\n\n") -> ""
            s.text.endsWith("\n") -> nl
            else -> nl + nl
        }
        return s.text + gap + body + nl
    }

    /** His movies in a note, by [norm]; several lines for one movie are taken together (seen wins). */
    fun read(his: List<String>, seenNote: Boolean): Map<String, Line> {
        val out = LinkedHashMap<String, Line>()
        his.forEachIndexed { i, text ->
            val l = line(text, seenNote) ?: return@forEachIndexed
            // "Coen Brothers" with films under it is a heading, not a movie.
            val depth = indent(text)
            if (his.getOrNull(i + 1)?.let { BULLET.matches(it) && indent(it) > depth } == true) return@forEachIndexed
            val k = norm(l.title) + (l.year?.let { "|$it" } ?: "")
            val had = out[k]
            out[k] = if (had == null) l else had.copy(
                status = if (had.status == SEEN || l.status == SEEN) SEEN else had.status,
                on = had.on.ifEmpty { l.on }, with = had.with.ifEmpty { l.with }, note = had.note.ifEmpty { l.note }, src = had.src ?: l.src,
            )
        }
        return out
    }

    private fun indent(s: String): Int = s.takeWhile { it == ' ' || it == '\t' }.sumOf { (if (it == '\t') 4 else 1).toInt() }

    /** A title as it's compared: no case, accents, marks, "the" in front or "(movie)" after. */
    fun norm(title: String): String = plain(title.trim().replace(KIND, "").replace("&", " and ")).replace(Regex("^(the|a|an)-(?=.)"), "")

    private fun plain(s: String) = Normalizer.normalize(s, Normalizer.Form.NFKD).replace(Regex("[\\u0300-\\u036f'’]"), "").lowercase(Locale.ROOT)
        .replace(Regex("[^a-z0-9]+"), "-").trim('-')

    /** The key Jono Dash gives a new movie (keyFor in its src/logic/movies.ts). */
    fun keyFor(title: String, year: Int?): String =
        Normalizer.normalize(title, Normalizer.Form.NFKD).replace(Regex("[\\u0300-\\u036f']"), "").lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "-").replace(Regex("^-|-$"), "").ifEmpty { "movie" }.take(80) + (year?.let { "-$it" } ?: "")

    /** Finds the movie a line of his is about. */
    class Finder(movies: List<Movie>) {
        private val by = HashMap<String, MutableList<Movie>>()

        init {
            movies.forEach { m -> setOfNotNull(norm(m.title), m.src?.let { norm(it) }).filter { it.isNotEmpty() }.forEach { by.getOrPut(it) { ArrayList() }.add(m) } }
        }

        fun find(l: Line): Movie? {
            var c = (by[norm(l.title)].orEmpty() + l.src?.let { by[norm(it)] }.orEmpty()).distinctBy { it.key }
            // Release years differ by one between lists often enough.
            if (l.year != null) c = c.filter { it.year == null || Math.abs(it.year!! - l.year) <= 1 }.sortedBy { if (it.year == l.year) 0 else 1 }
            if (c.size < 2 || l.year != null) return c.firstOrNull()
            // No year and several movies by that name: the one that's on his lists, else the newest.
            return c.sortedWith(compareBy<Movie>({ if (it.status == WANT) 0 else if (it.status == SEEN) 1 else 2 }, { -(it.year ?: 0) })).first()
        }
    }

    // --- From his notes to the hub ---

    /** What's remembered of his lines, to see what's new next time. */
    fun remember(lines: Map<String, Line>): Map<String, Any?> = lines.mapValues { (_, l) -> listOf(l.status, l.on, l.with.joinToString("|"), l.note) }

    /**
     * What he changed in a note since [before] ([remember] of it then), as whole `c`s by movie key. Only
     * what he did counts: a line that was there before and reads the same never changes anything, and a
     * line he took out isn't taken as anything.
     */
    fun changes(now: Map<String, Line>, before: Map<String, Any?>, movies: List<Movie>, at: String): Map<String, Map<String, Any?>> {
        val find = Finder(movies)
        val out = LinkedHashMap<String, Map<String, Any?>>()
        for ((k, l) in now) {
            val had = (before[k] as? List<*>)?.map { it as? String ?: "" }
            if (had != null && had == listOf(l.status, l.on, l.with.joinToString("|"), l.note)) continue
            val m = find.find(l)
            val patch = LinkedHashMap<String, Any?>()
            when {
                m == null -> patch["st"] = l.status
                l.status == SEEN && m.status != SEEN && had?.get(0) != SEEN -> patch["st"] = SEEN
                l.status == WANT && m.status == GONE && had == null -> patch["st"] = WANT
                l.status == WANT && m.status == SEEN && had?.get(0) == SEEN -> patch["st"] = WANT // he unticked it
            }
            fun take(i: Int, name: String, new: String, have: String, value: Any) {
                if (new.isEmpty() || new == have || new == had?.get(i)) return
                // A line that's new to the app never writes over something already said there.
                if (had == null && have.isNotEmpty()) return
                patch[name] = value
            }
            take(1, "on", l.on, m?.on.orEmpty(), l.on)
            take(2, "with", l.with.joinToString("|"), m?.with.orEmpty().joinToString("|"), l.with)
            take(3, "note", l.note, m?.note.orEmpty(), l.note)
            if (patch.isEmpty()) continue
            val key = m?.key ?: keyFor(l.title, l.year)
            val base: Map<String, Any?> = if (m == null) {
                linkedMapOf<String, Any?>("t" to l.title, "y" to l.year?.toLong()).also { c -> l.src?.let { c["src"] = it } }
            } else linkedMapOf<String, Any?>("t" to m.title, "y" to m.year?.toLong()) + m.changes
            out[key] = (out[key] ?: base) + patch + mapOf("at" to at)
        }
        return out
    }

    // --- From the hub to his notes ---

    class Sections(val seen: List<String>, val want: List<String>)

    /**
     * The app's lines for each note: the movies changed in Jono Dash that his own lines ([his], from both
     * notes) don't already say. [groups] names what a movie is saved for; [titles] are the vault's notes
     * by lowercase title, so a movie or a person with a note is linked.
     */
    fun sections(movies: List<Movie>, his: List<Line>, groups: Map<String, String>, titles: Map<String, String>): Sections {
        val find = Finder(movies)
        val lines = HashMap<String, MutableList<Line>>()
        his.forEach { l -> find.find(l)?.let { lines.getOrPut(it.key) { ArrayList() }.add(l) } }
        fun said(m: Movie): Boolean = lines[m.key].orEmpty().any { l ->
            l.status == m.status && (m.changed("on") == null || m.on.isEmpty() || m.on == l.on) && (m.changed("note") == null || m.note.isEmpty() || m.note == l.note) &&
                (m.changed("with") == null || m.with.isEmpty() || m.with == l.with) && verdict(m).isEmpty() && savedFor(m, groups).isEmpty()
        }
        fun worth(m: Movie) = m.changes.isNotEmpty() && (m.status == SEEN || m.status == WANT) &&
            (m.changed("st") != null || listOf("on", "note").any { !(m.changed(it) as? String).isNullOrBlank() } || strings(m.changed("with")).isNotEmpty() ||
                verdict(m).isNotEmpty() || savedFor(m, groups).isNotEmpty())
        val mine = movies.filter { worth(it) && !said(it) }
        return Sections(
            seen = mine.filter { it.status == SEEN }.sortedWith(compareByDescending<Movie> { it.on }.thenBy { norm(it.title) }).map { "- " + body(it, groups, titles) },
            want = mine.filter { it.status == WANT }.sortedBy { norm(it.title) }.map { "- [ ] " + body(it, groups, titles) },
        )
    }

    private fun on(v: Any?) = (v as? Number)?.toInt() == 1
    private fun verdict(m: Movie): String = if (m.status != SEEN) "" else listOfNotNull(
        when ((m.changed("r") as? Number)?.toInt()) { 1 -> "liked"; -1 -> "didn’t like"; else -> null },
        if (on(m.changed("fav"))) "favorite" else null, if (on(m.changed("again"))) "watch again" else null,
    ).joinToString(", ")

    private fun savedFor(m: Movie, groups: Map<String, String>): String =
        if (m.status != WANT) "" else strings(m.changed("for")).map { groups[it] ?: it }.joinToString(", ")

    /** `Dune (2021) - [[2026-1-5]] w [[Sam]] - liked, favorite - what he thought of it` */
    private fun body(m: Movie, groups: Map<String, String>, titles: Map<String, String>): String {
        fun link(name: String): String = titles[name.lowercase(Locale.ROOT)]?.let { if (it == name) "[[$it]]" else "[[$it|$name]]" } ?: name
        val title = flat(m.title).replace("[[", "").replace("]]", "")
        val note = m.src?.let { titles[it.lowercase(Locale.ROOT)] } ?: titles["$title (movie)".lowercase(Locale.ROOT)]
        val b = StringBuilder(if (note != null) (if (note == title) "[[$note]]" else "[[$note|$title]]") else title)
        m.year?.let { b.append(" ($it)") }
        val whenWho = ArrayList<String>()
        if (m.status == SEEN) {
            Regex("^(\\d{4})-(\\d\\d)-(\\d\\d)$").find(m.on)?.let { whenWho.add("[[${it.groupValues[1]}-${it.groupValues[2].toInt()}-${it.groupValues[3].toInt()}]]") }
            if (m.with.isNotEmpty()) whenWho.add("w " + m.with.joinToString(", ") { link(flat(it)) })
        }
        val parts = listOf(whenWho.joinToString(" "), verdict(m), savedFor(m, groups).let { if (it.isEmpty()) "" else "for $it" }, m.note)
        parts.filter { it.isNotEmpty() }.forEach { b.append(" - ").append(it) }
        return b.toString().trimEnd()
    }
}
