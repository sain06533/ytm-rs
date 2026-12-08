package io.github.ytmrs.android.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Test

private class RecHttp(
    val onGet: (String) -> HttpResult = { HttpResult(200, "\"VISITOR_DATA\":\"V\"", emptyMap()) },
    val onPost: (String, String) -> HttpResult = { _, _ -> HttpResult(200, "{}", emptyMap()) },
    val onBytes: (String, Map<String, String>) -> HttpBytes = { _, _ -> throw IOException("no bytes") },
) : Http {
    val postUrls = ArrayList<String>()
    val postBodies = ArrayList<String>()
    var lastPostHeaders: Map<String, String> = emptyMap()
    override fun get(url: String, headers: Map<String, String>, timeoutMs: Long) = onGet(url)
    override fun postJson(url: String, headers: Map<String, String>, body: String, timeoutMs: Long): HttpResult {
        postUrls.add(url); postBodies.add(body); lastPostHeaders = headers
        return onPost(url, body)
    }
    override fun getBytes(url: String, headers: Map<String, String>, timeoutMs: Long) = onBytes(url, headers)
}

class SessionTest {
    @Test fun sha1MatchesTheKnownVector() {
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", Session.sha1("abc"))
    }

    @Test fun signsLikeTheBrowser() {
        val s = Session("SID=a; SAPISID=secret; __Secure-3PAPISID=three", 1, "PAGE")
        val auth = s.authorization("https://music.youtube.com", 1700000000)
        val expected1 = "SAPISIDHASH 1700000000_" + Session.sha1("1700000000 secret https://music.youtube.com")
        val expected3 = "SAPISID3PHASH 1700000000_" + Session.sha1("1700000000 three https://music.youtube.com")
        assertEquals("$expected1 $expected3", auth)
        val h = s.signedHeaders("https://music.youtube.com", 1700000000)
        assertEquals("1", h["X-Goog-AuthUser"])
        assertEquals("PAGE", h["X-Goog-PageId"])
        assertEquals(s.cookie, h["Cookie"])
    }

    @Test fun noSapisidIsAnError() {
        try {
            Session("SID=a").authorization("https://music.youtube.com", 1)
            throw AssertionError("expected an error")
        } catch (e: ApiException) {
            assertEquals(401, e.code)
        }
    }

    @Test fun cookieRotationFollowsTheRules() {
        val s = Session("SID=a; __Secure-1PSIDTS=old; SAPISID=k")
        val next = s.updated(listOf(
            "__Secure-1PSIDTS=new; Domain=.youtube.com; Path=/; Secure; HttpOnly",
            "SIDCC=c; Domain=.youtube.com; Expires=Wed, 21 Oct 2099 07:28:00 GMT; Path=/",
            "SAPISID=; Domain=.youtube.com; Max-Age=0",
            "NARROW=x; Domain=www.youtube.com",
            "OLD=y; Domain=.youtube.com; Expires=Thu, 01 Jan 1970 00:00:00 GMT",
        ), 2026)
        assertEquals("SID=a; __Secure-1PSIDTS=new; SAPISID=k; SIDCC=c", next!!.cookie)
        assertNull(next.updated(listOf("SIDCC=c; Domain=.youtube.com"), 2026))
    }

    @Test fun readsTheSessionFromThePage() {
        val html = "x \"USER_SESSION_ID\":\"1\" \"datasyncId\":\"123||456\" \"SESSION_INDEX\":\"2\" \"VISITOR_DATA\":\"VD\""
        val s = Session.fromPage("c=1", html)!!
        assertEquals("123", s.pageId)
        assertEquals(2, s.sessionIndex)
        assertEquals("VD", s.visitorData)
        assertNull(Session.fromPage("c=1", html.replace("456", "")).let { it?.pageId })
        assertNull(Session.fromPage("c=1", "signed out page"))
        val again = Session.fromJson(s.toJson())!!
        assertEquals(s.cookie, again.cookie)
        assertEquals("123", again.pageId)
    }
}

