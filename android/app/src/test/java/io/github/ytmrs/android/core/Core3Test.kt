package io.github.ytmrs.android.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class Fake3(
    val onGet: (String) -> HttpResult = { HttpResult(404, "", emptyMap()) },
    val onForm: (String, Map<String, String>) -> HttpResult = { _, _ -> HttpResult(404, "", emptyMap()) },
    val onPost: (String, String) -> HttpResult = { _, _ -> HttpResult(200, "{}", emptyMap()) },
) : Http {
    val gets = ArrayList<String>()
    val forms = ArrayList<Map<String, String>>()
    override fun get(url: String, headers: Map<String, String>, timeoutMs: Long): HttpResult { gets.add(url); return onGet(url) }
    override fun postJson(url: String, headers: Map<String, String>, body: String, timeoutMs: Long) = onPost(url, body)
    override fun postForm(url: String, headers: Map<String, String>, form: Map<String, String>, timeoutMs: Long): HttpResult {
        forms.add(form); return onForm(url, form)
    }
}

class CookiesTest {
    // Test vectors from ytm-rs's own tests (src/ui/account.rs).
    @Test fun headerPrefixAndWhitespace() {
        assertEquals("SAPISID=abc; SID=xyz", Cookies.normalizeHeader("  SAPISID=abc; SID=xyz  "))
        assertEquals("SAPISID=abc; SID=xyz", Cookies.normalizeHeader("Cookie: SAPISID=abc; SID=xyz"))
        assertEquals("SAPISID=abc", Cookies.normalizeHeader("cookie:  SAPISID=abc "))
        assertEquals("SAPISID=abc; SID=xyz", Cookies.normalizeHeader("\"Cookie: SAPISID=abc; SID=xyz\""))
    }

    @Test fun headersPastedOverSeveralLines() {
        assertEquals("SAPISID=abc; SID=def", Cookies.normalizeHeader("SAPISID=abc\nSID=def"))
        assertEquals("SAPISID=abc; SID=def", Cookies.normalizeHeader("SAPISID=abc SID=def"))
        assertEquals("SAPISID=abcd; SID=def; X=1", Cookies.normalizeHeader("SAPISID=ab cd;  SID=def ; X=1"))
        assertEquals("SAPISID=abc; SID=def; __Secure-1PAPISID=ghi", Cookies.normalizeHeader("SAPISID=abc;\r\nSID=def;\n__Secure-1PAPISID=ghi"))
        assertEquals("SAPISID=abc; SID=def", Cookies.normalizeHeader("Cookie:\n  SAPISID=abc\n\n  SID=def\n"))
        assertEquals("SAPISID=abcd; SID=def", Cookies.normalizeHeader("SAPISID=ab\ncd; SID=def"))
        assertEquals("SAPISID=abc; SID=def", Cookies.normalizeHeader("SAPISID=abc\n; SID=def"))
    }
}

class SignInTest {
    // From ytm-rs's tests (src/webmusic.rs): a session needs a SAPISID with a value.
    @Test fun aSessionNeedsAFirstPartySapisid() {
        assertTrue(Session("SID=x; SAPISID=abc").hasAuthCookie)
        assertTrue(Session("__Secure-1PAPISID=abc").hasAuthCookie)
        assertTrue(!Session("SID=x; SAPISID=").hasAuthCookie)
        assertTrue(!Session("SAPISID= ; __Secure-1PAPISID=").hasAuthCookie)
        assertTrue(!Session("__Secure-3PAPISID=abc").hasAuthCookie)
    }

    private val page = "\"USER_SESSION_ID\":\"1\" \"datasyncId\":\"12||\" \"SESSION_INDEX\":\"0\" \"VISITOR_DATA\":\"VD\""

