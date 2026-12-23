// SPDX-License-Identifier: GPL-3.0-only
//
// Links pasted into the app: YouTube Music and YouTube, and songs and albums on Spotify, Apple
// Music, Shazam and TikTok (found on YouTube Music by their title, artists and length).
// Follows ytm-rs (src/link.rs, src/elsewhere.rs) by grapedjuice (now Aeri):
// https://github.com/grapedjuice/ytm-rs  (GPL-3.0).

package io.github.ytmrs.android.core

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URI

/** A song or album on another music service. */
sealed interface ElsewhereItem {
    data class SpotifyTrack(val id: String) : ElsewhereItem
    data class SpotifyAlbum(val id: String) : ElsewhereItem
    /** [country]: the store the link is from, as ids can differ between them. */
    data class AppleSong(val id: String, val country: String) : ElsewhereItem
    data class AppleAlbum(val id: String, val country: String) : ElsewhereItem
    data class Shazam(val id: String) : ElsewhereItem
    data class TikTokVideo(val user: String, val id: String) : ElsewhereItem
    /** A TikTok sound, by the name in its link: its page doesn't say more without a browser. */
    data class TikTokSound(val name: String) : ElsewhereItem
    /** A short link, which only says what it stands for when it's asked. */
    data class Short(val url: String) : ElsewhereItem
}

sealed interface Link {
    /** A song or video, perhaps as one of a playlist's; [startSec]: where it starts. */
    data class Song(val id: String, val list: String?, val startSec: Int?) : Link
    /** An album or artist page, by browse id. */
    data class Page(val kind: CardKind, val id: String) : Link
    data class Playlist(val id: String) : Link
    data class Elsewhere(val item: ElsewhereItem) : Link
    /** A Spotify playlist's id, for the import. */
    data class SpotifyPlaylist(val id: String) : Link
}

object Links {
    /** The first link in [text]. */
    fun parse(text: String): Link? = text.split(Regex("\\s+")).firstNotNullOfOrNull { parseOne(it) }

    private fun isId(s: String) = s.isNotEmpty() && s.all { (it in 'a'..'z') || (it in 'A'..'Z') || (it in '0'..'9') || it == '-' || it == '_' }

    private fun parseOne(word0: String): Link? {
        val word = word0.trim('<', '>', '(', ')', '"', '\'', ',', '.', '!', ';')
        val afterScheme = if (word.contains("://")) {
            val scheme = word.substringBefore("://")
            if (!scheme.equals("https", true) && !scheme.equals("http", true)) return null
            word.substringAfter("://")
        } else word
        val rest = afterScheme.substringBefore('#')
        val address = rest.substringBefore('?')
        val query = if (rest.contains('?')) rest.substringAfter('?') else ""
        val slash = address.indexOf('/')
        if (slash < 0) return null
        val rawHost = address.substring(0, slash).lowercase()
        val host = when {
            rawHost.startsWith("www.") -> rawHost.removePrefix("www.")
            rawHost.startsWith("m.") -> rawHost.removePrefix("m.")
            else -> rawHost
        }
        val path = address.substring(slash + 1)
        parseElsewhere(host, path, query)?.let { return it }

        val parts = path.split('/')
        val first = parts.getOrNull(0).orEmpty()
        val second = parts.getOrNull(1).orEmpty()
        fun param(name: String): String? = query.split('&').firstNotNullOfOrNull { p ->
            if (p.startsWith("$name=")) p.substring(name.length + 1) else null
        }
        val list = param("list")?.takeIf { isId(it) }
        val start = param("t")?.let { seconds(it) }
        val youtube = host == "youtube.com" || host == "music.youtube.com"
        return when {
            host == "youtu.be" -> song(first, list, start)
            youtube && first == "watch" && param("v") != null -> song(param("v")!!, list, start)
            youtube && (first == "watch" || first == "playlist") -> list?.let { playlist(it) }
            youtube && (first == "shorts" || first == "live" || first == "embed") -> song(second, null, start)
            youtube && (first == "browse" || first == "channel") -> page(second)
            else -> null
        }
    }

    private fun page(id: String): Link? = when {
        !isId(id) -> null
        id.startsWith("MPRE") -> Link.Page(CardKind.ALBUM, id)
        id.startsWith("UC") -> Link.Page(CardKind.ARTIST, id)
        id.startsWith("VL") -> Link.Playlist(id.removePrefix("VL"))
        else -> null
    }