class SignedApiTest {
    private fun signedApi(http: RecHttp): YtmApi {
        val api = YtmApi(http)
        api.session = Session("SID=a; SAPISID=k; __Secure-1PSIDTS=old", 0)
        return api
    }

    @Test fun signedCallsCarryTheAccountAndKeepRotatedCookies() {
        val http = RecHttp(onPost = { _, _ ->
            HttpResult(200, "{}", mapOf("set-cookie" to listOf("__Secure-1PSIDTS=new; Domain=.youtube.com; Path=/")))
        })
        val api = signedApi(http)
        var saved: Session? = null
        api.onSessionChanged = { saved = it }
        api.call("browse", JSONObject().put("browseId", "FEmusic_home"), Auth.OPTIONAL)
        assertTrue(http.lastPostHeaders["Authorization"]!!.startsWith("SAPISIDHASH "))
        assertTrue(http.lastPostHeaders["Cookie"]!!.contains("__Secure-1PSIDTS=old"))
        assertTrue(saved!!.cookie.contains("__Secure-1PSIDTS=new"))
        assertTrue(api.session!!.cookie.contains("__Secure-1PSIDTS=new"))
    }

    @Test fun anonymousCallsStayAnonymous() {
        val http = RecHttp()
        val api = signedApi(http)
        api.call("search", JSONObject().put("query", "x"))
        assertNull(http.lastPostHeaders["Authorization"])
        assertEquals("SOCS=CAISAiAD", http.lastPostHeaders["Cookie"])
    }

    @Test fun requiredNeedsASession() {
        val api = YtmApi(RecHttp())
        try {
            api.call("browse", JSONObject(), Auth.REQUIRED)
            throw AssertionError("expected an error")
        } catch (e: ApiException) {
            assertEquals(401, e.code)
        }
    }

    @Test fun anExpiredSessionSignsOut() {
        val http = RecHttp(onPost = { _, _ -> HttpResult(401, "", emptyMap()) })
        val api = signedApi(http)
        var out = false
        api.onSignedOut = { out = true }
        try {
            api.call("browse", JSONObject(), Auth.REQUIRED)
            throw AssertionError("expected an error")
        } catch (e: ApiException) {
            assertEquals(401, e.code)
        }
        assertTrue(out)
        assertNull(api.session)
        assertEquals(1, http.postUrls.size) // a 401 isn't retried
    }

    @Test fun likesAndPlaylistWrites() {
        val http = RecHttp(onPost = { url, _ ->
            if (url.contains("playlist/create")) HttpResult(200, """{"status":"STATUS_SUCCEEDED","playlistId":"PLnew"}""", emptyMap())
            else HttpResult(200, """{"status":"STATUS_SUCCEEDED"}""", emptyMap())
        })
        val api = signedApi(http)
        api.setLike("vid", true)
        assertTrue(http.postUrls.last().contains("like/like?"))
        assertEquals("vid", JSONObject(http.postBodies.last()).getJSONObject("target").getString("videoId"))
        api.setLike("vid", false)
        assertTrue(http.postUrls.last().contains("like/removelike"))

        val ids = (1..450).map { "v$it" }
        assertEquals("PLnew", api.createPlaylist("  Road trip ", ids))
        // 450 songs: created with 200, then two more batches of 200 and 50.
        val create = JSONObject(http.postBodies.first { it.contains("\"title\"") })
        assertEquals("Road trip", create.getString("title"))
        assertEquals(200, create.getJSONArray("videoIds").length())
        val edits = http.postUrls.indices.filter { http.postUrls[it].contains("edit_playlist") }
        assertEquals(2, edits.size)
        assertEquals(50, JSONObject(http.postBodies[edits[1]]).getJSONArray("actions").length())
        assertEquals("PLnew", JSONObject(http.postBodies[edits[0]]).getString("playlistId"))
        api.savePlaylist("VLPLabc", true)
        assertEquals("PLabc", JSONObject(http.postBodies.last()).getJSONObject("target").getString("playlistId"))
    }