    @Test fun verifyingKeepsCookiesGoogleRotatedInTheAnswer() {
        val http = Fake3(onGet = { HttpResult(200, page, mapOf("set-cookie" to listOf("__Secure-1PSIDTS=new; Domain=.youtube.com; Path=/"))) })
        val s = YtmApi(http).verifySession("SAPISID=k; __Secure-1PSIDTS=old")
        assertTrue(s.cookie.contains("__Secure-1PSIDTS=new"))
        assertEquals("VD", s.visitorData)
    }

    @Test fun cookiesWithoutSapisidAreRefused() {
        val http = Fake3(onGet = { HttpResult(200, page, emptyMap()) })
        try {
            YtmApi(http).verifySession("SID=x")
            throw AssertionError("expected an error")
        } catch (e: ApiException) {
            assertTrue(e.message!!.contains("SAPISID"))
        }
        val signedOut = Fake3(onGet = { HttpResult(200, "a page", emptyMap()) })
        try {
            YtmApi(signedOut).verifySession("SAPISID=x")
            throw AssertionError("expected an error")
        } catch (e: ApiException) {
            assertEquals(401, e.code)
        }
    }

    @Test fun shortPagesAreToldApart() {
        fun why(html: String): String {
            val api = YtmApi(Fake3(onGet = { HttpResult(200, html, emptyMap()) }))
            try { api.web(); return "no error" } catch (e: ApiException) { return e.message!! }
        }
        assertTrue(why("<form action=\"https://www.google.com/sorry/index\">").contains("bot check"))
        assertTrue(why("Our systems have detected Unusual Traffic").contains("bot check"))
        assertTrue(why("  ").contains("empty page"))
        assertTrue(why("<html>YouTube Music isn't available in your country</html>").contains("country"))
    }
}

class LinksTest {
    private fun p(s: String) = Links.parse(s)

    @Test fun youtubeSongsAndVideos() {
        val song = Link.Song("lYBUbBu4W08", null, null)
        for (u in listOf(
            "https://music.youtube.com/watch?v=lYBUbBu4W08",
            "https://music.youtube.com/watch?si=abc&v=lYBUbBu4W08&feature=share#x",
            "http://www.youtube.com/watch?v=lYBUbBu4W08&t=",
            "HTTPS://M.YouTube.com/watch?v=lYBUbBu4W08",
            "youtu.be/lYBUbBu4W08?si=abc",
            "https://www.youtube.com/shorts/lYBUbBu4W08",
            "https://youtube.com/live/lYBUbBu4W08?feature=share",
            "  <https://youtu.be/lYBUbBu4W08>\n",
            "listen to this: https://youtu.be/lYBUbBu4W08, it's good",
        )) assertEquals(song, p(u))
        assertEquals(Link.Song("lYBUbBu4W08", "PLabc123", null), p("https://music.youtube.com/watch?v=lYBUbBu4W08&list=PLabc123"))
        // A radio's list belongs to whoever copied the link.
        assertEquals(song, p("https://music.youtube.com/watch?v=lYBUbBu4W08&list=RDAMVMlYBUbBu4W08"))
        assertEquals(Link.Song("lYBUbBu4W08", null, 90), p("https://youtu.be/lYBUbBu4W08?t=1m30s"))
        assertEquals(Link.Song("lYBUbBu4W08", null, 3723), p("https://youtu.be/lYBUbBu4W08?t=1h2m3s"))
        assertEquals(Link.Song("lYBUbBu4W08", null, 42), p("https://youtu.be/lYBUbBu4W08?t=42"))
    }

    @Test fun pagesAndPlaylists() {
        assertEquals(Link.Playlist("PLabc"), p("https://music.youtube.com/playlist?list=PLabc"))
        assertEquals(Link.Playlist("PLabc"), p("https://www.youtube.com/watch?list=PLabc"))
        assertEquals(Link.Page(CardKind.ALBUM, "MPREb_abc"), p("https://music.youtube.com/browse/MPREb_abc"))
        assertEquals(Link.Page(CardKind.ARTIST, "UCabc123"), p("https://music.youtube.com/channel/UCabc123"))
        assertEquals(Link.Playlist("PLxyz"), p("https://music.youtube.com/browse/VLPLxyz"))
    }