    private fun playlist(id: String): Link = Link.Playlist(id.removePrefix("VL"))

    /** A link's start time as YouTube writes it: `90`, `90s`, `1m30s`, `1h2m3s`. */
    fun seconds(t: String): Int? {
        var rest = t
        var total = 0L
        for ((unit, scale) in listOf('h' to 3600L, 'm' to 60L, 's' to 1L)) {
            val i = rest.indexOf(unit)
            if (i >= 0) {
                total += (rest.substring(0, i).toLongOrNull() ?: return null) * scale
                rest = rest.substring(i + 1)
            }
        }
        if (rest.isNotEmpty()) total += rest.toLongOrNull() ?: return null
        return if (total > 0 && total <= Int.MAX_VALUE) total.toInt() else null
    }

    private fun song(id: String, list: String?, start: Int?): Link? {
        // Radios and mixes (other RD lists) and Liked Music are whoever's copied the link.
        val keep = list?.takeIf { l -> listOf("PL", "OLAK5uy_", "RDCLAK5uy_").any { l.startsWith(it) } }
        return if (id.length == 11 && isId(id)) Link.Song(id, keep, start) else null
    }

    // ---------------------------------------------------------------- other services

    private fun digits(s: String) = s.isNotEmpty() && s.length <= 20 && s.all { it in '0'..'9' }
    private fun spotifyId(s: String) = s.length == 22 && s.all { (it in 'a'..'z') || (it in 'A'..'Z') || (it in '0'..'9') }
    private fun shortCode(s: String) = s.length in 4..32 && s.all { (it in 'a'..'z') || (it in 'A'..'Z') || (it in '0'..'9') }
    private fun handle(s: String) = s.length in 1..40 && s.all { (it in 'a'..'z') || (it in 'A'..'Z') || (it in '0'..'9') || it == '_' || it == '.' }

    private fun parseElsewhere(host: String, path: String, query: String): Link? {
        val parts = path.split('/').filter { it.isNotEmpty() }
        fun param(name: String): String? = query.split('&').firstNotNullOfOrNull { p ->
            if (p.startsWith("$name=")) p.substring(name.length + 1) else null
        }
        val item: ElsewhereItem = when (host) {
            "open.spotify.com" -> {
                val p = parts.filter { !it.startsWith("intl-") && it != "embed" }
                when {
                    p.size == 2 && p[0] == "track" && spotifyId(p[1]) -> ElsewhereItem.SpotifyTrack(p[1])
                    p.size == 2 && p[0] == "album" && spotifyId(p[1]) -> ElsewhereItem.SpotifyAlbum(p[1])
                    p.size == 2 && p[0] == "playlist" && spotifyId(p[1]) -> return Link.SpotifyPlaylist(p[1])
                    else -> return null
                }
            }
            "spotify.link" -> if (parts.size == 1 && shortCode(parts[0])) ElsewhereItem.Short("https://spotify.link/${parts[0]}") else return null
            "music.apple.com", "geo.music.apple.com" -> {
                val hasCountry = parts.isNotEmpty() && parts[0].length == 2 && parts[0].all { it.isLetter() }
                val country = if (hasCountry) parts[0].lowercase() else "us"
                val rest = if (hasCountry) parts.drop(1) else parts
                val id = rest.lastOrNull()?.takeIf { digits(it) && rest.size <= 3 } ?: return null
                when (rest.first()) {
                    "song" -> ElsewhereItem.AppleSong(id, country)
                    "album" -> {
                        val song = param("i")?.takeIf { digits(it) }
                        if (song != null) ElsewhereItem.AppleSong(song, country) else ElsewhereItem.AppleAlbum(id, country)
                    }
                    else -> return null
                }
            }
            "shazam.com" -> {
                // Perhaps after a language: /de-de/song/<id>/<name>.
                val first = parts.firstOrNull().orEmpty()
                val rest = if (parts.isNotEmpty() && first != "song" && first != "track" && first.length <= 5 &&
                    first.all { it.isLetter() || it == '-' }) parts.drop(1) else parts
                if (rest.size >= 2 && (rest[0] == "song" || rest[0] == "track") && digits(rest[1])) ElsewhereItem.Shazam(rest[1]) else return null
            }
            "tiktok.com" -> when {
                parts.size == 3 && parts[0].startsWith("@") && handle(parts[0].drop(1)) && parts[1] == "video" && digits(parts[2]) ->
                    ElsewhereItem.TikTokVideo(parts[0].drop(1), parts[2])
                parts.size == 2 && parts[0] == "music" -> ElsewhereItem.TikTokSound(soundName(parts[1]) ?: return null)
                parts.size == 2 && parts[0] == "t" && shortCode(parts[1]) -> ElsewhereItem.Short("https://www.tiktok.com/t/${parts[1]}/")
                else -> return null
            }
            "vm.tiktok.com", "vt.tiktok.com" ->
                if (parts.size == 1 && shortCode(parts[0])) ElsewhereItem.Short("https://$host/${parts[0]}/") else return null
            else -> return null
        }
        return Link.Elsewhere(item)
    }

