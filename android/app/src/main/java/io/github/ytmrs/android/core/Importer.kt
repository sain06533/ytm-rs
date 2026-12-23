// SPDX-License-Identifier: GPL-3.0-only
//
// Playlists from other apps, as lists of [SourceTrack]s: a CSV export (Exportify for Spotify
// and similar), a pasted "Artist - Title" list, or a public Spotify playlist link.
// The idea (read the other service's playlist, then match each song on YouTube Music) is
// ytm-rs's transfer feature (src/transfer/): https://github.com/grapedjuice/ytm-rs  (GPL-3.0).

package io.github.ytmrs.android.core

import org.json.JSONException
import org.json.JSONObject

data class ImportedList(
    val name: String?,
    val tracks: List<SourceTrack>,
    /** Lines or rows that couldn't be read as a song. */
    val skipped: Int = 0,
    /** Something the person should know about the list (e.g. that it was cut short). */
    val note: String? = null,
)

object Importer {

    // ---------------------------------------------------------------------- CSV

    /** RFC 4180-ish: quoted fields, doubled quotes, commas and newlines inside quotes. */
    fun parseCsv(text0: String): List<List<String>> {
        val text = text0.removePrefix("\uFEFF")
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && i + 1 < text.length && text[i + 1] == '"' -> { field.append('"'); i++ }
                c == '"' -> quoted = !quoted
                !quoted && c == ',' -> { row.add(field.toString()); field.setLength(0) }
                !quoted && (c == '\n' || c == '\r') -> {
                    if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    row.add(field.toString()); field.setLength(0)
                    if (row.any { it.isNotEmpty() }) rows.add(row)
                    row = ArrayList()
                }
                else -> field.append(c)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) {
            row.add(field.toString())
            if (row.any { it.isNotEmpty() }) rows.add(row)
        }
        return rows
    }

    private val TITLE_HEADERS = listOf("track name", "track title", "song name", "song title", "track", "title", "song", "name")
    private val ARTIST_HEADERS = listOf("artist name(s)", "artist names", "artist name", "artists", "artist", "album artist name(s)")
    private val DURATION_HEADERS = listOf("duration (ms)", "duration_ms", "duration ms", "durationseconds", "duration (s)", "duration_seconds", "duration", "length", "time")

    private fun column(header: List<String>, names: List<String>): Int {
        for (n in names) {
            val i = header.indexOfFirst { it.trim().lowercase() == n }
            if (i >= 0) return i
        }
        return -1
    }

    /** A CSV with a header row naming (at least) the title and artist columns. */
    fun fromCsv(text: String, name: String? = null): ImportedList? {
        val rows = parseCsv(text)
        if (rows.size < 2) return null
        val header = rows[0]
        val title = column(header, TITLE_HEADERS)
        val artist = column(header, ARTIST_HEADERS)
        if (title < 0) return null
        val durationCol = column(header, DURATION_HEADERS)
        val inMs = durationCol >= 0 && header[durationCol].lowercase().contains("ms")
        val tracks = ArrayList<SourceTrack>()
        var skipped = 0
        for (r in rows.drop(1)) {
            val t = r.getOrNull(title)?.trim().orEmpty()
            if (t.isEmpty()) { skipped++; continue }
            val artists = if (artist < 0) emptyList() else
                r.getOrNull(artist).orEmpty().split(";").map { it.trim() }.filter { it.isNotEmpty() }
            val dur = if (durationCol < 0) null else duration(r.getOrNull(durationCol).orEmpty(), inMs)
            tracks.add(SourceTrack(t, artists, dur))
        }
        return ImportedList(name, tracks, skipped)
    }

    private fun duration(raw: String, inMs: Boolean): Int? {
        val v = raw.trim()
        if (v.isEmpty()) return null
        if (Parsers.looksLikeDuration(v)) return Parsers.parseDuration(v)
        val n = v.toDoubleOrNull() ?: return null
        return if (inMs || n > 10_000) (n / 1000).toInt() else n.toInt()
    }

    // --------------------------------------------------------------------- text

    // Leading "1. ", "2) " or a bullet ("- ", "• ", "* ") is list decoration, not part of the song.
    private val NUMBERING = Regex("^\\s*(?:\\d{1,4}\\s*[.)]|[-*•–—])\\s+")
    private val DASH = Regex("\\s[-–—]\\s")

    /**
     * One song per line, "Artist - Title" (or "Title - Artist" when [artistFirst] is false).
     * A line without a dash is taken as a title alone.
     */
    fun fromLines(text: String, artistFirst: Boolean = true, name: String? = null): ImportedList {
        val tracks = ArrayList<SourceTrack>()
        var skipped = 0
        for (raw in text.lines()) {
            val line = raw.replace(NUMBERING, "").trim()
            if (line.isEmpty()) continue
            val m = DASH.find(line)
            if (m == null) {
                tracks.add(SourceTrack(line, emptyList()))
                continue
            }
            val left = line.substring(0, m.range.first).trim()
            val right = line.substring(m.range.last + 1).trim()
            if (left.isEmpty() || right.isEmpty()) { skipped++; continue }
            val (artist, title) = if (artistFirst) left to right else right to left
            val artists = artist.split(Regex("\\s*[;,&]\\s*|\\s+x\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
            tracks.add(SourceTrack(title, if (artists.isEmpty()) listOf(artist) else artists))
        }
        return ImportedList(name, tracks, skipped)
    }

    // ------------------------------------------------------------------ Spotify

    private val SPOTIFY_PLAYLIST = Regex("(?:open\\.spotify\\.com/(?:intl-[a-z]+/)?playlist/|spotify:playlist:)([A-Za-z0-9]{10,30})")

    fun spotifyPlaylistId(link: String): String? = SPOTIFY_PLAYLIST.find(link)?.groupValues?.get(1)

    fun spotifyEmbedUrl(id: String) = "https://open.spotify.com/embed/playlist/$id"

    /**
     * A public Spotify playlist, read from its embed page. Spotify lists at most 100 songs there,
     * so longer playlists come back cut short (and say so in [ImportedList.note]).
     */
    fun fromSpotifyEmbed(html: String): ImportedList? {
        val json = YtmApi.between(html, "<script id=\"__NEXT_DATA__\" type=\"application/json\">", "</script>") ?: return null
        val root = try { JSONObject(json) } catch (e: JSONException) { return null }
        val entity = root.obj("props", "pageProps", "state", "data", "entity") ?: return null
        val name = (entity.str("name") ?: entity.str("title"))?.takeIf { it.isNotBlank() }
        val tracks = ArrayList<SourceTrack>()
        var skipped = 0
        for (t in entity.objs("trackList")) {
            val title = t.optString("title", "").trim()
            if (title.isEmpty()) { skipped++; continue }
            val artists = t.optString("subtitle", "").replace('\u00a0', ' ')
                .split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val ms = t.optLong("duration", 0)
            tracks.add(SourceTrack(title, artists, if (ms > 0) (ms / 1000).toInt() else null))
        }
        if (tracks.isEmpty()) return null
        val note = if (tracks.size >= 100) "Spotify's public page shows at most 100 songs, so this may be only the start of the playlist. For all of it, export a CSV (for example with Exportify) and import that." else null
        return ImportedList(name, tracks, skipped, note)
    }

    /** Picks the right reader for a text file's contents. */
    fun fromFileText(text: String, name: String?): ImportedList? =
        fromCsv(text, name) ?: fromLines(text, true, name).takeIf { it.tracks.isNotEmpty() }
}
