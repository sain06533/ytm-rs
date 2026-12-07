// SPDX-License-Identifier: GPL-3.0-only
//
// YouTube Music's own InnerTube API as music.youtube.com calls it (the WEB_REMIX client).
// Request context, anonymous headers, visitor data and client version follow ytm-rs
// (src/ytmapi.rs) by grapedjuice: https://github.com/grapedjuice/ytm-rs  (GPL-3.0).

package io.github.ytmrs.android.core

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.TimeZone

class YtmApi(
    private val http: Http,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    class Web(val version: String, val visitorData: String, val at: Long)

    @Volatile private var web: Web? = null
    private val lock = Any()

    /** Client version and visitor ID, read from music.youtube.com and trusted for a day. */
    fun web(fresh: Boolean = false): Web {
        val cached = web
        if (!fresh && cached != null && clock() - cached.at < REFRESH_MS) return cached
        synchronized(lock) {
            val again = web
            if (!fresh && again != null && clock() - again.at < REFRESH_MS) return again
            val w = fetchWeb()
            web = w
            return w
        }
    }

    private fun fetchWeb(): Web {
        val res = http.get(ORIGIN, mapOf("User-Agent" to WEB_UA, "Cookie" to CONSENT), 20_000)
        if (!res.ok) throw ApiException("Couldn't reach YouTube Music (HTTP ${res.code})", res.code)
        val html = res.body
        val cookie = res.headers["set-cookie"].orEmpty().firstNotNullOfOrNull { c ->
            if (c.startsWith("__Secure-YEC=")) c.removePrefix("__Secure-YEC=").substringBefore(';').ifEmpty { null } else null
        }
        val visitor = cookie ?: between(html, "\"VISITOR_DATA\":\"", "\"")
            ?: throw ApiException("No YouTube visitor ID on the page")
        val version = between(html, "\"INNERTUBE_CLIENT_VERSION\":\"", "\"")
            ?: between(html, "\"INNERTUBE_CONTEXT_CLIENT_VERSION\":\"", "\"")
            ?: FALLBACK_VERSION
        return Web(version, visitor, clock())
    }

    fun visitorData(fresh: Boolean = false): String = web(fresh).visitorData

    /** POSTs [body] to `/youtubei/v1/<endpoint>` anonymously, retrying once with fresh page data. */
    fun call(endpoint: String, body: JSONObject): JSONObject {
        var last: Exception? = null
        for (attempt in 0..1) {
            try {
                val w = web(fresh = attempt > 0)
                val payload = JSONObject(body.toString())
                payload.put("context", context(w))
                val headers = mapOf(
                    "User-Agent" to WEB_UA,
                    "Origin" to ORIGIN,
                    "X-Origin" to ORIGIN,
                    "Referer" to ORIGIN,
                    "X-YouTube-Client-Name" to "67",
                    "X-YouTube-Client-Version" to w.version,
                    "X-Goog-Visitor-Id" to w.visitorData,
                    "Cookie" to CONSENT,
                )
                val res = http.postJson("$ORIGIN/youtubei/v1/$endpoint?prettyPrint=false", headers, payload.toString())
                if (!res.ok) throw ApiException("YouTube Music answered HTTP ${res.code}", res.code)
                return JSONObject(res.body)
            } catch (e: ApiException) {
                last = e
            } catch (e: IOException) {
                last = e
            } catch (e: JSONException) {
                last = ApiException("YouTube Music sent something unreadable")
            }
        }
        throw last ?: ApiException("Request failed")
    }

    private fun context(w: Web): JSONObject {
        val tz = TimeZone.getDefault()
        val country = Locale.getDefault().country.ifEmpty { "US" }
        val client = JSONObject()
            .put("clientName", "WEB_REMIX")
            .put("clientVersion", w.version)
            .put("platform", "DESKTOP")
            .put("originalUrl", ORIGIN)
            .put("visitorData", w.visitorData)
            // English, so shelf and subtitle words ("Song", "Album") are the ones the parsers expect.
            .put("hl", "en")
            .put("gl", country)
            .put("timeZone", tz.id)
            .put("utcOffsetMinutes", tz.getOffset(clock()) / 60_000)
        return JSONObject()
            .put("client", client)
            .put("request", JSONObject().put("useSsl", true))
            .put("user", JSONObject().put("lockedSafetyMode", false))
    }

    // ------------------------------------------------------------------ endpoints

    fun home(continuation: String? = null): HomePage {
        return if (continuation == null) {
            Parsers.home(call("browse", JSONObject().put("browseId", "FEmusic_home")), false)
        } else {
            Parsers.home(call("browse", JSONObject().put("continuation", continuation)), true)
        }
    }

    fun search(query: String, filter: SearchFilter): SearchPage {
        val v = call("search", JSONObject().put("query", query).put("params", filter.params))
        return Parsers.searchPage(v, filter)
    }

    fun searchMore(token: String, filter: SearchFilter): SearchPage {
        return Parsers.searchPage(call("search", JSONObject().put("continuation", token)), filter)
    }

    /** An album (`MPREb_…`) or playlist (`PL…`, `VL…`, `OLAK5uy_…`). */
    fun collection(id: String, maxTracks: Int = 500): CollectionPage {
        val browseId = if (id.startsWith("MPRE") || id.startsWith("VL")) id else "VL$id"
        val v = call("browse", JSONObject().put("browseId", browseId))
        var page = Parsers.collection(v, browseId) ?: throw ApiException("YouTube Music returned an empty page")
        val tracks = ArrayList(page.tracks)
        var token = page.continuation
        while (token != null && tracks.size < maxTracks) {
            val (more, next) = Parsers.collectionMore(call("browse", JSONObject().put("continuation", token)))
            if (more.isEmpty()) break
            tracks.addAll(more)
            token = next
        }
        page = page.copy(tracks = tracks, continuation = null)
        return page
    }

    fun artist(id: String): ArtistPage {
        val v = call("browse", JSONObject().put("browseId", id))
        return Parsers.artist(v, id) ?: throw ApiException("YouTube Music returned an empty artist page")
    }

    /** Songs that follow [videoId] in its radio; the first one is [videoId] itself. */
    fun radio(videoId: String, limit: Int = 50): List<Track> {
        val body = JSONObject()
            .put("playlistId", "RDAMVM$videoId")
            .put("params", "wAEB8gECeAE%3D")
            .put("enablePersistentPlaylistPanel", true)
            .put("isAudioOnly", true)
            .put("tunerSettingValue", "AUTOMIX_SETTING_NORMAL")
        return Parsers.radio(call("next", body)).take(limit)
    }

    /** A radio from a playlist id the page gave (an artist's or album's "start radio"). */
    fun radioFromPlaylist(playlistId: String, limit: Int = 50): List<Track> {
        val body = JSONObject()
            .put("playlistId", playlistId)
            .put("params", "wAEB")
            .put("enablePersistentPlaylistPanel", true)
            .put("isAudioOnly", true)
        return Parsers.radio(call("next", body)).take(limit)
    }

    companion object {
        const val ORIGIN = "https://music.youtube.com"
        const val FALLBACK_VERSION = "1.20261006.10.00"
        const val REFRESH_MS = 24L * 3600 * 1000
        // Accepts YouTube's cookie consent so anonymous requests get content, not a consent page.
        const val CONSENT = "SOCS=CAISAiAD"
        const val WEB_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"

        fun between(s: String, start: String, end: String): String? {
            val i = s.indexOf(start)
            if (i < 0) return null
            val from = i + start.length
            val j = s.indexOf(end, from)
            if (j < 0) return null
            return s.substring(from, j).ifEmpty { null }
        }
    }
}
