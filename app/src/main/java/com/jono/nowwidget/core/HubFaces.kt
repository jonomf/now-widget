package com.jono.nowwidget.core

import java.security.MessageDigest
import java.util.Base64

/**
 * People's pictures in the hub, for Jono Dash (hub/PROTOCOL.md, "People's pictures"): one `doc` record a
 * person, holding Flick's small picture of them. What to send and what to take out again is worked out
 * here; FaceSync keeps the pictures and does the sending. No Android in here.
 */
object HubFaces {
    /** As text it still fits a hub cell (50,000 characters) with room to spare. Flick's are about 4 KB. */
    const val MAX_BYTES = 30_000
    private const val PRE = "jonodash:doc:faces/"
    /** The hash of one that was taken out. */
    const val GONE = "-"

    class Sent(val hash: String, val v: Long)
    class Out(val id: String, val rec: Map<String, Any?>, val hash: String)

    /** The person's record, by name however it's written; the name itself isn't in it. */
    fun id(name: String): String = PRE + hex(Faces.key(name).toByteArray(Charsets.UTF_8)).take(16)

    /** What kind of picture it is, by how it starts; null: not one that's sent. */
    fun type(b: ByteArray): String? {
        fun at(i: Int, s: String) = b.size >= i + s.length && s.indices.all { b[i + it] == s[it].code.toByte() }
        return when {
            at(0, "RIFF") && at(8, "WEBP") -> "webp"
            at(1, "PNG") -> "png"
            b.size > 2 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> "jpeg"
            else -> null
        }
    }

    /** [pictures] (Flick's, by its names) for the [people] of this log, by theirs. Nobody else's. */
    fun pick(people: Collection<String>, pictures: Map<String, ByteArray>): Map<String, ByteArray> =
        people.distinctBy { Faces.key(it) }.mapNotNull { name ->
            Faces.match(name, pictures.keys)?.let { pictures[it] }?.takeIf { it.size <= MAX_BYTES && type(it) != null }?.let { name to it }
        }.toMap()

    /** What to send so the hub has exactly [wanted], after [sent]. */
    fun plan(wanted: Map<String, ByteArray>, sent: Map<String, Sent>): List<Out> {
        val put = wanted.mapNotNull { (name, b) ->
            val type = type(b) ?: return@mapNotNull null
            val h = hex(name.toByteArray(Charsets.UTF_8) + b).take(32)
            val rec = mapOf("k" to "doc", "id" to id(name), "c" to mapOf("n" to name.trim(), "m" to type, "p" to Base64.getEncoder().encodeToString(b)))
            Out(id(name), rec, h)
        }
        val ids = put.map { it.id }.toSet()
        val gone = sent.filter { (id, s) -> id !in ids && s.hash != GONE }.keys.map { Out(it, HubRecords.tombstone(it, "doc"), GONE) }
        return put.filter { sent[it.id]?.hash != it.hash } + gone
    }

    private fun hex(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
}
