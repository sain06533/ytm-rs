package io.github.ytmrs.android.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun runs(vararg parts: Pair<String, String?>): JSONObject {
    val arr = JSONArray()
    for ((text, type) in parts) {
        val run = JSONObject().put("text", text)
        if (type != null) {
            run.put("navigationEndpoint", JSONObject().put("browseEndpoint", JSONObject()
                .put("browseId", "UC_$text")
                .put("browseEndpointContextSupportedConfigs", JSONObject().put("browseEndpointContextMusicConfig",
                    JSONObject().put("pageType", type)))))
        }
        arr.put(run)
    }
    return JSONObject().put("runs", arr)
}

private fun flex(vararg parts: Pair<String, String?>): JSONObject =
    JSONObject().put("musicResponsiveListItemFlexColumnRenderer", JSONObject().put("text", runs(*parts)))

private fun songRow(id: String = "vid123"): JSONObject = JSONObject()
    .put("playlistItemData", JSONObject().put("videoId", id))
    .put("flexColumns", JSONArray()
        .put(flex("Birds of a Feather" to null))
        .put(flex(
            "Billie Eilish" to Parsers.PAGE_ARTIST, " • " to null,
            "Hit Me Hard and Soft" to Parsers.PAGE_ALBUM, " • " to null, "3:30" to null,
        )))
    .put("thumbnail", JSONObject().put("musicThumbnailRenderer", JSONObject().put("thumbnail",
        JSONObject().put("thumbnails", JSONArray()
            .put(JSONObject().put("url", "https://lh3.googleusercontent.com/abc=w60-h60-l90-rj"))))))

class LrcTest {
    @Test fun parsesStampsAndSorts() {
        val lines = Lrc.parse("[ar:Someone]\n[00:12.50] second\n[00:01.5]first\n[01:02.123][00:30.00]twice\n")
        assertEquals(listOf(1500L, 12500L, 30000L, 62123L), lines.map { it.startMs })
        assertEquals("first", lines[0].text)
        assertEquals("twice", lines[3].text)
        assertEquals("twice", lines[2].text)
    }

    @Test fun currentLine() {
        val lines = Lrc.parse("[00:01.00]a\n[00:05.00]b\n[00:09.00]c")
        assertEquals(-1, Lrc.currentIndex(lines, 500))
        assertEquals(0, Lrc.currentIndex(lines, 1000))
        assertEquals(1, Lrc.currentIndex(lines, 8999))
        assertEquals(2, Lrc.currentIndex(lines, 60000))
    }

    @Test fun bareTitleDropsDecorations() {
        assertEquals("Song", LrcLib.bareTitle("Song (feat. X) - Remastered 2011"))
        assertEquals("Song", LrcLib.bareTitle("Song [Live]"))
    }

    @Test fun picksSyncedWithinThreeSeconds() {
        val hits = JSONArray()
            .put(JSONObject().put("duration", 210.0).put("plainLyrics", "plain only"))
            .put(JSONObject().put("duration", 211.0).put("syncedLyrics", "[00:01.00]hello").put("plainLyrics", "hello"))
            .put(JSONObject().put("duration", 300.0).put("syncedLyrics", "[00:01.00]wrong song"))
            .put(JSONObject().put("duration", 210.0).put("instrumental", true).put("syncedLyrics", "[00:01.00]x"))
        val l = LrcLib.pick(hits, 210)
        assertNotNull(l)
        assertTrue(l!!.synced)
        assertEquals("hello", l.lines[0].text)
        assertNull(LrcLib.pick(hits, 100))
    }
}

class ParsersTest {
    @Test fun songRowFields() {
        val t = Parsers.trackRow(songRow())!!
        assertEquals("vid123", t.videoId)
        assertEquals("Birds of a Feather", t.title)
        assertEquals(listOf("Billie Eilish"), t.artists)
        assertEquals("Hit Me Hard and Soft", t.album)
        assertEquals(210, t.durationSec)
        assertEquals("https://lh3.googleusercontent.com/abc=w544-h544-l90-rj", t.thumb)
    }

