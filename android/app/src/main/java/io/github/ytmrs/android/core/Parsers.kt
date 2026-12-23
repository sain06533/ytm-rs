// SPDX-License-Identifier: GPL-3.0-only
//
// Turns YouTube Music's InnerTube JSON into plain models. The response shapes and the
// way rows are read here follow the Rust implementation in ytm-rs (src/ytm.rs) by
// grapedjuice: https://github.com/grapedjuice/ytm-rs  (GPL-3.0). See CREDITS.md.

package io.github.ytmrs.android.core

import org.json.JSONObject

object Parsers {
    const val PAGE_ARTIST = "MUSIC_PAGE_TYPE_ARTIST"
    const val PAGE_CHANNEL = "MUSIC_PAGE_TYPE_USER_CHANNEL"
    const val PAGE_ALBUM = "MUSIC_PAGE_TYPE_ALBUM"

    private val KINDS = setOf("Song", "Video", "Single", "EP", "Album", "Playlist", "Artist", "Episode")
    private val DURATION = Regex("^\\d+(:\\d{2}){1,2}$")

    fun looksLikeDuration(s: String): Boolean = DURATION.matches(s)

    fun parseDuration(s: String): Int? {
        var total = 0
        for (part in s.split(":")) {
            val n = part.toIntOrNull() ?: return null
            total = total * 60 + n
        }
        return total
    }

    private fun pageTypeOf(node: JSONObject?): String? = node.str(
        "navigationEndpoint", "browseEndpoint", "browseEndpointContextSupportedConfigs",
        "browseEndpointContextMusicConfig", "pageType",
    )

    // ------------------------------------------------------------------ targets

    private data class Target(val kind: CardKind, val browseId: String?, val videoId: String?, val playlistId: String?)

    private fun target(nav: JSONObject?): Target? {
        if (nav == null) return null
        val videoId = nav.str("watchEndpoint", "videoId")
        val rawBrowse = nav.str("browseEndpoint", "browseId")
        // Library artists come as "MPLAUC…"; the artist page wants the plain channel id.
        val browseId = rawBrowse?.removePrefix("MPLA")
        val playlistId = nav.str("watchPlaylistEndpoint", "playlistId") ?: nav.str("watchEndpoint", "playlistId")
        val type = nav.str("browseEndpoint", "browseEndpointContextSupportedConfigs", "browseEndpointContextMusicConfig", "pageType")
        // Podcasts are left out, as in the desktop app's default.
        if (type != null && type.contains("PODCAST")) return null
        if (browseId != null && browseId.startsWith("MPSP")) return null
        val kind = when {
            videoId != null -> CardKind.SONG
            type == PAGE_ARTIST || type == PAGE_CHANNEL || type == "MUSIC_PAGE_TYPE_LIBRARY_ARTIST" ||
                (browseId != null && browseId.startsWith("UC")) -> CardKind.ARTIST
            type == PAGE_ALBUM || (browseId != null && browseId.startsWith("MPRE")) -> CardKind.ALBUM
            browseId != null || playlistId != null -> CardKind.PLAYLIST
            else -> return null
        }
        return Target(kind, browseId, videoId, playlistId)
    }

    // -------------------------------------------------------------------- tracks