    @Test fun notLinks() {
        assertNull(p("hello world"))
        assertNull(p("https://example.com/watch?v=lYBUbBu4W08"))
        assertNull(p("ftp://youtu.be/lYBUbBu4W08"))
        assertNull(p("https://youtu.be/short"))
    }

    private fun item(u: String) = (p(u) as? Link.Elsewhere)?.item

    // Cases from ytm-rs's own tests (src/elsewhere.rs).
    @Test fun otherServices() {
        val track = ElsewhereItem.SpotifyTrack("4PTG3Z6ehGkBFwjybzWkR8")
        for (u in listOf(
            "https://open.spotify.com/track/4PTG3Z6ehGkBFwjybzWkR8",
            "https://open.spotify.com/track/4PTG3Z6ehGkBFwjybzWkR8?si=1a2b3c4d5e6f",
            "https://open.spotify.com/intl-de/track/4PTG3Z6ehGkBFwjybzWkR8?si=x&context=y",
            "http://open.spotify.com/embed/track/4PTG3Z6ehGkBFwjybzWkR8",
            "open.spotify.com/track/4PTG3Z6ehGkBFwjybzWkR8",
            "listen: <https://open.spotify.com/track/4PTG3Z6ehGkBFwjybzWkR8>!",
        )) assertEquals(track, item(u))
        assertEquals(ElsewhereItem.SpotifyAlbum("6eUW0wxWtzkFdaEFsTJto6"), item("https://open.spotify.com/album/6eUW0wxWtzkFdaEFsTJto6?si=abc"))
        assertEquals(Link.SpotifyPlaylist("37i9dQZF1DXcBWIGoYBM5M"), p("https://open.spotify.com/intl-fr/playlist/37i9dQZF1DXcBWIGoYBM5M"))
        assertEquals(ElsewhereItem.Short("https://spotify.link/ZcVGq9dB2Mb"), item("https://spotify.link/ZcVGq9dB2Mb"))

        assertEquals(ElsewhereItem.AppleSong("1559523359", "us"), item("https://music.apple.com/us/album/never-gonna-give-you-up/1559523357?i=1559523359"))
        assertEquals(ElsewhereItem.AppleSong("1559523359", "de"), item("https://music.apple.com/DE/album/never-gonna-give-you-up/1559523357?l=en&i=1559523359"))
        assertEquals(ElsewhereItem.AppleSong("1559523359", "gb"), item("https://music.apple.com/gb/song/never-gonna-give-you-up/1559523359"))
        assertEquals(ElsewhereItem.AppleSong("1559523359", "us"), item("https://geo.music.apple.com/album/never-gonna-give-you-up/1559523357?i=1559523359&app=music"))
        assertEquals(ElsewhereItem.AppleAlbum("1559523357", "us"), item("https://music.apple.com/us/album/3-originals/1559523357"))

        assertEquals(ElsewhereItem.Shazam("40333609"), item("https://www.shazam.com/track/40333609/never-gonna-give-you-up"))
        assertEquals(ElsewhereItem.Shazam("40333609"), item("https://www.shazam.com/de-de/song/40333609/never-gonna-give-you-up"))

        assertEquals(ElsewhereItem.TikTokVideo("rickastley", "7123456789012345678"), item("https://www.tiktok.com/@rickastley/video/7123456789012345678"))
        assertEquals(ElsewhereItem.TikTokSound("Never Gonna Give You Up"), item("https://www.tiktok.com/music/Never-Gonna-Give-You-Up-6705100960446122754"))
        assertEquals(ElsewhereItem.Short("https://vm.tiktok.com/ZMabcdef/"), item("https://vm.tiktok.com/ZMabcdef/"))
        assertNull(item("https://open.spotify.com/artist/4PTG3Z6ehGkBFwjybzWkR8"))
    }

