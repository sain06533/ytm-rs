// SPDX-License-Identifier: GPL-3.0-only
//
// Lyrics from Aeri's lyrics proxy (a caching front for the Better Lyrics API, which gathers
// several providers), read at line level, with LRCLib as the fallback. The request, the stream
// format and which provider answers how follow ytm-rs's src/lyrics.rs and lyrics-server/ by
// grapedjuice (now Aeri): https://github.com/grapedjuice/ytm-rs  (GPL-3.0). Word-by-word timing,
// singers and translations, which ytm-rs also reads, are not used here.

package io.github.ytmrs.android.core

import org.json.JSONException
import org.json.JSONObject
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

object Ttml {
    /** `1.5s` / `2m` / `1h` / `250ms`, or `h:m:s.fff`, as milliseconds. */
    fun time(t0: String): Int {
        val t = t0.trim()
        if (t.isEmpty()) return 0
        for ((suffix, mul) in listOf("ms" to 1.0, "h" to 3_600_000.0, "m" to 60_000.0, "s" to 1000.0)) {
            if (t.endsWith(suffix)) {
                val n = t.removeSuffix(suffix)
                if (n.isNotEmpty() && n.all { it in '0'..'9' || it == '.' }) return Math.round((n.toDoubleOrNull() ?: 0.0) * mul).toInt()
            }
        }
        val s = t.split(':').map { part -> part.filter { it in '0'..'9' || it == '.' }.toDoubleOrNull() ?: 0.0 }
        val ms = when (s.size) {
            1 -> s[0] * 1000.0
            2 -> Math.floor(s[0]) * 60_000.0 + s[1] * 1000.0
            3 -> Math.floor(s[0]) * 3_600_000.0 + Math.floor(s[1]) * 60_000.0 + s[2] * 1000.0
            else -> 0.0
        }
        return Math.round(ms).toInt()
    }

    private fun local(e: Element) = e.nodeName.substringAfterLast(':')

    /** One line per `<p>`: its start and its words (background vocals, translations and romanization left out). */
    fun parse(text: String): List<LyricLine> {
        val doc = try {
            val f = DocumentBuilderFactory.newInstance()
            // Never load external things (not every parser knows these switches).
            try { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) } catch (e: Exception) { }
            val b = f.newDocumentBuilder()
            // Bad input just means no lyrics; keep the parser from printing about it.
            b.setErrorHandler(object : org.xml.sax.ErrorHandler {
                override fun warning(e: org.xml.sax.SAXParseException) {}
                override fun error(e: org.xml.sax.SAXParseException) {}
                override fun fatalError(e: org.xml.sax.SAXParseException) { throw e }
            })
            b.parse(InputSource(StringReader(text)))
        } catch (e: Exception) {
            return emptyList()
        }
        val out = ArrayList<LyricLine>()
        val all = doc.getElementsByTagName("*")
        for (i in 0 until all.length) {
            val p = all.item(i) as? Element ?: continue
            if (local(p) != "p") continue
            val begin = p.getAttribute("begin").ifEmpty { firstSpanBegin(p) }
            if (begin.isEmpty()) continue
            val words = StringBuilder()
            collect(p, words)
            val line = words.toString().replace(Regex("\\s+"), " ").trim()
            if (line.isNotEmpty()) out.add(LyricLine(time(begin).toLong(), line))
        }
        return out.sortedBy { it.startMs }
    }

    private fun firstSpanBegin(p: Element): String {
        val kids = p.getElementsByTagName("*")
        for (i in 0 until kids.length) {
            val b = (kids.item(i) as? Element)?.getAttribute("begin").orEmpty()
            if (b.isNotEmpty()) return b
        }
        return ""
    }

    private fun collect(n: Node, out: StringBuilder) {
        var c = n.firstChild
        while (c != null) {
            when (c.nodeType) {
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> out.append(c.nodeValue)
                Node.ELEMENT_NODE -> {
                    val e = c as Element
                    val role = e.getAttribute("ttm:role")
                    if (role != "x-bg" && role != "x-translation" && role != "x-roman") {
                        if (local(e) == "br") out.append(' ') else collect(e, out)
                    }
                }
            }
            c = c.nextSibling
        }
    }
}