    /** A `musicResponsiveListItemRenderer` that is a song (or video) row. */
    fun trackRow(r: JSONObject): Track? {
        // Greyed-out rows are unavailable songs.
        val policy = r.optString("musicItemRendererDisplayPolicy", "")
        if (policy.endsWith("GREY_OUT")) return null

        val cols = r.objs("flexColumns")
        fun colText(i: Int): JSONObject? =
            cols.getOrNull(i).obj("musicResponsiveListItemFlexColumnRenderer", "text")

        val col0 = colText(0) ?: return null
        val title = textOf(col0) ?: return null
        val videoId = r.str("playlistItemData", "videoId")
            ?: col0.objs("runs").firstNotNullOfOrNull { it.str("navigationEndpoint", "watchEndpoint", "videoId") }
            ?: r.str("overlay", "musicItemThumbnailOverlayRenderer", "content", "musicPlayButtonRenderer",
                "playNavigationEndpoint", "watchEndpoint", "videoId")
            ?: return null

        val artists = ArrayList<String>()
        var album: String? = null
        var duration: Int? = null
        for (c in 1 until cols.size) {
            val runs = colText(c).objs("runs")
            // Column 1 starts with the artists (linked or not), then " • Album • 3:22".
            var inArtists = c == 1
            // Unfiltered rows lead with a kind label ("Song • Artist • Album"): the bullet after
            // it doesn't end the artists.
            val leadingKind = c == 1 && runs.firstOrNull()?.optString("text", "")?.trim() in KINDS
            for ((i, run) in runs.withIndex()) {
                val name = run.optString("text", "").trim()
                if (name.isEmpty()) continue
                if (name == "•") {
                    if (!(leadingKind && artists.isEmpty())) inArtists = false
                    continue
                }
                val type = pageTypeOf(run)
                when {
                    type == PAGE_ALBUM -> album = name
                    type == PAGE_ARTIST || type == PAGE_CHANNEL -> if (name !in artists) artists.add(name)
                    duration == null && looksLikeDuration(name) -> duration = parseDuration(name)
                    inArtists && name != "&" && name != "," && !(i == 0 && name in KINDS) &&
                        !name.endsWith(" plays") && !name.endsWith(" views") && type == null -> {
                        if (name !in artists) artists.add(name)
                    }
                }
            }
        }
        if (duration == null) {
            duration = r.str("fixedColumns", 0, "musicResponsiveListItemFixedColumnRenderer", "text", "runs", 0, "text")
                ?.let { parseDuration(it) }
        }
        val thumb = hiRes(thumbUrl(r.obj("thumbnail", "musicThumbnailRenderer")))
        return Track(videoId, title, artists, album, duration, thumb)
    }

    /** An album/artist/playlist row from a filtered search. */
    fun rowCard(r: JSONObject): Card? {
        val cols = r.objs("flexColumns")
        fun colText(i: Int): JSONObject? =
            cols.getOrNull(i).obj("musicResponsiveListItemFlexColumnRenderer", "text")

        val title = textOf(colText(0)) ?: return null
        val subtitle = cols.indices.drop(1).mapNotNull { textOf(colText(it)) }.joinToString(" • ")
        val t = target(r.obj("navigationEndpoint")) ?: return null
        val thumb = hiRes(thumbUrl(r.obj("thumbnail", "musicThumbnailRenderer")), 400)
        return Card(t.kind, title, subtitle, thumb, t.browseId, t.videoId, t.playlistId)
    }

    /** A square or round tile (`musicTwoRowItemRenderer`). Songs become [Track]s. */
    fun twoRow(r: JSONObject): Entry? {
        val title = textOf(r.obj("title")) ?: return null
        val subtitle = textOf(r.obj("subtitle")).orEmpty()
        val thumb = hiRes(thumbUrl(r.obj("thumbnailRenderer", "musicThumbnailRenderer")), 400)
        val t = target(r.obj("navigationEndpoint")) ?: return null
        val card = Card(t.kind, title, subtitle, thumb, t.browseId, t.videoId, t.playlistId)
        return if (t.kind == CardKind.SONG) (cardToTrack(card) ?: card) else card
    }

    fun cardToTrack(c: Card): Track? {
        val id = c.videoId ?: return null
        val parts = c.subtitle.split("•").map { it.trim() }.filter {
            it.isNotEmpty() && it !in KINDS && !it.endsWith("plays") && !it.endsWith("views")
        }
        return Track(id, c.title, parts.take(1), null, null, c.thumb)
    }

    /** A track in a "next" (radio / queue) panel. */
    fun panelItem(r: JSONObject): Track? {
        val id = r.optString("videoId", "")
        if (id.isEmpty()) return null
        val title = textOf(r.obj("title")) ?: return null
        val byline = r.obj("longBylineText")
        val runs = byline.objs("runs")
        val artists = ArrayList<String>()
        for (run in runs) {
            val type = pageTypeOf(run)
            val name = run.optString("text", "")
            if ((type == PAGE_ARTIST || type == PAGE_CHANNEL) && name !in artists) artists.add(name)
        }
        if (artists.isEmpty()) runs.firstOrNull()?.optString("text", "")?.takeIf { it.isNotEmpty() }?.let { artists.add(it) }
        val album = runs.firstOrNull { pageTypeOf(it) == PAGE_ALBUM }?.optString("text", "")
        val duration = textOf(r.obj("lengthText"))?.let { parseDuration(it) }
        val thumb = hiRes(thumbUrl(r))
        return Track(id, title, artists, album, duration, thumb)
    }

