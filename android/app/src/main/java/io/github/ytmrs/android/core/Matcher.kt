// SPDX-License-Identifier: GPL-3.0-only
//
// Finds the YouTube Music song for a track from another service ("Artist - Title" from
// Spotify, a CSV, a pasted list). This is a Kotlin port of the matching in ytm-rs
// (src/transfer/mod.rs) by grapedjuice: https://github.com/grapedjuice/ytm-rs  (GPL-3.0).
// The scoring rules and their reasons are theirs; so are the cases in the tests.

package io.github.ytmrs.android.core

import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.max

/** A track as the other service names it. */
data class SourceTrack(val name: String, val artists: List<String>, val durationSec: Int? = null) {
    val artistLine: String get() = artists.joinToString(", ")
}

/** A YouTube Music song for a [SourceTrack]; [sure] is false when it only might be the one. */
data class Match(val track: Track, val sure: Boolean)

object Matcher {
    private val VARIANTS = listOf(
        "remix", "edit", "mix", "live", "karaoke", "instrumental", "cover", "sped up", "slowed", "acoustic",
        "version", "made famous", "originally performed", "in the style of", "tribute", "tv size",
    )

    /**
     * What to search for, best first: the plain title and the main artist, the way a person types
     * it ("GO The Kid LAROI"), then everything listed. YouTube Music answers a query full of
     * "(feat. ...)" with the featured artists' other songs, not the song.
     */
    fun queries(t: SourceTrack): List<String> {
        val first = t.artists.firstOrNull().orEmpty()
        val out = ArrayList<String>()
        out.add("${plainTitle(t.name)} $first".trim())
        val full = "${t.name} ${t.artists.joinToString(" ")}".trim()
        if (full !in out) out.add(full)
        return out
    }

    /** The title without "(feat. ...)", "[Remastered]" or " - 2011 Remaster". */
    fun plainTitle(s: String): String {
        val cuts = listOf(s.indexOf('('), s.indexOf('['), s.indexOf(" - ")).filter { it >= 0 }
        val cut = cuts.minOrNull() ?: s.length
        val head = s.substring(0, cut).trim()
        return if (head.isEmpty()) s.trim() else head
    }

    /**
     * The best song for [t] among the first five results of each search, and whether it is surely
     * the same song. The fuller query only runs when the plain one found nothing sure.
     */
    fun find(search: (String) -> List<Track>, t: SourceTrack): Match? {
        val hits = ArrayList<Track>()
        for (q in queries(t)) {
            for (h in search(q).take(5)) {
                if (hits.none { it.videoId == h.videoId }) hits.add(h)
            }
            val b = best(hits, t)
            if (b != null && b.sure) return b
        }
        return best(hits, t)
    }

    /** Ties go to YouTube's own order (the earliest result). */
    fun best(hits: List<Track>, t: SourceTrack): Match? {
        val hit = hits.maxByOrNull { score(it, t) } ?: return null
        return Match(hit, matches(hit, t))
    }

    fun matches(hit: Track, t: SourceTrack): Boolean {
        val sameLength = gap(hit, t)?.let { it <= 3 } == true
        return titleScore(hit, t) > 0 && !tooLongOrShort(hit, t) &&
            (t.artists.any { sameArtist(hit, it) } || (sameLength && otherScript(hit, t)))
    }

    /**
     * 4 for the same title, 3 for one a letter or so off ("Mais Que Nada" for "Mas Que Nada"),
     * 2 when one holds the other. YouTube writes Japanese and other titles as
     * "はつこい - Hatsukoi": either half may be the title.
     */
    fun titleScore(hit: Track, t: SourceTrack): Int {
        val want = baseTitle(t.name)
        val parts = listOf(hit.title) + hit.title.split(" - ")
        return parts.map { baseTitle(it) }.maxOf { got ->
            when {
                want.isEmpty() || got.isEmpty() -> 0
                want == got -> 4
                similar(want, got) -> 3
                want.contains(got) || got.contains(want) -> 2
                else -> 0
            }
        }
    }