    @Test fun refusedWritesAreErrors() {
        val http = RecHttp(onPost = { _, _ -> HttpResult(200, """{"status":"STATUS_FAILED"}""", emptyMap()) })
        val api = signedApi(http)
        try {
            api.setLike("vid", true)
            throw AssertionError("expected an error")
        } catch (e: ApiException) {
            assertTrue(e.message!!.contains("refused"))
        }
    }

    @Test fun libraryGridsParse() {
        val grid = JSONObject("""{"continuationContents":{"sectionListContinuation":{"contents":[{"gridRenderer":{"items":[
          {"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"New playlist"}]},"navigationEndpoint":{"createPlaylistEndpoint":{}}}},
          {"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Road trip"}]},"subtitle":{"runs":[{"text":"Playlist • 12 songs"}]},
            "navigationEndpoint":{"browseEndpoint":{"browseId":"VLPLroad"}}}},
          {"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Your Likes"}]},"navigationEndpoint":{"browseEndpoint":{"browseId":"VLLM"}}}}
        ],"continuations":[{"nextContinuationData":{"continuation":"GRIDTOK"}}]}}]}}}""")
        val sections = grid.objs("continuationContents", "sectionListContinuation", "contents")
        val cards = Parsers.gridCards(sections)
        assertEquals(listOf("Road trip", "Your Likes"), cards.map { it.title })
        assertEquals(CardKind.PLAYLIST, cards[0].kind)
        assertEquals("VLPLroad", cards[0].browseId)
        assertEquals("GRIDTOK", Parsers.gridNext(sections))
    }

    @Test fun libraryArtistRowsUseThePlainChannelId() {
        val row = JSONObject("""{"navigationEndpoint":{"browseEndpoint":{"browseId":"MPLAUCabc123","browseEndpointContextSupportedConfigs":
          {"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_LIBRARY_ARTIST"}}}},
          "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Some Artist"}]}}},
          {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"3 songs"}]}}}]}""")
        val c = Parsers.rowCard(row)!!
        assertEquals(CardKind.ARTIST, c.kind)
        assertEquals("UCabc123", c.browseId)
    }
}

private fun hit(title: String, artists: String, secs: Int? = null, id: String = title) =
    Track(id, title, listOf(artists), null, secs)

private fun src(name: String, vararg artists: String, secs: Int? = null) = SourceTrack(name, artists.toList(), secs)

private fun pick(t: SourceTrack, vararg hits: Track) = Matcher.best(hits.toList(), t)!!

// Test vectors from ytm-rs's own tests (src/transfer/mod.rs).
class MatcherTest {
    @Test fun ranking() {
        assertEquals("One Dance", pick(src("One Dance", "Drake", "Wizkid", "Kyla"),
            hit("Passionfruit", "Drake"), hit("One Dance", "Drake, Wizkid & Kyla")).track.videoId)
        assertEquals("No Lie", pick(src("No Lie", "Sean Paul", "Dua Lipa"),
            hit("No Lie (Relax Edit)", "Release"), hit("No Lie", "Sean Paul & Dua Lipa")).track.videoId)
        assertEquals("Numb", pick(src("Numb", "Linkin Park"),
            hit("Numb", "Linkin Park"), hit("Numb", "Linkin Park", id = "second")).track.videoId)
        val chimp = src("Chimp", "Juice WRLD")
        assertTrue(!pick(chimp, hit("Lucid Dreams", "Juice WRLD")).sure)
        assertTrue(pick(chimp, hit("Chimp", "Juice WRLD")).sure)
        assertTrue(pick(src("Shinunoga E-Wa", "Fujii Kaze"), hit("死ぬのがいいわ - Shinunoga E-Wa", "Fujii Kaze")).sure)
        assertTrue(pick(src("Silk & Cologne (EI8HT & Offset) - Spider-Verse Remix", "EI8HT", "Offset"),
            hit("Silk and Cologne (Spider-Verse Remix)", "EI8HT & Offset")).sure)
    }