    // ------------------------------------------------------------------- shelves

    fun shelf(s: JSONObject): Shelf? {
        val carousel = s.obj("musicCarouselShelfRenderer") ?: return null
        val title = textOf(carousel.obj("header", "musicCarouselShelfBasicHeaderRenderer", "title")) ?: return null
        val entries = ArrayList<Entry>()
        for (item in carousel.objs("contents")) {
            val row = item.obj("musicResponsiveListItemRenderer")
            if (row != null) {
                trackRow(row)?.let { entries.add(it) }
                continue
            }
            item.obj("musicTwoRowItemRenderer")?.let { two -> twoRow(two)?.let { entries.add(it) } }
        }
        return if (entries.isEmpty()) null else Shelf(title, entries)
    }

    /**
     * YouTube Music can send the Speed dial in both its old carousel and the newer grid
     * (`musicGridCarouselShelfViewModel`) while it rolls the grid out: the grid's is kept.
     */
    fun shelves(contents: List<JSONObject>): List<Shelf> {
        val parsed = contents.mapNotNull { s ->
            val g = s.obj("musicGridCarouselShelfViewModel")
            if (g != null) gridShelf(g)?.let { Triple(true, it, gridIsSpeedDial(g)) }
            else shelf(s)?.let { Triple(false, it, false) }
        }
        val gridDialTitles = parsed.filter { it.first && it.third }.map { it.second.title.lowercase() }
        return parsed.filter { (grid, shelf, _) -> grid || shelf.title.lowercase() !in gridDialTitles }.map { it.second }
    }

    private fun gridIsSpeedDial(g: JSONObject): Boolean {
        val headline = g.str("header", "sectionHeaderViewModel", "headline", "content").orEmpty()
        return headline.equals("speed dial", ignoreCase = true) ||
            g.objs("contents").any { it.str("lockupViewModel", "contentType") == "LOCKUP_CONTENT_TYPE_SPEED_DIAL" }
    }

    /** A shelf in YouTube Music's view-model form, which the web client uses for the Speed dial. */
    private fun gridShelf(g: JSONObject): Shelf? {
        val dial = gridIsSpeedDial(g)
        val headline = g.str("header", "sectionHeaderViewModel", "headline", "content")?.takeIf { it.isNotEmpty() }
        val title = headline ?: if (dial) "Speed dial" else return null
        val entries = g.objs("contents").mapNotNull { lockupEntry(it.obj("lockupViewModel")) }
        return if (entries.isEmpty()) null else Shelf(title, entries)
    }

    /** A lockup view model as a tile: its title, the line under it, its picture and what its tap opens. */
    fun lockupEntry(r: JSONObject?): Entry? {
        if (r == null) return null
        val title = r.str("metadata", "lockupMetadataViewModel", "title", "content")?.takeIf { it.isNotEmpty() } ?: return null
        val tap = r.obj("rendererContext", "commandContext", "onTap", "innertubeCommand") ?: return null
        val parts = r.objs("metadata", "lockupMetadataViewModel", "metadata", "contentMetadataViewModel", "metadataRows")
            .flatMap { it.objs("metadataParts") }
        val subtitle = parts.mapNotNull { it.str("text", "content") }.filter { it.isNotEmpty() }.joinToString(" • ")
        val artists = parts.flatMap { lockupArtists(it.obj("text")) }
        val image = r.obj("contentImage")
        val sources = image.objs("thumbnailViewModel", "image", "sources").ifEmpty {
            image.objs("collectionThumbnailViewModel", "primaryThumbnail", "thumbnailViewModel", "image", "sources")
        }
        val thumb = hiRes(sources.lastOrNull()?.optString("url")?.takeIf { it.isNotEmpty() }, 400)

        val videoId = tap.str("watchEndpoint", "videoId")?.takeIf { it.isNotEmpty() }
        if (videoId != null) return Track(videoId, title, artists, null, null, thumb)
        val list = tap.str("watchPlaylistEndpoint", "playlistId")?.takeIf { it.isNotEmpty() }
        if (list != null) return Card(CardKind.PLAYLIST, title, subtitle, thumb, null, null, list)
        val t = target(tap) ?: return null
        return Card(t.kind, title, subtitle, thumb, t.browseId, t.videoId, t.playlistId)
    }