    private fun spotifyPage(entity: String) =
        """<html><script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"state":{"data":{"entity":$entity}}}}}</script></html>"""

    @Test fun readsSpotifyAppleAndShazam() {
        val http = Fake3(onGet = { url ->
            when {
                url.contains("embed/track/") -> HttpResult(200, spotifyPage("""{"name":"Never Gonna Give You Up","artists":[{"name":"Rick Astley"}],"duration":213573}"""), emptyMap(), url)
                url.contains("embed/album/") -> HttpResult(200, spotifyPage("""{"name":"Whenever You Need Somebody","subtitle":"Rick Astley"}"""), emptyMap(), url)
                url.contains("itunes.apple.com/lookup?id=1559523359") -> HttpResult(200, """{"results":[{"wrapperType":"track","artistName":"Rick Astley","trackName":"Never Gonna Give You Up","trackTimeMillis":213573}]}""", emptyMap(), url)
                url.contains("itunes.apple.com/lookup?id=1559523357") -> HttpResult(200, """{"results":[{"wrapperType":"collection","artistName":"Rick Astley","collectionName":"3 Originals"}]}""", emptyMap(), url)
                url.contains("shazam.com") -> HttpResult(200, """{"title":"Never Gonna Give You Up","subtitle":"Rick Astley"}""", emptyMap(), url)
                else -> HttpResult(404, "", emptyMap(), url)
            }
        })
        val r = ElsewhereReader(http)
        assertEquals(Found.Song(SourceTrack("Never Gonna Give You Up", listOf("Rick Astley"), 214)), r.read(ElsewhereItem.SpotifyTrack("4PTG3Z6ehGkBFwjybzWkR8")))
        assertEquals(Found.Album("Whenever You Need Somebody", "Rick Astley"), r.read(ElsewhereItem.SpotifyAlbum("6eUW0wxWtzkFdaEFsTJto6")))
        assertEquals(Found.Song(SourceTrack("Never Gonna Give You Up", listOf("Rick Astley"), 214)), r.read(ElsewhereItem.AppleSong("1559523359", "us")))
        assertEquals(Found.Album("3 Originals", "Rick Astley"), r.read(ElsewhereItem.AppleAlbum("1559523357", "us")))
        assertEquals(Found.Song(SourceTrack("Never Gonna Give You Up", listOf("Rick Astley"), null)), r.read(ElsewhereItem.Shazam("40333609")))
        assertEquals(Found.Search("Never Gonna Give You Up"), r.read(ElsewhereItem.TikTokSound("Never Gonna Give You Up")))
        assertEquals(Found.NotASong, r.read(ElsewhereItem.TikTokSound("original sound - someone")))
    }

    @Test fun shortLinksFollowToTheRealOne() {
        val http = Fake3(onGet = { url ->
            if (url.startsWith("https://spotify.link/")) HttpResult(200, "", emptyMap(), "https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=x")
            else HttpResult(404, "", emptyMap(), url)
        })
        assertEquals(Found.Playlist("37i9dQZF1DXcBWIGoYBM5M"), ElsewhereReader(http).read(ElsewhereItem.Short("https://spotify.link/ZcVGq9dB2Mb")))
    }

    @Test fun onlyTheServicesOwnAddressesAreAsked() {
        val http = Fake3(onGet = { url -> HttpResult(200, "", emptyMap(), "https://evil.example/x") })
        try {
            ElsewhereReader(http).read(ElsewhereItem.Short("https://spotify.link/ZcVGq9dB2Mb"))
            throw AssertionError("expected a refusal")
        } catch (e: java.io.IOException) {
            assertTrue(e.message!!.contains("redirected"))
        }
        assertTrue(http.gets.size == 1)
    }

