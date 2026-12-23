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

/** Whether a request carries the signed-in account: never, when there is one, or it must. */
enum class Auth { ANON, OPTIONAL, REQUIRED }

class YtmApi(
    private val http: Http,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    class Web(val version: String, val visitorData: String, val at: Long)

    @Volatile private var web: Web? = null
    private val lock = Any()

    /** The signed-in account, or null. Set it after sign-in; the API keeps its cookies fresh. */
    @Volatile var session: Session? = null

    /** Called with the session whenever YouTube rotated its cookies (so they can be saved). */
    var onSessionChanged: ((Session) -> Unit)? = null

    /** Called when YouTube says the session is no longer valid. */
    var onSignedOut: (() -> Unit)? = null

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
            ?: throw shortPage(html, res.url.contains("consent."))
        val version = between(html, "\"INNERTUBE_CLIENT_VERSION\":\"", "\"")
            ?: between(html, "\"INNERTUBE_CONTEXT_CLIENT_VERSION\":\"", "\"")
            ?: FALLBACK_VERSION
        return Web(version, visitor, clock())
    }

    fun visitorData(fresh: Boolean = false): String = web(fresh).visitorData

    /** Why music.youtube.com sent a page without a visitor ID: Google's bot check, a consent page, nothing, or the region. */
    private fun shortPage(html: String, consent: Boolean): ApiException {
        val lower = html.lowercase()
        return when {
            listOf("google.com/sorry", "unusual traffic", "recaptcha").any { lower.contains(it) } ->
                ApiException("Google is asking this connection for a bot check. Try again later, or from another network.")
            consent -> ApiException("music.youtube.com asked to accept its cookies first. Try again.")
            html.isBlank() -> ApiException("music.youtube.com sent an empty page. Try again.")
            else -> ApiException("YouTube Music isn't available from this connection's country.")
        }
    }

    /** POSTs [body] to `/youtubei/v1/<endpoint>`, retrying once with fresh page data. */
    fun call(endpoint: String, body: JSONObject, auth: Auth = Auth.ANON): JSONObject {
        var last: Exception? = null
        for (attempt in 0..1) {
            try {
                val w = web(fresh = attempt > 0)
                val s = if (auth == Auth.ANON) null else session
                if (auth == Auth.REQUIRED && s == null) throw ApiException("Sign in to use this", 401)
                val payload = JSONObject(body.toString())
                payload.put("context", context(w, s?.visitorData ?: w.visitorData))
                val headers = LinkedHashMap<String, String>()
                headers["User-Agent"] = if (s != null) SIGNED_UA else WEB_UA
                headers["Origin"] = ORIGIN
                headers["Referer"] = ORIGIN
                headers["X-YouTube-Client-Name"] = "67"
                headers["X-YouTube-Client-Version"] = w.version
                headers["X-Goog-Visitor-Id"] = s?.visitorData ?: w.visitorData
                if (s != null) headers.putAll(s.signedHeaders(ORIGIN, clock() / 1000)) else {
                    headers["X-Origin"] = ORIGIN
                    headers["Cookie"] = CONSENT
                }
                val res = http.postJson("$ORIGIN/youtubei/v1/$endpoint?prettyPrint=false", headers, payload.toString())
                if (s != null) keepCookies(s, res.headers["set-cookie"].orEmpty())
                if (res.code == 401 && s != null) signedOut()
                if (!res.ok) throw ApiException("YouTube Music answered HTTP ${res.code}", res.code)
                val json = JSONObject(res.body)
                if (s != null && Parsers.loggedOut(json)) signedOut()
                return json
            } catch (e: ApiException) {
                if (e.code == 401) throw e
                last = e
            } catch (e: IOException) {
                last = e
            } catch (e: JSONException) {
                last = ApiException("YouTube Music sent something unreadable")
            }
        }
        throw last ?: ApiException("Request failed")
    }

    private fun signedOut(): Nothing {
        session = null
        onSignedOut?.invoke()
        throw ApiException("Your YouTube sign-in has expired. Sign in again.", 401)
    }

    private fun year(): Int =
        java.util.Calendar.getInstance().apply { timeInMillis = clock() }.get(java.util.Calendar.YEAR)

    private fun keepCookies(s: Session, setCookies: List<String>) {
        val next = s.updated(setCookies, year()) ?: return
        if (session === s) {
            session = next
            onSessionChanged?.invoke(next)
        }
    }

    // ----------------------------------------------------------------- sign-in

    /** Checks [cookie] against youtube.com and returns the session it belongs to. */
    fun verifySession(cookie: String): Session {
        val res = http.get(
            "https://www.youtube.com/results?search_query=",
            mapOf("User-Agent" to SIGNED_UA, "Cookie" to cookie, "Accept-Language" to "en-US,en;q=0.9"),
            20_000,
        )
        if (!res.ok) throw ApiException("youtube.com answered HTTP ${res.code}", res.code)
        var s = Session.fromPage(cookie, res.body) ?: throw ApiException("Not signed in to YouTube", 401)
        // Google may have replaced cookies in this very answer; keep them on a brand-new sign-in too.
        s = s.updated(res.headers["set-cookie"].orEmpty(), year()) ?: s
        if (!s.hasAuthCookie) {
            throw ApiException("Those cookies have no SAPISID. Copy the whole Cookie header of a signed-in music.youtube.com request.", 401)
        }
        return s
    }

    /** Asks Google to rotate the session's short-lived cookies, as a browser tab does. */
    fun rotateCookies() {
        val s = session ?: return
        val headers = mapOf(
            "User-Agent" to SIGNED_UA,
            "Origin" to "https://accounts.youtube.com",
            "Cookie" to s.cookie,
        )
        val res = http.postJson("https://accounts.youtube.com/RotateCookies", headers, "[000,\"-0000000000000000000\"]", 15_000)
        if (res.code == 401) signedOut()
        if (res.ok) keepCookies(s, res.headers["set-cookie"].orEmpty())
    }

    private fun context(w: Web, visitor: String): JSONObject {
        val tz = TimeZone.getDefault()
        val country = Locale.getDefault().country.ifEmpty { "US" }
        val client = JSONObject()
            .put("clientName", "WEB_REMIX")
            .put("clientVersion", w.version)
            .put("platform", "DESKTOP")
            .put("originalUrl", ORIGIN)
            .put("visitorData", visitor)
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
            Parsers.home(call("browse", JSONObject().put("browseId", "FEmusic_home"), Auth.OPTIONAL), false)
        } else {
            Parsers.home(call("browse", JSONObject().put("continuation", continuation), Auth.OPTIONAL), true)
        }
    }

    fun search(query: String, filter: SearchFilter): SearchPage {
        val v = call("search", JSONObject().put("query", query).put("params", filter.params))
        return Parsers.searchPage(v, filter)
    }

    /** What to offer while the person types: past searches and completions. */
    fun suggestions(input: String): List<String> {
        if (input.isBlank()) return emptyList()
        return Parsers.suggestions(call("music/get_search_suggestions", JSONObject().put("input", input), Auth.OPTIONAL))
    }

    fun searchMore(token: String, filter: SearchFilter): SearchPage {
        return Parsers.searchPage(call("search", JSONObject().put("continuation", token)), filter)
    }

    /** An album (`MPREb_…`) or playlist (`PL…`, `VL…`, `OLAK5uy_…`). */
    fun collection(id: String, maxTracks: Int = 500): CollectionPage {
        val browseId = if (id.startsWith("MPRE") || id.startsWith("VL")) id else "VL$id"
        val v = call("browse", JSONObject().put("browseId", browseId), Auth.OPTIONAL)
        var page = Parsers.collection(v, browseId) ?: throw ApiException("YouTube Music returned an empty page")
        val tracks = ArrayList(page.tracks)
        var token = page.continuation
        while (token != null && tracks.size < maxTracks) {
            val (more, next) = Parsers.collectionMore(call("browse", JSONObject().put("continuation", token), Auth.OPTIONAL))
            if (more.isEmpty()) break
            tracks.addAll(more)
            token = next
        }
        page = page.copy(tracks = tracks, continuation = null)
        return page
    }

    fun artist(id: String): ArtistPage {
        val v = call("browse", JSONObject().put("browseId", id), Auth.OPTIONAL)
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
        return Parsers.radio(call("next", body, Auth.OPTIONAL)).take(limit)
    }

    /** A radio from a playlist id the page gave (an artist's or album's "start radio"). */
    fun radioFromPlaylist(playlistId: String, limit: Int = 50): List<Track> {
        val body = JSONObject()
            .put("playlistId", playlistId)
            .put("params", "wAEB")
            .put("enablePersistentPlaylistPanel", true)
            .put("isAudioOnly", true)
        return Parsers.radio(call("next", body, Auth.OPTIONAL)).take(limit)
    }

    // ------------------------------------------------------------------ library

    private val SAVED_PLAYLISTS = "4qmFsgIrEhdGRW11c2ljX2xpa2VkX3BsYXlsaXN0cxoQZ2dNR0tnUUlBQkFCb0FZQg%3D%3D"
    private val SAVED_ALBUMS = "4qmFsgIrEhdGRW11c2ljX2xpa2VkX2FsYnVtcxoQZ2dNR0tnUUlBQkFCb0FZQg%3D%3D"

    private fun savedGrid(token0: String, maxPages: Int = 30): List<Card> {
        val out = ArrayList<Card>()
        val first = call("browse", JSONObject().put("continuation", token0), Auth.REQUIRED)
        val sections = first.objs("continuationContents", "sectionListContinuation", "contents")
        out.addAll(Parsers.gridCards(sections))
        var token = Parsers.gridNext(sections)
        var pages = 0
        while (token != null && pages++ < maxPages) {
            val (cards, next) = Parsers.gridContinuation(call("browse", JSONObject().put("continuation", token), Auth.REQUIRED))
            if (cards.isEmpty()) break
            out.addAll(cards)
            token = next
        }
        return out
    }

    /** Playlists saved to or created in the library ("Liked Music" included). */
    fun libraryPlaylists(): List<Card> = savedGrid(SAVED_PLAYLISTS)

    fun libraryAlbums(): List<Card> = savedGrid(SAVED_ALBUMS)

    fun libraryArtists(): List<Card> {
        val v = call("browse", JSONObject().put("browseId", "FEmusic_library_corpus_artists"), Auth.REQUIRED)
        var (cards, token) = Parsers.libraryArtistCards(v)
        val out = ArrayList(cards)
        var pages = 0
        while (token != null && pages++ < 30) {
            val more = call("browse", JSONObject().put("continuation", token), Auth.REQUIRED)
            val (rows, next) = Parsers.searchRows(more)
            val got = rows.mapNotNull { it.obj("musicResponsiveListItemRenderer")?.let { r -> Parsers.rowCard(r) } }
            if (got.isEmpty()) break
            out.addAll(got)
            token = next
        }
        return out
    }

    /** Every liked song (up to [max]). */
    fun likedSongs(max: Int = 5000): List<Track> {
        val v = call("browse", JSONObject().put("browseId", "FEmusic_liked_videos"), Auth.REQUIRED)
        val (first, firstToken) = Parsers.libraryTracks(v)
        val out = ArrayList(first)
        var token = firstToken
        while (token != null && out.size < max) {
            val (more, next) = Parsers.collectionMore(call("browse", JSONObject().put("continuation", token), Auth.REQUIRED))
            if (more.isEmpty()) break
            out.addAll(more)
            token = next
        }
        return out
    }

    // ------------------------------------------------------------------- writes

    private fun write(endpoint: String, body: JSONObject): JSONObject {
        val v = call(endpoint, body, Auth.REQUIRED)
        val status = v.optString("status", "")
        if (status.isNotEmpty() && !status.contains("SUCCEEDED")) {
            throw ApiException("YouTube Music refused the change ($status)")
        }
        return v
    }

    fun setLike(videoId: String, like: Boolean) {
        write(if (like) "like/like" else "like/removelike", JSONObject().put("target", JSONObject().put("videoId", videoId)))
    }

    /** Saves a playlist or album to the library, or removes it. */
    fun savePlaylist(playlistId: String, save: Boolean) {
        write(
            if (save) "like/like" else "like/removelike",
            JSONObject().put("target", JSONObject().put("playlistId", playlistId.removePrefix("VL"))),
        )
    }

    fun createPlaylist(title: String, videoIds: List<String> = emptyList()): String {
        val body = JSONObject()
            .put("title", title.trim().ifEmpty { "New playlist" })
            .put("description", "")
            .put("privacyStatus", "PRIVATE")
        if (videoIds.isNotEmpty()) body.put("videoIds", org.json.JSONArray(videoIds.take(ADD_BATCH)))
        val v = write("playlist/create", body)
        val id = v.optString("playlistId", "")
        if (id.isEmpty()) throw ApiException("YouTube Music didn't say which playlist it made")
        val rest = videoIds.drop(ADD_BATCH)
        if (rest.isNotEmpty()) addToPlaylist(id, rest)
        return id
    }

    fun addToPlaylist(playlistId: String, videoIds: List<String>) {
        for (chunk in videoIds.chunked(ADD_BATCH)) {
            val actions = org.json.JSONArray()
            for (id in chunk) {
                actions.put(JSONObject().put("action", "ACTION_ADD_VIDEO").put("addedVideoId", id))
            }
            write("browse/edit_playlist", JSONObject().put("playlistId", playlistId.removePrefix("VL")).put("actions", actions))
        }
    }

    fun deletePlaylist(playlistId: String) {
        write("playlist/delete", JSONObject().put("playlistId", playlistId.removePrefix("VL")))
    }

    companion object {
        const val ORIGIN = "https://music.youtube.com"
        const val FALLBACK_VERSION = "1.20261006.10.00"
        const val REFRESH_MS = 24L * 3600 * 1000
        const val ADD_BATCH = 200
        // Signed-in requests look like Chrome on Windows, the browser the cookies came from.
        const val SIGNED_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/146.0.0.0 Safari/537.36"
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