    /** The artists linked in a lockup's text ("A & B"), each named by the part of it their command covers. */
    private fun lockupArtists(text: JSONObject?): List<String> {
        val content = text.str("content") ?: return emptyList()
        val runs = text.objs("commandRuns")
        val out = ArrayList<String>()
        for (run in runs) {
            val be = run.obj("onTap", "innertubeCommand", "browseEndpoint") ?: continue
            val type = be.str("browseEndpointContextSupportedConfigs", "browseEndpointContextMusicConfig", "pageType")
            if (type != PAGE_ARTIST && type != PAGE_CHANNEL) continue
            val start = run.optInt("startIndex", -1)
            val len = run.optInt("length", -1)
            val name = if (start >= 0 && len > 0 && start + len <= content.length) content.substring(start, start + len)
            else if (runs.size == 1) content else continue
            if (name.isNotEmpty() && name !in out) out.add(name)
        }
        return out
    }

    // -------------------------------------------------------------- search suggestions

    /** The typed-ahead suggestions of a `music/get_search_suggestions` answer, past searches included. */
    fun suggestions(v: JSONObject): List<String> {
        val items = ArrayList<JSONObject>()
        for (section in v.objs("contents")) {
            items.addAll(section.objs("searchSuggestionsSectionRenderer", "contents"))
        }
        return items.mapNotNull { i ->
            val r = i.obj("historySuggestionRenderer") ?: i.obj("searchSuggestionRenderer")
            textOf(r.obj("suggestion"))
        }.distinct()
    }

    fun shelfToken(node: Any?): String? =
        node.str("continuations", 0, "nextContinuationData", "continuation")

    /** The token of a trailing "load more" item: its command, or one of several (a playlist sorted by votes). */
    fun itemToken(items: List<JSONObject>): String? = items.firstNotNullOfOrNull {
        val more = it.obj("continuationItemRenderer", "continuationEndpoint")
        more.str("continuationCommand", "token")
            ?: more.objs("commandExecutorCommand", "commands").firstNotNullOfOrNull { c -> c.str("continuationCommand", "token") }
    }

    // -------------------------------------------------------------------- search

    /** Rows of a filtered search (first page or a continuation) and the next page's token. */
    fun searchRows(v: JSONObject): Pair<List<JSONObject>, String?> {
        val sections = v.objs("contents", "tabbedSearchResultsRenderer", "tabs", 0, "tabRenderer",
            "content", "sectionListRenderer", "contents")
        if (sections.isNotEmpty()) {
            val rows = ArrayList<JSONObject>()
            var token: String? = null
            for (s in sections) {
                val shelf = s.obj("musicShelfRenderer") ?: continue
                val items = shelf.objs("contents")
                rows.addAll(items)
                token = token ?: shelfToken(shelf) ?: itemToken(items)
            }
            return Pair(rows, token)
        }
        val appended = v.objs("onResponseReceivedActions", 0, "appendContinuationItemsAction", "continuationItems")
        if (appended.isNotEmpty()) return Pair(appended, itemToken(appended))
        val shelf = v.obj("continuationContents", "musicShelfContinuation")
        if (shelf != null) {
            val items = shelf.objs("contents")
            return Pair(items, shelfToken(shelf) ?: itemToken(items))
        }
        return Pair(emptyList(), null)
    }

    fun searchPage(v: JSONObject, filter: SearchFilter): SearchPage {
        val (rows, token) = searchRows(v)
        val entries = ArrayList<Entry>()
        for (row in rows) {
            val r = row.obj("musicResponsiveListItemRenderer") ?: continue
            if (filter == SearchFilter.SONGS || filter == SearchFilter.VIDEOS) {
                trackRow(r)?.let { entries.add(it) }
            } else {
                rowCard(r)?.let { entries.add(it) }
            }
        }
        return SearchPage(entries, token)
    }

    // ---------------------------------------------------------------------- home

    fun home(v: JSONObject, continuation: Boolean): HomePage {
        val sec = if (continuation) {
            v.obj("continuationContents", "sectionListContinuation")
        } else {
            v.obj("contents", "singleColumnBrowseResultsRenderer", "tabs", 0, "tabRenderer", "content", "sectionListRenderer")
        }
        return HomePage(shelves(sec.objs("contents")), shelfToken(sec))
    }

    // --------------------------------------------------------- albums & playlists