    @Test fun readsATikTokSound() {
        val data = """{"__DEFAULT_SCOPE__":{"webapp.video-detail":{"itemInfo":{"itemStruct":{"music":{"title":"Never Gonna Give You Up","authorName":"Rick Astley","duration":213,"original":false}}}}}}"""
        val html = """<script id="__UNIVERSAL_DATA_FOR_REHYDRATION__" type="application/json">$data</script>"""
        val m = ElsewhereReader(Fake3()).tiktokMusic(html)
        assertEquals(ElsewhereReader.TikTokMusic.Track(SourceTrack("Never Gonna Give You Up", listOf("Rick Astley"), 213)), m)
        val own = html.replace("\"original\":false", "\"original\":true")
        assertEquals(ElsewhereReader.TikTokMusic.Own, ElsewhereReader(Fake3()).tiktokMusic(own))
        val apple = html.replace("\"original\":false", "\"original\":false,\"tt2dsp\":{\"tt_to_dsp_song_infos\":[{\"SongId\":\"1559523359\"}]}")
        assertEquals(ElsewhereReader.TikTokMusic.Apple("1559523359"), ElsewhereReader(Fake3()).tiktokMusic(apple))
    }

    @Test fun albumLinksMatchOnTitleAndArtist() {
        assertTrue(LinkResolver.sameAlbum("Whenever You Need Somebody", "Album • Rick Astley • 1987", "Whenever You Need Somebody", "Rick Astley"))
        // A credit with a comma in it matches whole, and the artist may be one of several credited.
        assertTrue(LinkResolver.sameAlbum("Igor", "Album • Tyler, The Creator • 2019", "IGOR", "Tyler, The Creator"))
        assertTrue(LinkResolver.sameAlbum("Igor", "Album • Tyler, The Creator & Kali Uchis • 2019", "IGOR", "Tyler, The Creator & Kali Uchis"))
        assertTrue(LinkResolver.sameAlbum("Collab", "Album • A & B • 2019", "Collab", "B"))
        assertTrue(!LinkResolver.sameAlbum("Whenever You Need Somebody", "Album • Rick Astley Tribute Band • 2010", "Whenever You Need Somebody", "Rick Astley"))
        assertTrue(!LinkResolver.sameAlbum("Other Album", "Album • Rick Astley • 1987", "Whenever You Need Somebody", "Rick Astley"))
    }
}

class LyricsProvidersTest {
    @Test fun ttmlTimes() {
        assertEquals(1500, Ttml.time("1.5s"))
        assertEquals(120000, Ttml.time("2m"))
        assertEquals(250, Ttml.time("250ms"))
        assertEquals(62500, Ttml.time("00:01:02.500"))
        assertEquals(62500, Ttml.time("1:02.5"))
        assertEquals(12250, Ttml.time("12.25"))
        assertEquals(0, Ttml.time(""))
    }

    private val ttml = """<?xml version="1.0"?>
        <tt xmlns="http://www.w3.org/ns/ttml">
        <body><div>
        <p begin="0:12.000" end="0:15.000" itunes:key="L1"><span begin="0:12.000" end="0:13.000">Hello </span><span begin="0:13.000" end="0:15.000">world</span><span ttm:role="x-bg">(ooh)</span></p>
        <p begin="0:01.500" end="0:03.000">First   line</p>
        <p end="0:20.000"><span begin="0:16.000">From a span</span></p>
        <p begin="0:30.000"></p>
        </div></body></tt>"""

    @Test fun ttmlLinesEvenWithUndeclaredPrefixes() {
        val lines = Ttml.parse(ttml)
        assertEquals(listOf(1500L, 12000L, 16000L), lines.map { it.startMs })
        assertEquals(listOf("First line", "Hello world", "From a span"), lines.map { it.text })
        assertTrue(Ttml.parse("not xml at all").isEmpty())
    }