object Qrc {
    /** The text inside `LyricContent="..."` when the lyrics come wrapped in XML. */
    fun content(t: String): String {
        val i = t.indexOf("LyricContent=\"")
        if (i < 0) return t
        val rest = t.substring(i + 14)
        var j = rest.indexOf('"')
        while (j >= 0) {
            val after = rest.substring(j + 1).trimStart()
            val eq = after.indexOf('=')
            if (after.startsWith("/>") || after.startsWith(">") ||
                (eq > 0 && after.substring(0, eq).all { it in 'a'..'z' || it in 'A'..'Z' })) {
                return rest.substring(0, j).replace("&quot;", "\"").replace("&amp;", "&")
            }
            j = rest.indexOf('"', j + 1)
        }
        return t
    }

    private class Header(val time: Int, val rest: String)

    /** `[start,duration]` at the start of a line. */
    private fun header(t: String): Header? {
        if (!t.startsWith("[")) return null
        val close = t.indexOf(']')
        if (close < 0) return null
        val nums = t.substring(1, close).split(',')
        if (nums.size != 2) return null
        val start = nums[0].toIntOrNull() ?: return null
        nums[1].toIntOrNull() ?: return null
        return Header(start, t.substring(close + 1))
    }

    /** The words of a line without their `(start,duration)` stamps. */
    fun words(t: String): String = t.replace(Regex("\\(\\d+,\\d+\\)"), "")

    private val CREDIT = Regex("^\\s*(作词|作曲|编曲|词|曲|制作人|混音|母带|Lyrics|Written by|Composer|Composed|Arranger|Producer)\\s*[:：]", RegexOption.IGNORE_CASE)

    private fun flat(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    fun parse(text: String, title: String, artist: String): List<LyricLine> {
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<LyricLine>()
        for (raw in content(text).split('\n')) {
            val l = raw.trim()
            if (l.isEmpty()) continue
            // Tag lines: [ti:...], [ar:...], [offset:...]
            if (l.startsWith("[") && l.length > 2 && l.substring(1).takeWhile { it != ':' && it != ']' }.let { it.isNotEmpty() && it.all { c -> c.isLetter() } } && l.contains(':')) continue
            val h = header(l) ?: continue
            val line = words(h.rest).trim()
            if (CREDIT.containsMatchIn(line)) continue
            if (out.size < 5) {
                val a = flat(line)
                val t = flat(title)
                val r = flat(artist)
                // The first lines often just name the song and its artist.
                if ((t.isNotEmpty() && a.contains(t) && r.isNotEmpty() && a.contains(r)) || (r.isNotEmpty() && a == r)) continue
            }
            if (line.isNotEmpty()) out.add(LyricLine(h.time.toLong(), line))
        }
        return out.sortedBy { it.startMs }
    }
}

/** One provider's lyrics out of the stream, in the order they are preferred. */
data class ProviderLyrics(val provider: String, val label: String, val lyrics: Lyrics)

object LyricsStream {
    /** The stream is complete when it says it answered and didn't fail. */
    fun clean(body: String): Boolean {
        var answered = false
        var error = false
        for (line in body.lines()) {
            when (line.removePrefix("event:").takeIf { line.startsWith("event:") }?.trim()) {
                "metadata", "done" -> answered = true
                "error" -> error = true
            }
        }
        return answered && !error
    }

