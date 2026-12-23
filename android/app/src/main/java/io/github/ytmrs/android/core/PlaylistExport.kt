// SPDX-License-Identifier: GPL-3.0-only
//
// A playlist's songs as a CSV or JSON file, in the shape ytm-rs (src/playlist_export.rs) by
// grapedjuice (now Aeri) writes: https://github.com/grapedjuice/ytm-rs  (GPL-3.0).

package io.github.ytmrs.android.core

import org.json.JSONArray
import org.json.JSONObject

object PlaylistExport {
    /** A spreadsheet would read this cell as a formula; a `'` in front keeps it text. */
    private fun formulaLike(cell: String) = cell.isNotEmpty() && cell[0] in "=+-@\t\r\n"

    private fun cell(s: String): String = "\"" + (if (formulaLike(s)) "'" else "") + s.replace("\"", "\"\"") + "\""

    /** UTF-8 with a BOM so Excel recognises it. */
    fun csv(tracks: List<Track>): String {
        val sb = StringBuilder("\uFEFFposition,title,artists,album,durationSeconds,videoId,url\r\n")
        for ((i, t) in tracks.withIndex()) {
            sb.append(i + 1).append(',')
                .append(cell(t.title)).append(',')
                .append(cell(t.artists.joinToString(", "))).append(',')
                .append(cell(t.album.orEmpty())).append(',')
                .append(t.durationSec?.toString().orEmpty()).append(',')
                .append("\"").append(t.videoId.replace("\"", "\"\"")).append("\",")
                .append("\"https://music.youtube.com/watch?v=").append(t.videoId.replace("\"", "\"\"")).append("\"\r\n")
        }
        return sb.toString()
    }

    fun json(page: CollectionPage): String {
        val rows = JSONArray()
        for ((i, t) in page.tracks.withIndex()) {
            rows.put(
                JSONObject()
                    .put("position", i + 1)
                    .put("title", t.title)
                    .put("artists", JSONArray(t.artists))
                    .put("album", t.album ?: JSONObject.NULL)
                    .put("durationSeconds", t.durationSec ?: JSONObject.NULL)
                    .put("videoId", t.videoId)
                    .put("url", "https://music.youtube.com/watch?v=${t.videoId}"),
            )
        }
        return JSONObject()
            .put("name", page.title)
            .put("id", page.playlistId ?: page.id.removePrefix("VL"))
            .put("description", page.description ?: JSONObject.NULL)
            .put("trackCount", page.tracks.size)
            .put("tracks", rows)
            .toString(2)
    }

    /** "1 hr 12 min", "48 min", "3 min" for a playlist's header; null when no song has a length. */
    fun totalTime(tracks: List<Track>): String? {
        val secs = tracks.sumOf { it.durationSec ?: 0 }
        if (secs <= 0) return null
        val minutes = (secs + 30) / 60
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h > 0 && m > 0 -> "$h hr $m min"
            h > 0 -> "$h hr"
            else -> "${maxOf(m, 1)} min"
        }
    }
}