    /** At most one edit per seven letters, for titles of six letters or more. */
    fun similar(a0: String, b0: String): Boolean {
        val a = a0.codePoints().toArray()
        val b = b0.codePoints().toArray()
        val longest = max(a.size, b.size)
        if (minOf(a.size, b.size) < 6 || abs(a.size - b.size) * 7 > longest) return false
        val row = IntArray(b.size + 1) { it }
        for (i in a.indices) {
            var diag = row[0]
            row[0] = i + 1
            for (j in b.indices) {
                val next = minOf(diag + (if (a[i] != b[j]) 1 else 0), row[j] + 1, row[j + 1] + 1)
                diag = row[j + 1]
                row[j + 1] = next
            }
        }
        return row[b.size] * 7 <= longest
    }

    private fun name(s0: String): String {
        val s = s0.trim()
        return norm(if (s.length >= 4 && s.substring(0, 4).equals("the ", ignoreCase = true)) s.substring(4) else s)
    }

    /**
     * Whether a result credits this artist: by name, give or take "The" and a typo, or as part of
     * a group ("The Miracles" for "Smokey Robinson & The Miracles").
     */
    fun sameArtist(hit: Track, artist: String): Boolean {
        val want = name(artist)
        val line = norm(hit.artistLine)
        val members = artist.split(" & ").flatMap { it.split(" and ") }.flatMap { it.split(", ") }.map { name(it) }
        return want.isNotEmpty() && (
            line.contains(want) ||
                hit.artists.map { name(it) }.any { got -> similar(want, got) || (members.size > 1 && got in members) }
            )
    }

    /** One side names the artist in Latin letters and the other doesn't, so names can't be compared. */
    private fun otherScript(hit: Track, t: SourceTrack): Boolean {
        fun latin(s: String) = s.any { it in 'a'..'z' || it in 'A'..'Z' }
        return latin(t.artistLine) != latin(hit.artistLine)
    }

    private fun gap(hit: Track, t: SourceTrack): Int? {
        val a = hit.durationSec ?: return null
        val b = t.durationSec ?: return null
        return abs(a - b)
    }

    /** A different recording (a live take, an extended mix), not just another master. */
    private fun tooLongOrShort(hit: Track, t: SourceTrack): Boolean =
        gap(hit, t)?.let { it > max(30, (t.durationSec ?: 0) / 5) } == true

    /**
     * Lowercase alphanumerics, with "(feat. ...)" / " - Remastered" style suffixes cut off. A title
     * that starts with brackets keeps them: "(Sittin' On) the Dock of the Bay".
     */
    fun baseTitle(s0: String): String {
        val s = s0.trim()
        val from = if (s.startsWith("(") || s.startsWith("[")) {
            val i = listOf(s.indexOf(')'), s.indexOf(']')).filter { it >= 0 }.minOrNull()
            if (i == null) s.length else i + 1
        } else 0
        val rest = s.substring(from)
        val cuts = listOf(rest.indexOf('('), rest.indexOf('['), rest.indexOf(" - ")).filter { it >= 0 }
        val cut = cuts.minOrNull()?.let { from + it } ?: s.length
        return norm(s.substring(0, cut))
    }

    /** Lowercase letters and digits, accents dropped ("RŮDE" is "rude"), full-width forms made plain. */
    fun norm(s: String): String {
        val sb = StringBuilder()
        for (c in Normalizer.normalize(s.replace("&", "and"), Normalizer.Form.NFKD)) {
            if (c in '\u0300'..'\u036f') continue
            if (Character.isLetterOrDigit(c)) sb.append(c)
        }
        return sb.toString().lowercase()
    }

    fun score(hit: Track, t: SourceTrack): Int {
        val title = titleScore(hit, t)
        var score = title
        for ((i, artist) in t.artists.withIndex()) {
            if (sameArtist(hit, artist)) score += if (i == 0) 3 else 1
        }
        // The length only says something about a song with the title (or the title in another script).
        val g = gap(hit, t)
        score += when {
            g != null && g <= 3 && title > 0 -> 3
            g != null && g in 4..10 && title > 0 -> 1
            tooLongOrShort(hit, t) -> -3
            else -> 0
        }
        // A remix should find that remix, and an original shouldn't find one.
        val wanted = t.name.lowercase()
        val got = hit.title.lowercase()
        for (v in VARIANTS) {
            val inGot = got.contains(v)
            val inWanted = wanted.contains(v)
            if (inGot && !inWanted) score -= 1 else if (inGot && inWanted) score += 1
        }
        return score
    }
}