    @Test fun qrcLines() {
        val qrc = "[ti:Song]\n[0,2000]Song - Artist(0,2000)\n[2000,3000]Hel(2000,500)lo (2500,500)world(3000,2000)\n[5000,2000]作词 : Someone(5000,2000)\n[7000,3000]Second(7000,1000) line(8000,2000)\n"
        val lines = Qrc.parse(qrc, "Song", "Artist")
        assertEquals(listOf(2000L, 7000L), lines.map { it.startMs })
        assertEquals(listOf("Hello world", "Second line"), lines.map { it.text })
        val wrapped = "<?xml version=\"1.0\"?><QrcInfos><Lyric_1 LyricType=\"1\" LyricContent=\"[1000,500]Hi(1000,500)\n[2000,500]There(2000,500)\"/></QrcInfos>"
        assertEquals(listOf("Hi", "There"), Qrc.parse(wrapped, "x", "y").map { it.text })
    }

    private fun event(name: String, data: JSONObject) = "event: $name\ndata: $data\n\n"

    private fun stream(withTtml: Boolean = true): String {
        val sb = StringBuilder()
        sb.append(event("metadata", JSONObject().put("song", "Song").put("artist", "Artist").put("duration", "200")))
        sb.append(event("result", JSONObject().put("provider", "lrclib").put("results",
            JSONObject().put("synced", "[00:01.00]lrc line").put("plain", "plain words"))))
        sb.append(event("result", JSONObject().put("provider", "kugou").put("results",
            JSONObject().put("lyrics", JSONObject().put("lyrics", "[00:03.00]kugou line").toString()))))
        if (withTtml) {
            sb.append(event("result", JSONObject().put("provider", "golyrics").put("results",
                JSONObject().put("lyrics", JSONObject().put("ttml", "<tt><body><div><p begin=\"2s\">ttml line</p></div></body></tt>").toString()))))
        }
        sb.append("event: done\ndata: [DONE]\n\n")
        return sb.toString()
    }

    @Test fun streamProvidersAndPreference() {
        assertTrue(LyricsStream.clean(stream()))
        assertTrue(!LyricsStream.clean(stream() + "event: error\ndata: {}\n\n"))
        assertTrue(!LyricsStream.clean(""))
        val all = LyricsStream.parse(stream(), "Song", "Artist", 200)
        assertEquals(setOf("lrclib", "kugou", "golyrics"), all.map { it.provider }.toSet())
        val best = LyricsStream.best(all)!!
        assertTrue(best.synced)
        assertEquals("ttml line", best.lines[0].text)
        assertEquals("Better Lyrics", best.source)
        // Without Better Lyrics, LRCLib's synced lines come before KuGou's.
        val next = LyricsStream.best(LyricsStream.parse(stream(withTtml = false), "Song", "Artist", 200))!!
        assertEquals("lrc line", next.lines[0].text)
        assertEquals("LRCLib", next.source)
        // Only plain words: still something.
        val plain = LyricsStream.best(LyricsStream.parse(event("result", JSONObject().put("provider", "lrclib").put("results", JSONObject().put("plain", "just words"))), "S", "A", null))!!
        assertTrue(!plain.synced)
    }

    private val lrclibBody = JSONArray().put(JSONObject().put("duration", 200.0).put("syncedLyrics", "[00:01.00]from lrclib directly")).toString()

    @Test fun serviceUsesTheProxy() {
        val http = Fake3(onForm = { url, _ -> assertTrue(url == "https://lyrics.aerimusic.app/v2/lyrics"); HttpResult(200, stream(), emptyMap()) })
        val svc = LyricsService(http, LrcLib(http, "ua"), "ua")
        val l = svc.find("vid123", "Song", "Artist", "Album", 200)!!
        assertEquals("ttml line", l.lines[0].text)
        val form = http.forms.single()
        assertEquals("vid123", form["videoId"])
        assertEquals("Song", form["song"])
        assertEquals("200", form["duration"])
        assertEquals("Album", form["album"])
        assertEquals("false", form["alwaysFetchMetadata"])
    }