    /** A TikTok sound's name from its link's `Never-Gonna-Give-You-Up-6705100960446122754`. */
    private fun soundName(slug: String): String? {
        val dash = slug.lastIndexOf('-')
        if (dash < 0 || !digits(slug.substring(dash + 1))) return null
        val raw = slug.substring(0, dash)
        val decoded = try { java.net.URLDecoder.decode(raw, "UTF-8") } catch (e: IllegalArgumentException) { raw }
        val name = decoded.replace('-', ' ').split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        return name.ifEmpty { null }
    }
}

/** What a link to another service was found to stand for. */
sealed interface Found {
    data class Song(val track: SourceTrack) : Found
    data class Album(val title: String, val artist: String) : Found
    /** Only a name to search for. */
    data class Search(val query: String) : Found
    data class Playlist(val spotifyId: String) : Found
    /** A TikTok's own sound, which no service knows as a song. */
    data object NotASong : Found
}

/** Reads other services' public pages for the song or album a link names. */
class ElsewhereReader(private val http: Http) {
    private companion object {
        val HOSTS = setOf("open.spotify.com", "spotify.link", "itunes.apple.com", "amp.shazam.com",
            "www.tiktok.com", "m.tiktok.com", "vm.tiktok.com", "vt.tiktok.com")
        // TikTok answers a browser with the video's details, and a client it doesn't know without.
        const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"
        const val MAX_CHARS = 4 shl 20
    }

    private fun allowed(url: String): Boolean = try {
        val u = URI(url)
        u.scheme == "https" && u.port == -1 && u.userInfo == null && u.host in HOSTS
    } catch (e: Exception) {
        false
    }

    private data class Page(val url: String, val body: String)

    /** The page at [url] (only these services' own addresses), and where it ended up. */
    private fun get(url: String): Page {
        if (!allowed(url)) throw IOException("not a music service's address")
        val res = http.get(url, mapOf("User-Agent" to UA, "Accept-Language" to "en-US,en;q=0.9"), 10_000)
        if (!res.ok) throw ApiException("The page answered HTTP ${res.code}", res.code)
        val at = res.url.ifEmpty { url }
        if (!allowed(at)) throw IOException("redirected away from the music service")
        if (res.body.length > MAX_CHARS) throw IOException("the page is too big")
        return Page(at, res.body)
    }

