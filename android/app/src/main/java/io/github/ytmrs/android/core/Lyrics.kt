// SPDX-License-Identifier: GPL-3.0-only
//
// Synced lyrics from LRCLib (https://lrclib.net). The matching rule (same song within
// 3 s of the stream's length, synced over plain) follows ytm-rs (src/lyrics.rs) by
// grapedjuice: https://github.com/grapedjuice/ytm-rs  (GPL-3.0).

package io.github.ytmrs.android.core

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.math.abs

object Lrc {
    private val STAMP = Regex("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?]")

    /** Parses LRC text: `[mm:ss.xx] words`, several stamps per line allowed. Tags are ignored. */
    fun parse(text: String): List<LyricLine> {
        val out = ArrayList<LyricLine>()
        for (raw in text.lines()) {
            val stamps = STAMP.findAll(raw).toList()
            if (stamps.isEmpty()) continue
            val words = raw.substring(stamps.last().range.last + 1).trim()
            for (m in stamps) {
                val min = m.groupValues[1].toLong()
                val sec = m.groupValues[2].toLong()
                val frac = m.groupValues[3]
                val ms = when (frac.length) {
                    0 -> 0L
                    1 -> frac.toLong() * 100
                    2 -> frac.toLong() * 10
                    else -> frac.take(3).toLong()
                }
                out.add(LyricLine((min * 60 + sec) * 1000 + ms, words))
            }
        }
        return out.sortedBy { it.startMs }
    }

    fun parsePlain(text: String): List<LyricLine> =
        text.lines().map { it.trim() }.map { LyricLine(-1, it) }
            .dropWhile { it.text.isEmpty() }.dropLastWhile { it.text.isEmpty() }

    /** The index of the line being sung at [positionMs], or -1 before the first one. */
    fun currentIndex(lines: List<LyricLine>, positionMs: Long): Int {
        var idx = -1
        for (i in lines.indices) {
            if (lines[i].startMs <= positionMs) idx = i else break
        }
        return idx
    }
}

class LrcLib(private val http: Http, private val userAgent: String) {

    /** The best lyrics for the song, or null when there are none or LRCLib can't be reached. */
    fun find(title: String, artist: String, durationSec: Int?): Lyrics? {
        val t = bareTitle(title)
        val a = artist.substringBefore(",").substringBefore("&").trim()
        if (t.isEmpty() || a.isEmpty()) return null
        val url = "https://lrclib.net/api/search?track_name=${enc(t)}&artist_name=${enc(a)}"
        val res = http.get(url, mapOf("User-Agent" to userAgent), 10_000)
        if (!res.ok) return null
        val hits = try { JSONArray(res.body) } catch (e: JSONException) { return null }
        return pick(hits, durationSec)
    }

    companion object {
        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

        /** "Song (feat. X) - Remastered 2011" -> "Song". */
        fun bareTitle(title: String): String {
            var s = title.replace(Regex("\\s*[(\\[][^)\\]]*[)\\]]"), "")
            s = s.substringBefore(" - ")
            return s.trim()
        }

        fun pick(hits: JSONArray, durationSec: Int?): Lyrics? {
            val candidates = ArrayList<JSONObject>()
            for (i in 0 until hits.length()) {
                val h = hits.optJSONObject(i) ?: continue
                if (h.optBoolean("instrumental", false)) continue
                if (durationSec != null && durationSec > 0) {
                    val d = h.optDouble("duration", Double.NaN)
                    if (d.isNaN() || abs(d - durationSec) > 3.0) continue
                }
                candidates.add(h)
            }
            fun off(h: JSONObject) = if (durationSec == null) 0.0 else abs(h.optDouble("duration", 0.0) - durationSec)
            fun synced(h: JSONObject) = h.optString("syncedLyrics", "").isNotBlank()
            val best = candidates.sortedWith(compareBy({ !synced(it) }, { off(it) })).firstOrNull() ?: return null
            val syncedText = best.optString("syncedLyrics", "")
            if (syncedText.isNotBlank()) {
                val lines = Lrc.parse(syncedText)
                if (lines.isNotEmpty()) return Lyrics(lines, true)
            }
            val plain = best.optString("plainLyrics", "")
            if (plain.isNotBlank()) return Lyrics(Lrc.parsePlain(plain), false)
            return null
        }
    }
}