    private fun header(two: JSONObject): JSONObject? {
        val c = two.obj("tabs", 0, "tabRenderer", "content", "sectionListRenderer", "contents", 0)
        return c.obj("musicResponsiveHeaderRenderer")
            ?: c.obj("musicEditablePlaylistDetailHeaderRenderer", "header", "musicResponsiveHeaderRenderer")
    }

    fun collection(v: JSONObject, id: String): CollectionPage? {
        val two = v.obj("contents", "twoColumnBrowseResultsRenderer") ?: return null
        val h = header(two) ?: return null
        val title = textOf(h.obj("title")) ?: return null
        val isAlbum = id.startsWith("MPRE")
        val thumbNode = h.obj("thumbnail", "musicThumbnailRenderer") ?: h.obj("thumbnail", "croppedSquareThumbnailRenderer")
        val thumb = hiRes(thumbUrl(thumbNode))

        // Albums: "Album • 2020" plus the artist in the strapline.
        val strapline = textOf(h.obj("straplineTextOne"))
        val kind = h.obj("subtitle").objs("runs").map { it.optString("text", "").trim() }
            .filter { it.isNotEmpty() && it != "•" }
        val subtitle = if (isAlbum) {
            listOfNotNull(kind.firstOrNull(), strapline, kind.lastOrNull { it.length == 4 && it.all(Char::isDigit) })
                .distinct().joinToString(" • ")
        } else {
            h.obj("facepile", "avatarStackViewModel", "text").str("content")
                ?: strapline.orEmpty()
        }

        val shelfParent = two.obj("secondaryContents", "sectionListRenderer", "contents", 0)
        val shelf = shelfParent.obj("musicPlaylistShelfRenderer") ?: shelfParent.obj("musicShelfRenderer")
        val items = shelf.objs("contents")
        val artistFallback = listOfNotNull(strapline)
        val tracks = items.mapNotNull { item ->
            val row = item.obj("musicResponsiveListItemRenderer") ?: return@mapNotNull null
            val t = trackRow(row) ?: return@mapNotNull null
            if (isAlbum) {
                // Album rows leave out what the header already says.
                t.copy(
                    artists = if (t.artists.isEmpty()) artistFallback else t.artists,
                    album = t.album ?: title,
                    thumb = t.thumb ?: thumb,
                )
            } else t
        }
        val token = shelfToken(shelf) ?: itemToken(items)
        val description = textOf(h.obj("description", "musicDescriptionShelfRenderer", "description"))
        val playlistId = if (isAlbum) {
            v.str("microformat", "microformatDataRenderer", "urlCanonical")?.substringAfter("list=", "")?.substringBefore("&")
                ?.ifEmpty { null }
                ?: h.objs("buttons").firstNotNullOfOrNull {
                    it.str("musicPlayButtonRenderer", "playNavigationEndpoint", "watchEndpoint", "playlistId")
                }
        } else id.removePrefix("VL")
        return CollectionPage(id, isAlbum, title, subtitle, thumb, description, tracks, token, playlistId, if (isAlbum) strapline else null)
    }

    /** Rows and next token of a playlist continuation. */
    fun collectionMore(v: JSONObject): Pair<List<Track>, String?> {
        val appended = v.objs("onResponseReceivedActions", 0, "appendContinuationItemsAction", "continuationItems")
        val items: List<JSONObject>
        val token: String?
        if (appended.isNotEmpty()) {
            items = appended
            token = itemToken(appended)
        } else {
            val cont = v.obj("continuationContents")
            val shelf = cont.obj("musicPlaylistShelfContinuation") ?: cont.obj("musicShelfContinuation")
            items = shelf.objs("contents")
            token = shelfToken(shelf) ?: itemToken(items)
        }
        val tracks = items.mapNotNull { it.obj("musicResponsiveListItemRenderer")?.let { r -> trackRow(r) } }
        return Pair(tracks, token)
    }

    // ------------------------------------------------------------------- artists