    /** Every provider's lyrics in a complete server-sent-events answer. */
    fun parse(body: String, title0: String, artist0: String, durationSec: Int?): List<ProviderLyrics> {
        val out = ArrayList<ProviderLyrics>()
        var title = title0
        var artist = artist0
        for (block in body.split("\n\n").flatMap { it.split("\r\n\r\n") }) {
            var event = ""
            val data = StringBuilder()
            for (line in block.lines()) {
                if (line.startsWith("event:")) event = line.removePrefix("event:").trim()
                else if (line.startsWith("data:")) data.append(line.removePrefix("data:").trim())
            }
            if (data.isEmpty() || data.toString() == "[DONE]") continue
            val v = try { JSONObject(data.toString()) } catch (e: JSONException) { continue }
            if (event == "metadata") {
                v.str("song")?.let { title = it }
                v.str("artist")?.let { artist = it }
                continue
            }
            val r = v.optJSONObject("results") ?: continue
            fun s(k: String): String? = r.optString(k, "").takeIf { it.isNotEmpty() }
            fun push(provider: String, label: String, lines: List<LyricLine>, synced: Boolean) {
                if (lines.isEmpty()) return
                out.removeAll { it.provider == provider && it.lyrics.synced == synced }
                out.add(ProviderLyrics(provider, label, Lyrics(lines, synced, label)))
            }
            when (v.optString("provider", "")) {
                "lrclib" -> {
                    s("synced")?.let { push("lrclib", "LRCLib", Lrc.parse(it), true) }
                    s("plain")?.let { push("lrclib", "LRCLib", Lrc.parsePlain(it), false) }
                }
                "kugou" -> s("lyrics")?.let { raw ->
                    val lrc = try { JSONObject(raw).optString("lyrics", "") } catch (e: JSONException) { raw }
                    push("kugou", "KuGou", Lrc.parse(lrc), true)
                }
                "qq" -> s("lyrics")?.let { raw ->
                    val text = try { JSONObject(raw).optString("lyrics", "") } catch (e: JSONException) { raw }
                    push("qq", "QQ Music", Qrc.parse(text, title, artist), true)
                }
                "golyrics" -> s("lyrics")?.let { raw ->
                    val ttml = try { JSONObject(raw).optString("ttml", "").ifEmpty { raw } } catch (e: JSONException) { raw }
                    push("golyrics", "Better Lyrics", Ttml.parse(ttml), true)
                }
                "binimum" -> s("lyrics")?.let { push("binimum", "Binimum", Ttml.parse(it), true) }
            }
        }
        return out
    }

    private val PREFERENCE = listOf("golyrics", "binimum", "qq", "lrclib", "kugou")

    /** The best of them: a synced one in the preferred order, else plain words. */
    fun best(found: List<ProviderLyrics>): Lyrics? {
        for (p in PREFERENCE) {
            found.firstOrNull { it.provider == p && it.lyrics.synced }?.let { return it.lyrics }
        }
        return found.firstOrNull { !it.lyrics.synced }?.lyrics ?: found.firstOrNull()?.lyrics
    }
}

/** Finds lyrics: Aeri's proxy first, LRCLib directly when the proxy is down or has none. */
class LyricsService(
    private val http: Http,
    private val lrclib: LrcLib,
    private val userAgent: String,
    private val proxy: String = "https://lyrics.aerimusic.app/",
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    @Volatile private var downUntil = 0L

    fun find(videoId: String, title: String, artist: String, album: String?, durationSec: Int?): Lyrics? {
        val fromProxy = try { viaProxy(videoId, title, artist, album, durationSec) } catch (e: Exception) { null }
        if (fromProxy != null) return fromProxy
        return lrclib.find(title, artist, durationSec)
    }

    private fun viaProxy(videoId: String, title: String, artist: String, album: String?, durationSec: Int?): Lyrics? {
        if (clock() < downUntil || videoId.isEmpty()) return null
        val form = LinkedHashMap<String, String>()
        form["videoId"] = videoId
        if (title.isNotEmpty()) form["song"] = title
        if (artist.isNotEmpty()) form["artist"] = artist
        if (durationSec != null && durationSec > 0) form["duration"] = durationSec.toString()
        if (!album.isNullOrEmpty()) form["album"] = album
        form["alwaysFetchMetadata"] = "false"
        val res = try {
            http.postForm("${proxy}v2/lyrics", mapOf("User-Agent" to userAgent), form, 20_000)
        } catch (e: Exception) {
            downUntil = clock() + 60_000
            return null
        }
        if (!res.ok) {
            // A busy or broken proxy gets a rest; a refusal of this request alone doesn't.
            if (res.code == 429 || res.code >= 500) downUntil = clock() + 60_000
            return null
        }
        return LyricsStream.best(LyricsStream.parse(res.body, title, artist, durationSec))
    }
}