    fun read(item: ElsewhereItem): Found {
        var page: Page? = null
        val real: ElsewhereItem = if (item is ElsewhereItem.Short) {
            val p = get(item.url)
            page = p
            when (val l = Links.parse(p.url)) {
                is Link.Elsewhere -> if (l.item !is ElsewhereItem.Short) l.item else throw IOException("the short link led nowhere known")
                is Link.SpotifyPlaylist -> return Found.Playlist(l.id)
                else -> throw IOException("the short link led nowhere known")
            }
        } else item
        return when (real) {
            is ElsewhereItem.SpotifyTrack -> Found.Song(spotifySong(real.id))
            is ElsewhereItem.SpotifyAlbum -> {
                val e = spotifyEntity(get("https://open.spotify.com/embed/album/${real.id}").body)
                spotifyAlbum(e) ?: throw IOException("no album in Spotify's page")
            }
            is ElsewhereItem.AppleSong -> apple(appleLookup(real.id, real.country)) ?: throw IOException("Apple has no such song or album")
            is ElsewhereItem.AppleAlbum -> apple(appleLookup(real.id, real.country)) ?: throw IOException("Apple has no such song or album")
            is ElsewhereItem.Shazam -> {
                val v = JSONObject(get("https://amp.shazam.com/discovery/v5/en/US/web/-/track/${real.id}").body)
                // Apple's details have the length, which makes the match surer.
                val adam = v.optString("trackadamid", "").takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }
                val fromApple = adam?.let { try { apple(appleLookup(it, "us")) } catch (e: Exception) { null } }
                if (fromApple is Found.Song) fromApple
                else Found.Song(shazamSong(v) ?: throw IOException("no song in Shazam's answer"))
            }
            is ElsewhereItem.TikTokVideo -> {
                val html = (page ?: get("https://www.tiktok.com/@${real.user}/video/${real.id}")).body
                when (val m = tiktokMusic(html) ?: throw IOException("no sound in TikTok's page")) {
                    is TikTokMusic.Apple -> apple(appleLookup(m.id, "us")) ?: throw IOException("Apple has no such song")
                    is TikTokMusic.Spotify -> Found.Song(spotifySong(m.id))
                    is TikTokMusic.Own -> Found.NotASong
                    is TikTokMusic.Track -> Found.Song(m.track)
                }
            }
            is ElsewhereItem.TikTokSound -> if (isOwnSound(real.name)) Found.NotASong else Found.Search(real.name)
            is ElsewhereItem.Short -> throw IOException("expanded above")
        }
    }

    private fun spotifySong(id: String): SourceTrack {
        val e = spotifyEntity(get("https://open.spotify.com/embed/track/$id").body)
        return spotifyTrack(e) ?: throw IOException("no song in Spotify's page")
    }

    private fun appleLookup(id: String, country: String): JSONObject =
        JSONObject(get("https://itunes.apple.com/lookup?id=$id&country=$country").body)

    private fun spotifyEntity(html: String): JSONObject {
        val json = YtmApi.between(html, "<script id=\"__NEXT_DATA__\" type=\"application/json\">", "</script>")
            ?: throw IOException("Spotify's page has no data")
        return try {
            JSONObject(json).obj("props", "pageProps", "state", "data", "entity") ?: throw IOException("Spotify's page has no entity")
        } catch (e: JSONException) {
            throw IOException("Spotify's page isn't readable")
        }
    }

    internal fun spotifyTrack(e: JSONObject): SourceTrack? {
        val name = (e.str("name") ?: e.str("title"))?.trim() ?: return null
        val artists = e.objs("artists").mapNotNull { it.str("name")?.trim() }.filter { it.isNotEmpty() }
        val duration = if (e.has("duration")) secs(e.optLong("duration")) else null
        return song(name, artists, duration)
    }

    internal fun spotifyAlbum(e: JSONObject): Found? {
        val title = (e.str("name") ?: e.str("title"))?.trim() ?: return null
        val artist = e.str("subtitle")?.trim() ?: return null
        return if (title.isNotEmpty() && artist.isNotEmpty()) Found.Album(title, artist) else null
    }

    /** The song or album in an iTunes Lookup answer. */
    internal fun apple(v: JSONObject): Found? {
        val r = v.objs("results").firstOrNull() ?: return null
        val artist = r.str("artistName")?.trim() ?: return null
        return when (r.str("wrapperType")) {
            "track" -> {
                val d = if (r.has("trackTimeMillis")) secs(r.optLong("trackTimeMillis")) else null
                song(r.str("trackName") ?: return null, listOf(artist), d)?.let { Found.Song(it) }
            }
            "collection" -> {
                val title = r.str("collectionName")?.trim() ?: return null
                if (title.isNotEmpty() && artist.isNotEmpty()) Found.Album(title, artist) else null
            }
            else -> null
        }
    }

    private fun secs(ms: Long): Int = ((ms + 500) / 1000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    internal fun shazamSong(v: JSONObject): SourceTrack? {
        val title = v.str("title") ?: return null
        val subtitle = v.str("subtitle") ?: return null
        return song(title, listOf(subtitle), null)
    }

    internal sealed interface TikTokMusic {
        data class Apple(val id: String) : TikTokMusic
        data class Spotify(val id: String) : TikTokMusic
        data class Track(val track: SourceTrack) : TikTokMusic
        data object Own : TikTokMusic
    }

    /** The sound a TikTok video's page names. */
    internal fun tiktokMusic(html: String): TikTokMusic? {
        val json = YtmApi.between(html, "<script id=\"__UNIVERSAL_DATA_FOR_REHYDRATION__\" type=\"application/json\">", "</script>") ?: return null
        val v = try { JSONObject(json) } catch (e: JSONException) { return null }
        val music = v.obj("__DEFAULT_SCOPE__", "webapp.video-detail", "itemInfo", "itemStruct", "music") ?: return null
        var spotify: String? = null
        for (i in music.objs("tt2dsp", "tt_to_dsp_song_infos")) {
            val id = i.str("SongId") ?: continue
            if (digits(id)) return TikTokMusic.Apple(id)
            if (spotifyId(id) && spotify == null) spotify = id
        }
        spotify?.let { return TikTokMusic.Spotify(it) }
        val title = music.str("title") ?: return null
        if (music.optBoolean("original", false) || isOwnSound(title)) return TikTokMusic.Own
        val duration = if (music.has("duration")) music.optInt("duration") else null
        return song(title, listOf(music.str("authorName") ?: return null), duration)?.let { TikTokMusic.Track(it) }
    }

    private fun digits(s: String) = s.isNotEmpty() && s.length <= 20 && s.all { it in '0'..'9' }
    private fun spotifyId(s: String) = s.length == 22 && s.all { (it in 'a'..'z') || (it in 'A'..'Z') || (it in '0'..'9') }

    internal fun isOwnSound(name: String): Boolean {
        val n = name.trim().lowercase()
        return n.startsWith("original sound") || n.startsWith("son original") || n.startsWith("sonido original")
    }

    private fun song(name: String, artists: List<String>, duration: Int?): SourceTrack? {
        val n = name.trim()
        val a = artists.filter { it.isNotBlank() }
        return if (n.isNotEmpty() && a.isNotEmpty()) SourceTrack(n, a, duration) else null
    }
}