    @Test fun rankingWithLengths() {
        val respect = src("Respect", "Aretha Franklin", secs = 147)
        assertEquals("mono", pick(respect,
            hit("Respect", "Aretha Franklin", 275, "long"),
            hit("Respect", "Smooth Jazz All Stars", 180, "cover"),
            hit("Respect (Mono)", "Aretha Franklin", 146, "mono")).track.videoId)
        assertTrue(!pick(respect, hit("Respect", "Aretha Franklin", 275, "long")).sure)
        val mas = src("Mas Que Nada", "Sergio Mendes & Brasil '66", secs = 159)
        assertEquals("real", pick(mas,
            hit("Mas Que Nada", "Styline, Raul Mendes", 275, "styline"),
            hit("Mais Que Nada", "Sergio Mendes & Brasil '66", 159, "real")).track.videoId)
        assertTrue(pick(src("Loneliness", "RŮDE"), hit("Loneliness", "Rude.")).sure)
        assertTrue(pick(src("夜空のイヤリング", "Junko Yagami", secs = 238), hit("夜空のイヤリング", "八神純子", 239, "a")).sure)
        assertTrue(!pick(src("Come To Me", "ITSA THEIS", secs = 250), hit("Come To Me", "itsnottheis", 251, "a")).sure)
        assertEquals("ado", pick(src("Fleeting Lullaby", "Ado", secs = 173),
            hit("Fleeting Lullaby (from \"One Piece Film: Red\")", "AmaLee", 173, "cover"),
            hit("ウタカタララバイ - Fleeting Lullaby", "Ado", 174, "ado")).track.videoId)
        assertEquals("remix", pick(src("You're My Angel - Hypnose Remix Edit", "Styles & Breeze", "Hypnose", secs = 170),
            hit("You're My Angel", "Styles & Breeze", 315, "orig"),
            hit("You're My Angel (Hypnose Remix Edit)", "Styles & Breeze", 171, "remix")).track.videoId)
        val friends = pick(src("Friends Die", "F1guss", secs = 205),
            hit("Burn", "F1guss", 218, "same artist"), hit("Stolen", "ABress", 205, "same length"))
        assertEquals("same artist", friends.track.videoId)
        assertTrue(!friends.sure)
    }

    @Test fun bracketedTitlesAndGroups() {
        assertEquals("sittinonthedockofthebay", Matcher.baseTitle("(Sittin' On) the Dock of the Bay"))
        assertEquals("loveislikeaheatwave", Matcher.baseTitle("(Love Is Like A) Heat Wave (Mono) - 2005 Remaster"))
        assertEquals("respect", Matcher.baseTitle("Respect (Mono)"))
        assertTrue(pick(src("(I Left My Heart) In San Francisco", "Tony Bennett"), hit("I Left My Heart in San Francisco", "Tony Bennett")).sure)
        assertTrue(pick(src("Who's Lovin' You", "The Jackson 5"), hit("Who's Lovin' You", "Jackson 5")).sure)
        assertTrue(pick(src("The Tracks Of My Tears", "Smokey Robinson & The Miracles"), hit("The Tracks of My Tears", "The Miracles")).sure)
        assertTrue(pick(src("A Natural Woman", "Aretha Franklin"), hit("A Natural Woman", "Aretha Frankiln")).sure)
        assertTrue(!pick(src("Black Magic Woman", "Santana"), hit("Black Magic Woman", "Madeaux")).sure)
        assertTrue(!pick(src("Found a Way", "Drake Bell"), hit("Found a Way", "Drake")).sure)
    }

    @Test fun nearTitlesAndQueries() {
        assertTrue(Matcher.similar("masquenada", "maisquenada"))
        assertTrue(!Matcher.similar("loveme", "loveyou"))
        assertTrue(!Matcher.similar("numb", "numa"))
        assertEquals("GO The Kid LAROI", Matcher.queries(src("GO (feat. Juice WRLD)", "The Kid LAROI", "Juice WRLD"))[0])
        assertEquals(listOf("Numb Linkin Park"), Matcher.queries(src("Numb", "Linkin Park")))
        assertEquals("Wonderwall", Matcher.plainTitle("Wonderwall - Remastered"))
        assertEquals("(What's the Story) Morning Glory?", Matcher.plainTitle("(What's the Story) Morning Glory?"))
    }