    fun artist(v: JSONObject, id: String): ArtistPage? {
        val h = v.obj("header", "musicImmersiveHeaderRenderer") ?: v.obj("header", "musicVisualHeaderRenderer") ?: return null
        val name = textOf(h.obj("title")) ?: return null
        val thumb = hiRes(thumbUrl(h.obj("thumbnail", "musicThumbnailRenderer")), 800)
        val sections = v.objs("contents", "singleColumnBrowseResultsRenderer", "tabs", 0, "tabRenderer",
            "content", "sectionListRenderer", "contents")
        var top: List<Track> = emptyList()
        var description = textOf(h.obj("description"))
        val shelves = ArrayList<Shelf>()
        for (s in sections) {
            val ms = s.obj("musicShelfRenderer")
            if (ms != null && top.isEmpty()) {
                top = ms.objs("contents").mapNotNull { it.obj("musicResponsiveListItemRenderer")?.let { r -> trackRow(r) } }
                continue
            }
            if (description == null) description = textOf(s.obj("musicDescriptionShelfRenderer", "description"))
            shelf(s)?.let { shelves.add(it) }
        }
        val radio = h.str("startRadioButton", "buttonRenderer", "navigationEndpoint", "watchEndpoint", "playlistId")
        return ArtistPage(id, name, thumb, description, top, shelves, radio)
    }

    // --------------------------------------------------------------------- radio

    fun radio(v: JSONObject): List<Track> {
        val panel = v.obj("contents", "singleColumnMusicWatchNextResultsRenderer", "tabbedRenderer",
            "watchNextTabbedResultsRenderer", "tabs", 0, "tabRenderer", "content", "musicQueueRenderer",
            "content", "playlistPanelRenderer")
        return radioPanel(panel).first
    }

    fun radioPanel(panel: JSONObject?): Pair<List<Track>, String?> {
        val tracks = panel.objs("contents").mapNotNull { item ->
            val wrapped = item.obj("playlistPanelVideoWrapperRenderer", "primaryRenderer", "playlistPanelVideoRenderer")
            val r = wrapped ?: item.obj("playlistPanelVideoRenderer")
            if (r == null) null else panelItem(r)
        }
        val token = panel.str("continuations", 0, "nextRadioContinuationData", "continuation")
        return Pair(tracks, token)
    }

    // ------------------------------------------------------------------- library

    private fun gridItems(items: List<JSONObject>): List<Card> =
        items.mapNotNull { it.obj("musicTwoRowItemRenderer")?.let { r -> twoRow(r) as? Card } }

    /** Cards of a signed-in library grid (saved playlists / albums), first page. */
    fun gridCards(sections: List<JSONObject>): List<Card> =
        sections.flatMap { gridItems(it.objs("gridRenderer", "items")) }

    fun gridNext(sections: List<JSONObject>): String? = sections.firstNotNullOfOrNull {
        val grid = it.obj("gridRenderer")
        shelfToken(grid) ?: itemToken(grid.objs("items"))
    }

    /** A library grid's continuation page: cards and the next token. */
    fun gridContinuation(v: JSONObject): Pair<List<Card>, String?> {
        val appended = v.objs("onResponseReceivedActions", 0, "appendContinuationItemsAction", "continuationItems")
        if (appended.isNotEmpty()) return Pair(gridItems(appended), itemToken(appended))
        val grid = v.obj("continuationContents", "gridContinuation")
        val items = grid.objs("items")
        return Pair(gridItems(items), shelfToken(grid) ?: itemToken(items))
    }

    /** The first `musicShelfRenderer` of a signed-in browse page, as song rows. */
    fun libraryShelfRows(v: JSONObject): Pair<List<JSONObject>, String?> {
        val sections = v.objs("contents", "singleColumnBrowseResultsRenderer", "tabs", 0, "tabRenderer",
            "content", "sectionListRenderer", "contents")
        for (s in sections) {
            val shelf = s.obj("musicShelfRenderer") ?: s.obj("musicPlaylistShelfRenderer") ?: continue
            val items = shelf.objs("contents")
            return Pair(items, shelfToken(shelf) ?: itemToken(items))
        }
        return Pair(emptyList(), null)
    }

    fun libraryTracks(v: JSONObject): Pair<List<Track>, String?> {
        val (rows, token) = libraryShelfRows(v)
        return Pair(rows.mapNotNull { it.obj("musicResponsiveListItemRenderer")?.let { r -> trackRow(r) } }, token)
    }

    fun libraryArtistCards(v: JSONObject): Pair<List<Card>, String?> {
        val (rows, token) = libraryShelfRows(v)
        return Pair(rows.mapNotNull { it.obj("musicResponsiveListItemRenderer")?.let { r -> rowCard(r) } }, token)
    }

    /** True when a signed-in answer says the session is gone. */
    fun loggedOut(v: JSONObject): Boolean =
        v.obj("responseContext", "mainAppWebResponseContext")?.optBoolean("loggedOut", false) == true
}