    @Test fun unlinkedArtistsAndGreyedRows() {
        val row = JSONObject()
            .put("playlistItemData", JSONObject().put("videoId", "x"))
            .put("flexColumns", JSONArray().put(flex("T" to null))
                .put(flex("Song" to null, " • " to null, "A" to null, " & " to null, "B" to null, " • " to null, "1.2M plays" to null)))
        val t = Parsers.trackRow(row)!!
        assertEquals(listOf("A", "B"), t.artists)
        row.put("musicItemRendererDisplayPolicy", "MUSIC_ITEM_RENDERER_DISPLAY_POLICY_GREY_OUT")
        assertNull(Parsers.trackRow(row))
    }

    @Test fun searchSongsWithContinuation() {
        val v = JSONObject("""{"contents":{"tabbedSearchResultsRenderer":{"tabs":[{"tabRenderer":{"content":{
            "sectionListRenderer":{"contents":[{"musicShelfRenderer":{"contents":[],"continuations":[
            {"nextContinuationData":{"continuation":"TOK"}}]}}]}}}}]}}}""")
        v.getJSONObject("contents").getJSONObject("tabbedSearchResultsRenderer").getJSONArray("tabs").getJSONObject(0)
            .getJSONObject("tabRenderer").getJSONObject("content").getJSONObject("sectionListRenderer")
            .getJSONArray("contents").getJSONObject(0).getJSONObject("musicShelfRenderer").getJSONArray("contents")
            .put(JSONObject().put("musicResponsiveListItemRenderer", songRow("a")))
            .put(JSONObject().put("musicResponsiveListItemRenderer", songRow("b")))
        val page = Parsers.searchPage(v, SearchFilter.SONGS)
        assertEquals(listOf("a", "b"), page.entries.map { (it as Track).videoId })
        assertEquals("TOK", page.continuation)
    }

    @Test fun albumSearchRowIsACard() {
        val row = JSONObject()
            .put("navigationEndpoint", JSONObject().put("browseEndpoint", JSONObject().put("browseId", "MPREb_abc")))
            .put("flexColumns", JSONArray().put(flex("Some Album" to null)).put(flex("Album" to null, " • " to null, "X" to null)))
        val c = Parsers.rowCard(row)!!
        assertEquals(CardKind.ALBUM, c.kind)
        assertEquals("MPREb_abc", c.browseId)
        assertEquals("Album • X", c.subtitle)
    }

    @Test fun homeShelvesTurnSongTilesIntoTracks() {
        val song = JSONObject().put("musicTwoRowItemRenderer", JSONObject()
            .put("title", runs("Tile Song" to null))
            .put("subtitle", runs("Song • Artist X • 3M plays" to null))
            .put("navigationEndpoint", JSONObject().put("watchEndpoint", JSONObject().put("videoId", "v1"))))
        val album = JSONObject().put("musicTwoRowItemRenderer", JSONObject()
            .put("title", runs("An Album" to null))
            .put("subtitle", runs("Album • Artist Y" to null))
            .put("navigationEndpoint", JSONObject().put("browseEndpoint", JSONObject().put("browseId", "MPREb_1"))))
        val artist = JSONObject().put("musicTwoRowItemRenderer", JSONObject()
            .put("title", runs("Some Artist" to null))
            .put("navigationEndpoint", JSONObject().put("browseEndpoint", JSONObject().put("browseId", "UCabc"))))
        val shelf0 = JSONObject().put("musicCarouselShelfRenderer", JSONObject()
            .put("header", JSONObject().put("musicCarouselShelfBasicHeaderRenderer",
                JSONObject().put("title", runs("Listen again" to null))))
            .put("contents", JSONArray().put(song).put(album).put(artist)))
        val sectionList = JSONObject()
            .put("contents", JSONArray().put(shelf0))
            .put("continuations", JSONArray().put(JSONObject().put("nextContinuationData",
                JSONObject().put("continuation", "NEXT"))))
        val tab = JSONObject().put("tabRenderer", JSONObject().put("content",
            JSONObject().put("sectionListRenderer", sectionList)))
        val v = JSONObject().put("contents", JSONObject().put("singleColumnBrowseResultsRenderer",
            JSONObject().put("tabs", JSONArray().put(tab))))
        val page = Parsers.home(v, false)
        assertEquals("NEXT", page.continuation)
        val shelf = page.shelves.single()
        assertEquals("Listen again", shelf.title)
        val track = shelf.entries[0] as Track
        assertEquals("v1", track.videoId)
        assertEquals(listOf("Artist X"), track.artists)
        assertEquals(CardKind.ALBUM, (shelf.entries[1] as Card).kind)
        assertEquals(CardKind.ARTIST, (shelf.entries[2] as Card).kind)
    }