    @Test fun findStopsAtTheFirstSureQuery() {
        val asked = ArrayList<String>()
        val t = src("Numb (Live)", "Linkin Park")
        val m = Matcher.find({ q -> asked.add(q); listOf(hit("Numb (Live)", "Linkin Park")) }, t)!!
        assertTrue(m.sure)
        assertEquals(1, asked.size)
        val none = Matcher.find({ emptyList() }, t)
        assertNull(none)
    }
}

class ImporterTest {
    @Test fun exportifyCsv() {
        val csv = "\uFEFF\"Track URI\",\"Track Name\",\"Album Name\",\"Artist Name(s)\",\"Duration (ms)\"\r\n" +
            "\"spotify:track:1\",\"Hello, World\",\"A\",\"Ann;Bob\",\"215000\"\r\n" +
            "\"spotify:track:2\",\"She said \"\"hi\"\"\",\"B\",\"Cy\",\"90500\"\r\n" +
            ",,,,\r\n" +
            "\"spotify:track:3\",\"\",\"C\",\"Dee\",\"1000\"\r\n"
        val l = Importer.fromCsv(csv, "My list")!!
        assertEquals("My list", l.name)
        assertEquals(2, l.tracks.size)
        assertEquals(SourceTrack("Hello, World", listOf("Ann", "Bob"), 215), l.tracks[0])
        assertEquals("She said \"hi\"", l.tracks[1].name)
        assertEquals(90, l.tracks[1].durationSec)
        assertEquals(1, l.skipped)
    }

    @Test fun simpleCsvWithTimes() {
        val l = Importer.fromCsv("Title,Artist,Time\nSong A,Band,3:05\nSong B,Other,\n")!!
        assertEquals(185, l.tracks[0].durationSec)
        assertNull(l.tracks[1].durationSec)
        assertNull(Importer.fromCsv("foo,bar\n1,2\n"))
    }

    @Test fun pastedLines() {
        val l = Importer.fromLines("1. Daft Punk - One More Time\n2) Drake & Wizkid – One Dance\n\nJust A Title\n - Bulleted Song")
        assertEquals(4, l.tracks.size)
        assertEquals(SourceTrack("One More Time", listOf("Daft Punk")), l.tracks[0])
        assertEquals(listOf("Drake", "Wizkid"), l.tracks[1].artists)
        assertEquals(SourceTrack("Just A Title", emptyList()), l.tracks[2])
        assertEquals(SourceTrack("Bulleted Song", emptyList()), l.tracks[3])
        val swapped = Importer.fromLines("One More Time - Daft Punk", artistFirst = false)
        assertEquals("Daft Punk", swapped.tracks[0].artists[0])
    }

    @Test fun spotifyLinksAndEmbed() {
        assertEquals("37i9dQZF1DXcBWIGoYBM5M", Importer.spotifyPlaylistId("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=abc"))
        assertEquals("37i9dQZF1DXcBWIGoYBM5M", Importer.spotifyPlaylistId("https://open.spotify.com/intl-de/playlist/37i9dQZF1DXcBWIGoYBM5M"))
        assertEquals("37i9dQZF1DXcBWIGoYBM5M", Importer.spotifyPlaylistId("spotify:playlist:37i9dQZF1DXcBWIGoYBM5M"))
        assertNull(Importer.spotifyPlaylistId("https://example.com/playlist/xyz"))
        val html = """<html><script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"state":{"data":{"entity":
          {"name":"Chill","trackList":[{"title":"Song One","subtitle":"Ann,${'\u00a0'}Bob","duration":201000},{"title":"","subtitle":"x"}]}}}}}}</script></html>"""
        val l = Importer.fromSpotifyEmbed(html)!!
        assertEquals("Chill", l.name)
        assertEquals(SourceTrack("Song One", listOf("Ann", "Bob"), 201), l.tracks.single())
        assertEquals(1, l.skipped)
        assertNull(l.note)
        assertNull(Importer.fromSpotifyEmbed("<html>nothing</html>"))
    }
}