    @Test fun serviceFallsBackToLrclibAndRestsABrokenProxy() {
        var now = 1_000_000L
        val http = Fake3(
            onForm = { _, _ -> HttpResult(503, "busy", emptyMap()) },
            onGet = { HttpResult(200, lrclibBody, emptyMap()) },
        )
        val svc = LyricsService(http, LrcLib(http, "ua"), "ua", clock = { now })
        assertEquals("from lrclib directly", svc.find("v", "Song", "Artist", null, 200)!!.lines[0].text)
        assertEquals(1, http.forms.size)
        // It rests for a minute: no second try, still answered.
        assertEquals("from lrclib directly", svc.find("v", "Song", "Artist", null, 200)!!.lines[0].text)
        assertEquals(1, http.forms.size)
        now += 61_000
        svc.find("v", "Song", "Artist", null, 200)
        assertEquals(2, http.forms.size)
    }
}

class ParsersMoreTest {
    @Test fun speedDialGridReplacesTheOldCarousel() {
        val lockupSong = """{"lockupViewModel":{"contentType":"LOCKUP_CONTENT_TYPE_SPEED_DIAL",
          "metadata":{"lockupMetadataViewModel":{"title":{"content":"Song A"},"metadata":{"contentMetadataViewModel":{"metadataRows":[
            {"metadataParts":[{"text":{"content":"Artist X & Artist Y","commandRuns":[
              {"startIndex":0,"length":8,"onTap":{"innertubeCommand":{"browseEndpoint":{"browseId":"UC1","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}}}},
              {"startIndex":11,"length":8,"onTap":{"innertubeCommand":{"browseEndpoint":{"browseId":"UC2","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}}}}]}}]}]}}}},
          "contentImage":{"thumbnailViewModel":{"image":{"sources":[{"url":"https://lh3.googleusercontent.com/a=w60-h60-l90-rj"}]}}},
          "rendererContext":{"commandContext":{"onTap":{"innertubeCommand":{"watchEndpoint":{"videoId":"vid1"}}}}}}}"""
        val lockupAlbum = """{"lockupViewModel":{"metadata":{"lockupMetadataViewModel":{"title":{"content":"Album B"}}},
          "rendererContext":{"commandContext":{"onTap":{"innertubeCommand":{"browseEndpoint":{"browseId":"MPREb_1"}}}}}}}"""
        val grid = JSONObject("""{"musicGridCarouselShelfViewModel":{"header":{"sectionHeaderViewModel":{"headline":{"content":"Speed dial"}}},"contents":[$lockupSong,$lockupAlbum]}}""")
        val oldDial = JSONObject("""{"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"Speed dial"}]}}},"contents":[
          {"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Old"}]},"navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb_9"}}}}]}}""")
        val other = JSONObject("""{"musicCarouselShelfRenderer":{"header":{"musicCarouselShelfBasicHeaderRenderer":{"title":{"runs":[{"text":"Mixed for you"}]}}},"contents":[
          {"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Mix"}]},"navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb_8"}}}}]}}""")
        val shelves = Parsers.shelves(listOf(oldDial, grid, other))
        assertEquals(listOf("Speed dial", "Mixed for you"), shelves.map { it.title })
        val dial = shelves[0].entries
        val song = dial[0] as Track
        assertEquals("vid1", song.videoId)
        assertEquals(listOf("Artist X", "Artist Y"), song.artists)
        assertEquals("https://lh3.googleusercontent.com/a=w400-h400-l90-rj", song.thumb)
        val album = dial[1] as Card
        assertEquals(CardKind.ALBUM, album.kind)
        assertEquals("MPREb_1", album.browseId)
        // With no grid the carousel stays.
        assertEquals(listOf("Speed dial"), Parsers.shelves(listOf(oldDial)).map { it.title })
    }