    @Test fun albumPageFillsWhatTheHeaderSays() {
        val header = JSONObject().put("musicResponsiveHeaderRenderer", JSONObject()
            .put("title", runs("Hit Me Hard and Soft" to null))
            .put("subtitle", runs("Album" to null, " • " to null, "2024" to null))
            .put("straplineTextOne", runs("Billie Eilish" to null)))
        // An album row has no artist and no thumbnail of its own.
        val row = JSONObject().put("playlistItemData", JSONObject().put("videoId", "t1"))
            .put("flexColumns", JSONArray().put(flex("Skinny" to null)))
        val headerTab = JSONObject().put("tabRenderer", JSONObject().put("content", JSONObject()
            .put("sectionListRenderer", JSONObject().put("contents", JSONArray().put(header)))))
        val shelf = JSONObject().put("musicShelfRenderer", JSONObject().put("contents",
            JSONArray().put(JSONObject().put("musicResponsiveListItemRenderer", row))))
        val two = JSONObject()
            .put("tabs", JSONArray().put(headerTab))
            .put("secondaryContents", JSONObject().put("sectionListRenderer",
                JSONObject().put("contents", JSONArray().put(shelf))))
        val v = JSONObject().put("contents", JSONObject().put("twoColumnBrowseResultsRenderer", two))
            .put("microformat", JSONObject().put("microformatDataRenderer",
                JSONObject().put("urlCanonical", "https://music.youtube.com/playlist?list=OLAK5uy_abc")))
        val page = Parsers.collection(v, "MPREb_x")!!
        assertTrue(page.isAlbum)
        assertEquals("Album • Billie Eilish • 2024", page.subtitle)
        val t = page.tracks.single()
        assertEquals(listOf("Billie Eilish"), t.artists)
        assertEquals("Hit Me Hard and Soft", t.album)
        assertEquals("OLAK5uy_abc", page.playlistId)
    }

    @Test fun radioPanel() {
        fun item(id: String) = JSONObject().put("playlistPanelVideoRenderer", JSONObject()
            .put("videoId", id)
            .put("title", runs("Song $id" to null))
            .put("longBylineText", runs("Artist" to Parsers.PAGE_ARTIST, " • " to null, "Album" to Parsers.PAGE_ALBUM))
            .put("lengthText", runs("2:05" to null)))
        val panel = JSONObject().put("contents", JSONArray().put(item("a")).put(item("b")))
        val queue = JSONObject().put("musicQueueRenderer", JSONObject().put("content",
            JSONObject().put("playlistPanelRenderer", panel)))
        val tab = JSONObject().put("tabRenderer", JSONObject().put("content", queue))
        val tabbed = JSONObject().put("watchNextTabbedResultsRenderer",
            JSONObject().put("tabs", JSONArray().put(tab)))
        val v = JSONObject().put("contents", JSONObject().put("singleColumnMusicWatchNextResultsRenderer",
            JSONObject().put("tabbedRenderer", tabbed)))
        val tracks = Parsers.radio(v)
        assertEquals(listOf("a", "b"), tracks.map { it.videoId })
        assertEquals(125, tracks[0].durationSec)
        assertEquals("Album", tracks[0].album)
    }
}