class DownloadsTest {
    @Test fun names() {
        assertEquals("AC_DC - Back In Black.m4a", DownloadNames.fileName(Track("v", "Back In Black", listOf("AC/DC")), "m4a"))
        assertEquals("What_ Is This_.webm", DownloadNames.fileName(Track("v", "What? Is This:", emptyList()), "webm"))
        assertEquals("untitled", DownloadNames.sanitize(" ... "))
        assertEquals(120, DownloadNames.sanitize("x".repeat(300)).length)
        val taken = setOf("a.m4a", "a (2).m4a")
        assertEquals("a (3).m4a", DownloadNames.unique("a.m4a") { it in taken })
        assertEquals("b.m4a", DownloadNames.unique("b.m4a") { it in taken })
    }

    private fun server(data: ByteArray, honourRange: Boolean = true) = RecHttp(onBytes = { _, headers ->
        val range = headers["Range"]!!.removePrefix("bytes=").split("-")
        val from = range[0].toInt()
        if (!honourRange) HttpBytes(200, data, emptyMap())
        else if (from >= data.size) HttpBytes(416, ByteArray(0), emptyMap())
        else {
            val to = minOf(range[1].toInt(), data.size - 1)
            HttpBytes(206, data.copyOfRange(from, to + 1), mapOf("content-range" to listOf("bytes $from-$to/${data.size}")))
        }
    })

    @Test fun fetchesInRangedPieces() {
        val data = ByteArray(10_000) { (it % 251).toByte() }
        val out = ByteArrayOutputStream()
        val progress = ArrayList<Long>()
        val n = ChunkedDownload(server(data)).run("https://x", "ua", out, chunkSize = 4096, onProgress = { d, _ -> progress.add(d) })
        assertEquals(10_000L, n)
        assertTrue(out.toByteArray().contentEquals(data))
        assertEquals(listOf(4096L, 8192L, 10000L), progress)
    }

    @Test fun anExactMultipleEndsOnTheLastPiece() {
        val data = ByteArray(8192) { 7 }
        val out = ByteArrayOutputStream()
        assertEquals(8192L, ChunkedDownload(server(data)).run("https://x", "ua", out, chunkSize = 4096))
    }

    @Test fun aServerThatIgnoresRangesStillWorks() {
        val data = ByteArray(5000) { 3 }
        val out = ByteArrayOutputStream()
        assertEquals(5000L, ChunkedDownload(server(data, honourRange = false)).run("https://x", "ua", out, chunkSize = 4096))
        assertEquals(5000, out.size())
    }

    @Test fun refusalsAndCancellation() {
        val refuse = RecHttp(onBytes = { _, _ -> HttpBytes(403, ByteArray(0), emptyMap()) })
        try {
            ChunkedDownload(refuse).run("https://x", "ua", ByteArrayOutputStream())
            throw AssertionError("expected an error")
        } catch (e: ApiException) {
            assertEquals(403, e.code)
        }
        try {
            ChunkedDownload(server(ByteArray(10))).run("https://x", "ua", ByteArrayOutputStream(), isCancelled = { true })
            throw AssertionError("expected a cancellation")
        } catch (e: java.util.concurrent.CancellationException) {
            // expected
        }
    }

    @Test fun downloadStreamPrefersAacThenOpus() {
        val page = "\"VISITOR_DATA\":\"V\""
        val ok = """{"playabilityStatus":{"status":"OK"},"streamingData":{"adaptiveFormats":[
            {"itag":251,"url":"https://a/251"},{"itag":140,"url":"https://a/140"}]}}"""
        val http = RecHttp(onGet = { HttpResult(200, page, emptyMap()) }, onPost = { _, _ -> HttpResult(200, ok, emptyMap()) })
        val resolver = StreamResolver(http, YtmApi(http))
        val aac = resolver.resolveDownload("abc")
        assertEquals("m4a", aac.ext)
        assertEquals("https://a/140", aac.url)
        val opus = resolver.resolveDownload("abc", preferOpus = true)
        assertEquals("webm", opus.ext)
        assertNotNull(opus.url)
    }
}