/** What a pasted link opens in the app. */
sealed interface LinkTarget {
    data class PlayTrack(val track: Track) : LinkTarget
    data class OpenCard(val card: Card) : LinkTarget
    data class Search(val query: String) : LinkTarget
    data class ImportSpotify(val id: String) : LinkTarget
}

/** Finds on YouTube Music what a link to another service names. */
class LinkResolver(private val api: YtmApi, private val reader: ElsewhereReader) {

    /** The song or album when one surely is it, else a search for it; null when the link names no song. */
    fun resolve(item: ElsewhereItem): LinkTarget? = when (val found = reader.read(item)) {
        is Found.Song -> {
            val m = Matcher.find({ q -> api.search(q, SearchFilter.SONGS).entries.filterIsInstance<Track>() }, found.track)
            if (m != null && m.sure) LinkTarget.PlayTrack(m.track) else LinkTarget.Search(Matcher.queries(found.track)[0])
        }
        is Found.Album -> {
            val q = "${found.title} ${found.artist}"
            val cards = api.search(q, SearchFilter.ALBUMS).entries.filterIsInstance<Card>()
            val hit = cards.firstOrNull { sameAlbum(it.title, it.subtitle, found.title, found.artist) }
            if (hit != null) LinkTarget.OpenCard(hit) else LinkTarget.Search(q)
        }
        is Found.Search -> LinkTarget.Search(found.query)
        is Found.Playlist -> LinkTarget.ImportSpotify(found.spotifyId)
        is Found.NotASong -> null
    }

    companion object {
        /**
         * An album result with the title, credited to the artist. Another edition, or a credit that
         * only has the artist's name in it ("Rick Astley Tribute Band"), searches instead.
         */
        fun sameAlbum(hitTitle: String, hitSubtitle: String, title: String, artist: String): Boolean {
            val t = Matcher.norm(title)
            val a = Matcher.norm(artist)
            if (t.isEmpty() || a.isEmpty() || Matcher.norm(hitTitle) != t) return false
            // "Album • Rick Astley • 1987": the parts between the dots, one of them the credit as a
            // whole ("Tyler, The Creator & Kali Uchis") or the artist alone in it.
            return hitSubtitle.split('•').any { part -> Matcher.norm(part) == a || credits(part).any { Matcher.norm(it) == a } }
        }

        private fun credits(credit: String): List<String> =
            credit.split(',', '&').flatMap { it.split(" and ") }.flatMap { it.split(" x ") }.map { it.trim() }.filter { it.isNotEmpty() }
    }
}