private class FakeHttp(val onGet: (String) -> HttpResult, val onPost: (String, String) -> HttpResult) : Http {
    val posts = ArrayList<String>()
    override fun get(url: String, headers: Map<String, String>, timeoutMs: Long) = onGet(url)
    override fun postJson(url: String, headers: Map<String, String>, body: String, timeoutMs: Long): HttpResult {
        posts.add(url)
        return onPost(url, body)
    }
}

class StreamsTest {
    // Test vectors from ytm-rs's own tests (src/innertube.rs).
    private val dub = "Cg8KBWFjb250EgZkdWJiZWQKCgoEbGFuZxICYXI"
    private val original = "ChEKBWFjb250EghvcmlnaW5hbAoNCgRsYW5nEgVlbi1VUw"

    @Test fun originalTrackDetection() {
        assertTrue(StreamResolver.isOriginal(original))
        assertTrue(!StreamResolver.isOriginal(dub))
        assertTrue(!StreamResolver.isOriginal("not base64!"))
    }

    private fun fmt(itag: Int, xtags: String?, id: String, default: Boolean): JSONObject {
        val f = JSONObject().put("itag", itag).put("url", "https://a/$itag/$id")
            .put("audioTrack", JSONObject().put("id", id).put("audioIsDefault", default))
        if (xtags != null) f.put("xtags", xtags)
        return f
    }

    @Test fun dubbedVideosPlayTheirOriginal() {
        val dubbed = listOf(fmt(140, dub, "ar.3", false), fmt(140, original, "en-US.4", true),
            fmt(251, dub, "ar.3", true), fmt(251, original, "en-US.4", false))
        assertEquals("https://a/140/en-US.4", StreamResolver.audioFormat(dubbed, 140)!!.getString("url"))
        assertEquals("https://a/251/en-US.4", StreamResolver.audioFormat(dubbed, 251)!!.getString("url"))
        val untagged = listOf(fmt(140, null, "ar.3", false), fmt(140, null, "en.4", true))
        assertEquals("https://a/140/en.4", StreamResolver.audioFormat(untagged, 140)!!.getString("url"))
        assertNull(StreamResolver.audioFormat(untagged, 251))
    }

    @Test fun prefersOpusThenAac() {
        val resp = JSONObject().put("streamingData", JSONObject().put("adaptiveFormats", JSONArray()
            .put(JSONObject().put("itag", 139).put("url", "https://a/139"))
            .put(JSONObject().put("itag", 251).put("url", "https://a/251"))))
        assertEquals("https://a/251", StreamResolver.pickAudioUrl(resp))
        assertEquals("https://a/139", StreamResolver.pickAudioUrl(resp, aacOnly = true))
    }

    @Test fun hlsRenditions() {
        val master = "#EXTM3U\n" +
            "#EXT-X-MEDIA:URI=\"https://m/itag/233/index.m3u8\",TYPE=AUDIO,GROUP-ID=\"233\",NAME=\"Default\"\n" +
            "#EXT-X-MEDIA:URI=\"https://m/itag/234/index.m3u8\",TYPE=AUDIO,GROUP-ID=\"234\",NAME=\"Default\",DEFAULT=YES\n"
        assertEquals("https://m/itag/234/index.m3u8", StreamResolver.hlsAudioPlaylist(master, "234", null))
        assertNull(StreamResolver.hlsAudioPlaylist(master, "140", null))
        val dubs = "#EXTM3U\n" +
            "#EXT-X-MEDIA:URI=\"https://m/234/ar\",TYPE=AUDIO,GROUP-ID=\"234\",YT-EXT-AUDIO-CONTENT-ID=\"ar.3\",DEFAULT=NO\n" +
            "#EXT-X-MEDIA:URI=\"https://m/234/en\",TYPE=AUDIO,GROUP-ID=\"234\",YT-EXT-AUDIO-CONTENT-ID=\"en-US.4\",DEFAULT=NO\n"
        assertEquals("https://m/234/en", StreamResolver.hlsAudioPlaylist(dubs, "234", "en-US.4"))
        assertEquals("https://m/234/ar", StreamResolver.hlsAudioPlaylist(dubs, "234", null))
    }