    @Test fun loadMoreTokenFromAListOfCommands() {
        val plain = JSONObject("""{"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"T1"}}}}""")
        val several = JSONObject("""{"continuationItemRenderer":{"continuationEndpoint":{"commandExecutorCommand":{"commands":[{"showPopup":{}},{"continuationCommand":{"token":"T2"}}]}}}}""")
        assertEquals("T1", Parsers.itemToken(listOf(plain)))
        assertEquals("T2", Parsers.itemToken(listOf(several)))
        assertNull(Parsers.itemToken(emptyList()))
    }

    @Test fun suggestions() {
        val v = JSONObject("""{"contents":[{"searchSuggestionsSectionRenderer":{"contents":[
          {"historySuggestionRenderer":{"suggestion":{"runs":[{"text":"daft "},{"text":"punk"}]}}},
          {"searchSuggestionRenderer":{"suggestion":{"runs":[{"text":"daft punk"}]}}},
          {"searchSuggestionRenderer":{"suggestion":{"runs":[{"text":"daft punk get lucky"}]}}}]}}]}""")
        assertEquals(listOf("daft punk", "daft punk get lucky"), Parsers.suggestions(v))
    }

    @Test fun suggestionsCallIsAsked() {
        val seen = ArrayList<String>()
        val http = Fake3(
            onGet = { HttpResult(200, "\"VISITOR_DATA\":\"V\"", emptyMap()) },
            onPost = { url, body -> seen.add(url + " " + body); HttpResult(200, """{"contents":[{"searchSuggestionsSectionRenderer":{"contents":[{"searchSuggestionRenderer":{"suggestion":{"runs":[{"text":"abc"}]}}}]}}]}""", emptyMap()) },
        )
        assertEquals(listOf("abc"), YtmApi(http).suggestions("ab"))
        assertTrue(seen[0].contains("music/get_search_suggestions"))
        assertTrue(seen[0].contains("\"input\":\"ab\""))
        assertTrue(YtmApi(http).suggestions("  ").isEmpty())
    }
}

class ExportTest {
    private val tracks = listOf(
        Track("abc", "東京, \"live\"\nEncore", listOf("Björk", "Sigur Rós"), "Album", 125),
        Track("def", "=SUM(1)", listOf("-X"), null, null),
    )

    @Test fun csvKeepsUnicodeQuotesAndGuardsFormulas() {
        val csv = PlaylistExport.csv(tracks)
        assertTrue(csv.startsWith("\uFEFFposition,title,artists,album,durationSeconds,videoId,url\r\n"))
        assertTrue(csv.contains("1,\"東京, \"\"live\"\"\nEncore\",\"Björk, Sigur Rós\",\"Album\",125,\"abc\",\"https://music.youtube.com/watch?v=abc\"\r\n"))
        assertTrue(csv.contains("2,\"'=SUM(1)\",\"'-X\",\"\",,\"def\","))
        // What it writes, the importer reads back.
        val back = Importer.fromCsv(csv)!!
        assertEquals("東京, \"live\"\nEncore", back.tracks[0].name)
        assertEquals(125, back.tracks[0].durationSec)
    }

    @Test fun jsonAndTotalTime() {
        val page = CollectionPage("VLPLx", false, "My list", "", null, "desc", tracks, null, "PLx")
        val j = JSONObject(PlaylistExport.json(page))
        assertEquals("My list", j.getString("name"))
        assertEquals("PLx", j.getString("id"))
        assertEquals(2, j.getInt("trackCount"))
        assertEquals("abc", j.getJSONArray("tracks").getJSONObject(0).getString("videoId"))
        assertTrue(j.getJSONArray("tracks").getJSONObject(1).isNull("album"))
        assertEquals("3 min", PlaylistExport.totalTime(listOf(Track("a", "t", emptyList(), null, 150))))
        assertEquals("1 hr 12 min", PlaylistExport.totalTime(listOf(Track("a", "t", emptyList(), null, 4320))))
        assertEquals("2 hr", PlaylistExport.totalTime(listOf(Track("a", "t", emptyList(), null, 7200))))
        assertNull(PlaylistExport.totalTime(listOf(Track("a", "t", emptyList()))))
    }
}