    @Test fun resolverCachesAndFallsBackToIosProducer() {
        val page = "ytcfg.set({\"INNERTUBE_CLIENT_VERSION\":\"1.2.3\",\"VISITOR_DATA\":\"VISIT%3D\"});" + "x".repeat(10)
        val http = FakeHttp(
            onGet = { HttpResult(200, page, emptyMap()) },
            onPost = { _, body ->
                if (body.contains("VISIONOS")) {
                    HttpResult(200, """{"playabilityStatus":{"status":"UNPLAYABLE","reason":"Made for kids"}}""", emptyMap())
                } else {
                    HttpResult(200, """{"playabilityStatus":{"status":"OK"},"streamingData":{"adaptiveFormats":[
                        {"itag":140,"url":"https://rr.googlevideo.com/p?expire=4102444800&x=1"}]}}""", emptyMap())
                }
            },
        )
        val api = YtmApi(http)
        val resolver = StreamResolver(http, api)
        val r = resolver.resolve("abc", StreamResolver.Mode.PROGRESSIVE)
        assertEquals("https://rr.googlevideo.com/p?expire=4102444800&x=1", r.url)
        assertTrue(r.userAgent.startsWith("com.google.ios.youtubeproducer"))
        assertEquals(4102444800L * 1000 - 300_000, r.expiresAt)
        val before = http.posts.size
        resolver.resolve("abc", StreamResolver.Mode.PROGRESSIVE)
        assertEquals(before, http.posts.size)
    }

    @Test fun refusalsSurface() {
        val http = FakeHttp(
            onGet = { HttpResult(200, "\"VISITOR_DATA\":\"V\"", emptyMap()) },
            onPost = { _, _ -> HttpResult(200, """{"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"Sign in"}}""", emptyMap()) },
        )
        val resolver = StreamResolver(http, YtmApi(http))
        try {
            resolver.resolve("abc", StreamResolver.Mode.PROGRESSIVE)
            throw AssertionError("expected a refusal")
        } catch (e: PlaybackRefused) {
            assertEquals("LOGIN_REQUIRED", e.status)
        }
    }
}

class ApiTest {
    @Test fun scrapesVersionAndVisitorThenCalls() {
        val sent = ArrayList<String>()
        val http = FakeHttp(
            onGet = { HttpResult(200, "{\"INNERTUBE_CLIENT_VERSION\":\"9.9\",\"VISITOR_DATA\":\"VD\"}", mapOf("set-cookie" to listOf("__Secure-YEC=COOKIEVISITOR; Path=/"))) },
            onPost = { _, body -> sent.add(body); HttpResult(200, "{\"ok\":true}", emptyMap()) },
        )
        val api = YtmApi(http)
        assertEquals("COOKIEVISITOR", api.visitorData())
        api.call("browse", JSONObject().put("browseId", "FEmusic_home"))
        val body = JSONObject(sent.single())
        assertEquals("WEB_REMIX", body.getJSONObject("context").getJSONObject("client").getString("clientName"))
        assertEquals("9.9", body.getJSONObject("context").getJSONObject("client").getString("clientVersion"))
        assertEquals("FEmusic_home", body.getString("browseId"))
    }

    @Test fun retriesOnceThenFails() {
        val http = FakeHttp(
            onGet = { HttpResult(200, "\"VISITOR_DATA\":\"V\"", emptyMap()) },
            onPost = { _, _ -> HttpResult(403, "", emptyMap()) },
        )
        val api = YtmApi(http)
        try {
            api.call("browse", JSONObject())
            throw AssertionError("expected failure")
        } catch (e: ApiException) {
            assertEquals(403, e.code)
        }
        assertEquals(2, http.posts.size)
    }
}
