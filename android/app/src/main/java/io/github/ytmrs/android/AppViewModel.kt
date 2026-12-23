package io.github.ytmrs.android

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.setValue
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.ytmrs.android.core.ApiException
import io.github.ytmrs.android.core.ArtistPage
import io.github.ytmrs.android.core.Card
import io.github.ytmrs.android.core.CardKind
import io.github.ytmrs.android.core.CollectionPage
import io.github.ytmrs.android.core.Entry
import io.github.ytmrs.android.core.ImportedList
import io.github.ytmrs.android.core.Cookies
import io.github.ytmrs.android.core.Link
import io.github.ytmrs.android.core.LinkTarget
import io.github.ytmrs.android.core.Links
import io.github.ytmrs.android.core.PlaylistExport
import io.github.ytmrs.android.core.Importer
import io.github.ytmrs.android.core.Lyrics
import io.github.ytmrs.android.core.Match
import io.github.ytmrs.android.core.Matcher
import io.github.ytmrs.android.core.Parsers
import io.github.ytmrs.android.core.PlaybackRefused
import io.github.ytmrs.android.core.SearchFilter
import io.github.ytmrs.android.core.Shelf
import io.github.ytmrs.android.core.SourceTrack
import io.github.ytmrs.android.core.Track
import io.github.ytmrs.android.downloads.DownloadManager
import io.github.ytmrs.android.downloads.DownloadedTrack
import io.github.ytmrs.android.playback.PlayerController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicInteger

enum class Tab { HOME, SEARCH, LIBRARY }

/** Full-screen pages that sit above the tabs. */
enum class Page { ABOUT, SETTINGS, DOWNLOADS, IMPORT, LOGIN }

enum class LibrarySection(val label: String) {
    PLAYLISTS("Playlists"), ALBUMS("Albums"), ARTISTS("Artists"), SONGS("Liked songs")
}

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Error(val message: String) : UiState<Nothing>
    data class Ready<T>(val data: T) : UiState<T>
}

/** A page pushed on top of the tabs. Each keeps its own state, so going back is instant. */
sealed class Screen {
    class CollectionScreen(val id: String, val title: String) : Screen() {
        var state by mutableStateOf<UiState<CollectionPage>>(UiState.Loading)
    }

    class ArtistScreen(val id: String, val title: String) : Screen() {
        var state by mutableStateOf<UiState<ArtistPage>>(UiState.Loading)
    }
}

enum class ImportPhase { INPUT, READING, MATCHING, REVIEW, SAVING, DONE }

class ImportRow(val source: SourceTrack, val match: Match?, include: Boolean) {
    var include by mutableStateOf(include)
}

/** The playlist import in progress. */
class ImportModel {
    var phase by mutableStateOf(ImportPhase.INPUT)
    var name by mutableStateOf("")
    var rows by mutableStateOf<List<ImportRow>>(emptyList())
    var done by mutableStateOf(0)
    var total by mutableStateOf(0)
    var note by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)
    var createdId by mutableStateOf<String?>(null)
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val container = (app as YtmApplication).container
    private val api = container.api
    private val downloads = container.downloads
    private val settings = container.settings
    val player = PlayerController(app)
    val signedIn = container.signedIn

    // ---------------------------------------------------------------- navigation

    var tab by mutableStateOf(Tab.HOME)
    val stack = mutableStateListOf<Screen>()
    var page by mutableStateOf<Page?>(null)
    var notice by mutableStateOf<String?>(null)

    fun selectTab(t: Tab) {
        tab = t
        stack.clear()
        page = null
        if (t == Tab.LIBRARY && signedIn.value) loadLibrary(librarySection, force = false)
    }

    fun pop() {
        if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
    }

    fun openCard(card: Card) {
        when (card.kind) {
            CardKind.ARTIST -> card.browseId?.let { openArtist(it, card.title) }
            CardKind.ALBUM, CardKind.PLAYLIST -> {
                val id = card.browseId ?: card.playlistId
                if (id != null) openCollection(id, card.title)
            }
            CardKind.SONG -> Parsers.cardToTrack(card)?.let { playSong(it) }
        }
    }

    fun openCollection(id: String, title: String) {
        page = null
        val screen = Screen.CollectionScreen(id, title)
        stack.add(screen)
        load(screen)
    }

    fun openArtist(id: String, title: String) {
        page = null
        val screen = Screen.ArtistScreen(id, title)
        stack.add(screen)
        load(screen)
    }

    fun load(screen: Screen.CollectionScreen) {
        screen.state = UiState.Loading
        viewModelScope.launch {
            io { api.collection(screen.id) }
                .onSuccess { screen.state = UiState.Ready(it) }
                .onFailure { screen.state = UiState.Error(describe(it)) }
        }
    }

    fun load(screen: Screen.ArtistScreen) {
        screen.state = UiState.Loading
        viewModelScope.launch {
            io { api.artist(screen.id) }
                .onSuccess { screen.state = UiState.Ready(it) }
                .onFailure { screen.state = UiState.Error(describe(it)) }
        }
    }

    // ------------------------------------------------------------------- account

    var signInBusy by mutableStateOf(false)
    private var rotateJob: Job? = null

    /** Called by the sign-in page once Google's cookies are in: checks them and keeps the session. */
    fun onSignInCookies(cookie: String) {
        if (signInBusy) return
        signInBusy = true
        viewModelScope.launch {
            io { api.verifySession(cookie) }
                .onSuccess {
                    container.signIn(it)
                    page = null
                    notice = "Signed in"
                    afterSignIn()
                }
                .onFailure {
                    page = null
                    notice = "Couldn't sign in: ${describe(it)}"
                }
            signInBusy = false
        }
    }

    /** Sign in with the Cookie header of a browser that is signed in to music.youtube.com. */
    fun signInWithPastedCookies(text: String) {
        val cookie = Cookies.normalizeHeader(text)
        if (cookie.isEmpty()) {
            notice = "Paste the Cookie header first"
            return
        }
        onSignInCookies(cookie)
    }

    fun signOut() {
        container.signOut()
        notice = "Signed out"
        loadHome()
    }

    private fun afterSignIn() {
        loadHome()
        clearAccountState()
        startRotation()
        viewModelScope.launch {
            io { api.likedSongs() }.onSuccess { songs ->
                likedIds.clear()
                likedIds.addAll(songs.map { it.videoId })
                libSongs = UiState.Ready(songs)
            }
        }
    }

    private fun clearAccountState() {
        libPlaylists = null
        libAlbums = null
        libArtists = null
        libSongs = null
        likedIds.clear()
    }

    /** Google expects a signed-in tab to refresh its short-lived cookies now and then. */
    private fun startRotation() {
        rotateJob?.cancel()
        rotateJob = viewModelScope.launch {
            while (isActive) {
                io { api.rotateCookies() }
                delay(15 * 60 * 1000L)
            }
        }
    }

    // ---------------------------------------------------------------------- home

    var home by mutableStateOf<UiState<List<Shelf>>>(UiState.Loading)
        private set
    var homeHasMore by mutableStateOf(false)
        private set
    private var homeToken: String? = null
    private var homeBusy = false

    fun loadHome() {
        home = UiState.Loading
        homeToken = null
        homeHasMore = false
        viewModelScope.launch {
            io { api.home() }
                .onSuccess {
                    home = UiState.Ready(it.shelves)
                    homeToken = it.continuation
                    homeHasMore = it.continuation != null
                }
                .onFailure { home = UiState.Error(describe(it)) }
        }
    }

    fun homeMore() {
        val token = homeToken ?: return
        if (homeBusy) return
        homeBusy = true
        viewModelScope.launch {
            io { api.home(token) }
                .onSuccess { result ->
                    val current = (home as? UiState.Ready)?.data.orEmpty()
                    home = UiState.Ready(current + result.shelves)
                    homeToken = result.continuation
                    homeHasMore = result.continuation != null
                }
                .onFailure { homeHasMore = false }
            homeBusy = false
        }
    }

    // -------------------------------------------------------------------- search

    var query by mutableStateOf("")
    var filter by mutableStateOf(SearchFilter.SONGS)
        private set
    var search by mutableStateOf<UiState<List<Entry>>?>(null)
        private set
    var searchHasMore by mutableStateOf(false)
        private set
    private var searchToken: String? = null
    private var searchJob: Job? = null

    /** Typed-ahead suggestions for what's in the search box. */
    var suggestions by mutableStateOf<List<String>>(emptyList())
        private set
    private var suggestJob: Job? = null

    /** The search box changed. A pasted link opens at once; anything else asks for suggestions. */
    fun onQueryChanged(text: String) {
        val grew = text.length - query.length
        query = text
        suggestJob?.cancel()
        if (text.isBlank()) {
            suggestions = emptyList()
            return
        }
        if (grew > 8) Links.parse(text)?.let {
            openLink(it)
            return
        }
        suggestJob = viewModelScope.launch {
            delay(250)
            io { api.suggestions(text.trim()) }.onSuccess { if (query == text) suggestions = it }
        }
    }

    fun pickSuggestion(text: String) {
        query = text
        suggestions = emptyList()
        runSearch()
    }

    fun selectFilter(f: SearchFilter) {
        filter = f
        if (query.isNotBlank()) runSearch()
    }

    fun runSearch() {
        val q = query.trim()
        if (q.isEmpty()) return
        suggestions = emptyList()
        suggestJob?.cancel()
        Links.parse(q)?.let {
            openLink(it)
            return
        }
        val f = filter
        search = UiState.Loading
        searchToken = null
        searchHasMore = false
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            io { api.search(q, f) }
                .onSuccess {
                    search = UiState.Ready(it.entries)
                    searchToken = it.continuation
                    searchHasMore = it.continuation != null
                }
                .onFailure { search = UiState.Error(describe(it)) }
        }
    }

    fun searchMore() {
        val token = searchToken ?: return
        val f = filter
        searchToken = null
        viewModelScope.launch {
            io { api.searchMore(token, f) }
                .onSuccess { result ->
                    val current = (search as? UiState.Ready)?.data.orEmpty()
                    search = UiState.Ready(current + result.entries)
                    searchToken = result.continuation
                    searchHasMore = result.continuation != null
                }
                .onFailure { searchHasMore = false }
        }
    }

    // --------------------------------------------------------------------- links

    /** Opens what a pasted link names: a song starts playing, a page opens, another service's song is found. */
    fun openLink(link: Link) {
        when (link) {
            is Link.Song -> viewModelScope.launch {
                notice = "Opening the song…"
                io { api.radio(link.id) }
                    .onSuccess { radio ->
                        if (radio.isEmpty()) {
                            notice = "Couldn't open that song"
                        } else {
                            player.play(radio)
                            link.startSec?.let { player.seekTo(it * 1000L) }
                        }
                    }
                    .onFailure { notice = describe(it) }
            }
            is Link.Page -> if (link.kind == CardKind.ARTIST) openArtist(link.id, "Artist") else openCollection(link.id, "Album")
            is Link.Playlist -> openCollection(link.id, "Playlist")
            is Link.SpotifyPlaylist -> {
                importReset()
                page = Page.IMPORT
                importFromSpotifyId(link.id)
            }
            is Link.Elsewhere -> viewModelScope.launch {
                notice = "Looking for it on YouTube Music…"
                io { container.links.resolve(link.item) }
                    .onSuccess { target ->
                        when (target) {
                            is LinkTarget.PlayTrack -> playSong(target.track)
                            is LinkTarget.OpenCard -> openCard(target.card)
                            is LinkTarget.Search -> {
                                tab = Tab.SEARCH
                                stack.clear()
                                page = null
                                query = target.query
                                runSearch()
                                notice = "Not sure which one it is. Here's a search for it."
                            }
                            is LinkTarget.ImportSpotify -> {
                                importReset()
                                page = Page.IMPORT
                                importFromSpotifyId(target.id)
                            }
                            null -> notice = "That link doesn't name a song"
                        }
                    }
                    .onFailure { notice = "Couldn't read that link: ${describe(it)}" }
            }
        }
    }

    // ------------------------------------------------------------------- library

    var librarySection by mutableStateOf(LibrarySection.PLAYLISTS)
        private set
    var libPlaylists by mutableStateOf<UiState<List<Card>>?>(null)
        private set
    var libAlbums by mutableStateOf<UiState<List<Card>>?>(null)
        private set
    var libArtists by mutableStateOf<UiState<List<Card>>?>(null)
        private set
    var libSongs by mutableStateOf<UiState<List<Track>>?>(null)
        private set

    /** The ids of songs the account has liked, so hearts can be filled in. */
    val likedIds = mutableStateSetOf<String>()

    fun selectLibrarySection(s: LibrarySection) {
        librarySection = s
        loadLibrary(s, force = false)
    }

    fun loadLibrary(section: LibrarySection, force: Boolean) {
        if (!signedIn.value) return
        when (section) {
            LibrarySection.PLAYLISTS -> {
                if (!force && libPlaylists != null && libPlaylists !is UiState.Error) return
                libPlaylists = UiState.Loading
                viewModelScope.launch {
                    io { api.libraryPlaylists() }
                        .onSuccess { libPlaylists = UiState.Ready(it) }
                        .onFailure { libPlaylists = UiState.Error(describe(it)) }
                }
            }
            LibrarySection.ALBUMS -> {
                if (!force && libAlbums != null && libAlbums !is UiState.Error) return
                libAlbums = UiState.Loading
                viewModelScope.launch {
                    io { api.libraryAlbums() }
                        .onSuccess { libAlbums = UiState.Ready(it) }
                        .onFailure { libAlbums = UiState.Error(describe(it)) }
                }
            }
            LibrarySection.ARTISTS -> {
                if (!force && libArtists != null && libArtists !is UiState.Error) return
                libArtists = UiState.Loading
                viewModelScope.launch {
                    io { api.libraryArtists() }
                        .onSuccess { libArtists = UiState.Ready(it) }
                        .onFailure { libArtists = UiState.Error(describe(it)) }
                }
            }
            LibrarySection.SONGS -> {
                if (!force && libSongs != null && libSongs !is UiState.Error) return
                libSongs = UiState.Loading
                viewModelScope.launch {
                    io { api.likedSongs() }
                        .onSuccess { songs ->
                            libSongs = UiState.Ready(songs)
                            likedIds.addAll(songs.map { it.videoId })
                        }
                        .onFailure { libSongs = UiState.Error(describe(it)) }
                }
            }
        }
    }

    fun toggleLike(videoId: String) {
        if (!signedIn.value) {
            notice = "Sign in to like songs"
            return
        }
        val like = videoId !in likedIds
        if (like) likedIds.add(videoId) else likedIds.remove(videoId)
        libSongs = null
        viewModelScope.launch {
            io { api.setLike(videoId, like) }.onFailure {
                if (like) likedIds.remove(videoId) else likedIds.add(videoId)
                notice = describe(it)
            }
        }
    }

    // ----------------------------------------------------------------- playlists

    /** Songs waiting for the person to pick a playlist to add them to. */
    var playlistPicker by mutableStateOf<List<Track>?>(null)

    fun openAddToPlaylist(tracks: List<Track>) {
        if (!signedIn.value) {
            notice = "Sign in to use playlists"
            return
        }
        playlistPicker = tracks
        loadLibrary(LibrarySection.PLAYLISTS, force = false)
    }

    fun addToPlaylist(card: Card, tracks: List<Track>) {
        val id = card.browseId ?: card.playlistId ?: return
        playlistPicker = null
        viewModelScope.launch {
            io { api.addToPlaylist(id, tracks.map { it.videoId }) }
                .onSuccess { notice = "Added ${songs(tracks.size)} to ${card.title}" }
                .onFailure { notice = describe(it) }
        }
    }

    fun createPlaylist(name: String, tracks: List<Track>) {
        playlistPicker = null
        viewModelScope.launch {
            io { api.createPlaylist(name, tracks.map { it.videoId }) }
                .onSuccess {
                    notice = "Created \"$name\""
                    libPlaylists = null
                    if (tab == Tab.LIBRARY) loadLibrary(LibrarySection.PLAYLISTS, force = true)
                }
                .onFailure { notice = describe(it) }
        }
    }

    /** Saves an album or playlist to the library (or removes it). */
    fun saveToLibrary(page: CollectionPage, save: Boolean) {
        val id = page.playlistId
        if (id == null) {
            notice = "This one can't be saved to the library"
            return
        }
        viewModelScope.launch {
            io { api.savePlaylist(id, save) }
                .onSuccess {
                    notice = if (save) "Saved to your library" else "Removed from your library"
                    libPlaylists = null
                    libAlbums = null
                }
                .onFailure { notice = describe(it) }
        }
    }

    // -------------------------------------------------------------------- import

    val transfer = ImportModel()
    private var importJob: Job? = null

    fun openImport() {
        if (transfer.phase == ImportPhase.DONE || transfer.phase == ImportPhase.INPUT) importReset()
        page = Page.IMPORT
    }

    fun importReset() {
        importJob?.cancel()
        transfer.phase = ImportPhase.INPUT
        transfer.rows = emptyList()
        transfer.error = null
        transfer.note = null
        transfer.createdId = null
        transfer.name = ""
    }

    fun importFromText(text: String, artistFirst: Boolean) {
        val list = Importer.fromLines(text, artistFirst)
        if (list.tracks.isEmpty()) {
            transfer.error = "No songs found in that text."
            return
        }
        beginMatching(list, "Imported playlist")
    }

    fun importFromFile(uri: Uri, fileName: String?) {
        transfer.error = null
        transfer.phase = ImportPhase.READING
        importJob = viewModelScope.launch {
            io {
                val text = getApplication<Application>().contentResolver.openInputStream(uri)?.use {
                    val bytes = it.readBytes()
                    String(bytes, 0, minOf(bytes.size, 8 * 1024 * 1024), Charsets.UTF_8)
                } ?: throw ApiException("Couldn't open that file")
                val name = fileName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
                Importer.fromFileText(text, name) ?: throw ApiException("Couldn't find songs in that file. Use a CSV with title and artist columns, or one \"Artist - Title\" per line.")
            }.onSuccess { beginMatching(it, "Imported playlist") }
                .onFailure {
                    transfer.error = describe(it)
                    transfer.phase = ImportPhase.INPUT
                }
        }
    }

    fun importFromSpotify(link: String) {
        val id = Importer.spotifyPlaylistId(link)
        if (id == null) {
            transfer.error = "That doesn't look like a Spotify playlist link."
            return
        }
        importFromSpotifyId(id)
    }

    fun importFromSpotifyId(id: String) {
        transfer.error = null
        transfer.phase = ImportPhase.READING
        importJob = viewModelScope.launch {
            io {
                val res = container.http.get(Importer.spotifyEmbedUrl(id), mapOf("User-Agent" to io.github.ytmrs.android.core.YtmApi.SIGNED_UA), 20_000)
                if (!res.ok) throw ApiException("Spotify answered HTTP ${res.code}. Is the playlist public?")
                Importer.fromSpotifyEmbed(res.body) ?: throw ApiException("Couldn't read that playlist. It has to be public. You can also import a CSV export.")
            }.onSuccess { beginMatching(it, "Spotify playlist") }
                .onFailure {
                    transfer.error = describe(it)
                    transfer.phase = ImportPhase.INPUT
                }
        }
    }

    private fun beginMatching(list: ImportedList, fallbackName: String) {
        transfer.name = list.name ?: fallbackName
        transfer.note = list.note
        transfer.error = null
        transfer.total = list.tracks.size
        transfer.done = 0
        transfer.phase = ImportPhase.MATCHING
        importJob?.cancel()
        importJob = viewModelScope.launch {
            val n = list.tracks.size
            val matches = arrayOfNulls<Match>(n)
            val finished = AtomicInteger(0)
            val failures = AtomicInteger(0)
            val limit = Semaphore(4)
            coroutineScope {
                list.tracks.mapIndexed { i, t ->
                    async(Dispatchers.IO) {
                        limit.withPermit {
                            matches[i] = try {
                                Matcher.find({ q -> api.search(q, SearchFilter.SONGS).entries.filterIsInstance<Track>() }, t)
                            } catch (e: Exception) {
                                failures.incrementAndGet()
                                null
                            }
                            transfer.done = finished.incrementAndGet()
                        }
                    }
                }.awaitAll()
            }
            transfer.rows = list.tracks.mapIndexed { i, t -> ImportRow(t, matches[i], matches[i]?.sure == true) }
            val failed = failures.get()
            if (failed > 0) {
                transfer.note = listOfNotNull(
                    transfer.note,
                    "$failed searches failed (YouTube may have been busy). Those songs show as not found.",
                ).joinToString("\n")
            }
            transfer.phase = ImportPhase.REVIEW
        }
    }

    fun importSetAll(include: Boolean, onlySure: Boolean) {
        for (r in transfer.rows) {
            r.include = r.match != null && (include && (!onlySure || r.match.sure))
        }
    }

    fun importCreate(name: String) {
        val tracks = transfer.rows.filter { it.include && it.match != null }.map { it.match!!.track }
        if (tracks.isEmpty()) return
        if (!signedIn.value) {
            notice = "Sign in first to create the playlist"
            page = Page.LOGIN
            return
        }
        transfer.phase = ImportPhase.SAVING
        viewModelScope.launch {
            io { api.createPlaylist(name, tracks.map { it.videoId }) }
                .onSuccess {
                    transfer.createdId = it
                    transfer.phase = ImportPhase.DONE
                    libPlaylists = null
                }
                .onFailure {
                    transfer.error = describe(it)
                    transfer.phase = ImportPhase.REVIEW
                }
        }
    }

    // ------------------------------------------------------------------ downloads

    var downloaded by mutableStateOf<List<DownloadedTrack>>(emptyList())
        private set
    var downloadedIds by mutableStateOf<Set<String>>(emptySet())
        private set
    var downloadQueue by mutableStateOf<List<DownloadManager.Item>>(emptyList())
        private set

    var downloadFolder by mutableStateOf(folderLabel(settings.downloadTree))
        private set
    var perListFolders by mutableStateOf(settings.perListFolders)
        private set

    private fun folderLabel(tree: String?): String? {
        if (tree == null) return null
        return try {
            DocumentFile.fromTreeUri(getApplication(), Uri.parse(tree))?.name ?: "Selected folder"
        } catch (e: Exception) {
            "Selected folder"
        }
    }

    fun chooseDownloadFolder(uri: Uri) {
        settings.downloadTree = uri.toString()
        downloadFolder = folderLabel(uri.toString())
    }

    fun updatePerListFolders(on: Boolean) {
        settings.perListFolders = on
        perListFolders = on
    }

    var artistFolders by mutableStateOf(settings.artistFolders)
        private set

    fun updateArtistFolders(on: Boolean) {
        settings.artistFolders = on
        artistFolders = on
    }

    /** An album or playlist, in its own folder (and the artist's, for albums, when that is on). */
    fun downloadCollection(page: CollectionPage) {
        val folder = when {
            !perListFolders -> emptyList()
            page.isAlbum && artistFolders && !page.artist.isNullOrBlank() -> listOf(page.artist, page.title)
            else -> listOf(page.title)
        }
        download(page.tracks, folder)
    }

    /** A list of songs (liked songs, say) in a folder named [name] when folders per list are on. */
    fun downloadList(tracks: List<Track>, name: String) =
        download(tracks, if (perListFolders) listOf(name) else emptyList())

    /** Downloads [tracks] into [folder] (folders inside the chosen one, outermost first). */
    fun download(tracks: List<Track>, folder: List<String> = emptyList()) {
        if (tracks.isEmpty()) return
        if (!downloads.hasFolder()) {
            notice = "Choose where to save downloads first"
            page = Page.SETTINGS
            return
        }
        downloads.enqueue(tracks, folder)
        notice = "Downloading ${songs(tracks.size)}"
    }

    fun removeDownload(videoId: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { downloads.remove(videoId) }
            notice = "Download removed"
        }
    }

    fun cancelDownload(videoId: String) = downloads.cancel(videoId)
    fun cancelAllDownloads() = downloads.cancelAll()
    fun retryDownloads() = downloads.retryFailed()
    fun clearFinishedDownloads() = downloads.clearFinished()

    fun playDownloaded(index: Int) {
        player.play(downloaded.map { it.toTrack() }, index)
    }

    // ------------------------------------------------------------------- export

    /** Writes the playlist's songs as CSV or JSON to the file the person chose. */
    fun exportPlaylist(page: CollectionPage, asJson: Boolean, uri: Uri) {
        viewModelScope.launch {
            io {
                val text = if (asJson) PlaylistExport.json(page) else PlaylistExport.csv(page.tracks)
                getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                    ?: throw ApiException("Couldn't write to that file")
            }
                .onSuccess { notice = "Saved ${songs(page.tracks.size)}" }
                .onFailure { notice = describe(it) }
        }
    }

    // ------------------------------------------------------------------- playback

    fun playCollection(tracks: List<Track>, index: Int) {
        player.play(tracks, index)
    }

    fun shuffleCollection(tracks: List<Track>) {
        player.play(tracks, 0, shuffle = true)
    }

    /** One song, then its radio behind it so the music keeps going. */
    fun playSong(track: Track) {
        player.play(listOf(track))
        viewModelScope.launch {
            io { api.radio(track.videoId) }.onSuccess { radio ->
                // Only if the listener hasn't moved on to something else meanwhile.
                if (player.state.value.mediaId == track.videoId) {
                    player.append(radio.filter { it.videoId != track.videoId })
                }
            }
        }
    }

    fun startRadio(playlistId: String) {
        viewModelScope.launch {
            io { api.radioFromPlaylist(playlistId) }
                .onSuccess { player.play(it) }
                .onFailure { notice = describe(it) }
        }
    }

    // -------------------------------------------------------------------- lyrics

    var lyrics by mutableStateOf<UiState<Lyrics?>>(UiState.Loading)
        private set
    var lyricsMediaId by mutableStateOf<String?>(null)
        private set

    /** Looks lyrics up once the song's length is known (it picks the matching version). */
    fun loadLyrics(mediaId: String, title: String, artist: String, album: String?, durationMs: Long) {
        if (durationMs <= 0 || lyricsMediaId == mediaId) return
        lyricsMediaId = mediaId
        lyrics = UiState.Loading
        viewModelScope.launch {
            io { container.lyricsService.find(mediaId, title, artist, album, (durationMs / 1000).toInt()) }
                .onSuccess { if (lyricsMediaId == mediaId) lyrics = UiState.Ready(it) }
                .onFailure { if (lyricsMediaId == mediaId) lyrics = UiState.Error(describe(it)) }
        }
    }

    // ------------------------------------------------------------------- helpers

    private fun songs(n: Int) = if (n == 1) "1 song" else "$n songs"

    private suspend fun <T> io(block: () -> T): Result<T> =
        withContext(Dispatchers.IO) { runCatching(block) }

    private fun describe(t: Throwable): String = when (t) {
        is PlaybackRefused -> t.reason
        is UnknownHostException -> "No internet connection"
        else -> t.message ?: "Something went wrong"
    }

    // Last in the class: the collectors below touch state declared above, and members
    // are initialised in order.
    init {
        loadHome()
        if (signedIn.value) {
            startRotation()
            viewModelScope.launch {
                io { api.likedSongs() }.onSuccess { songs -> likedIds.addAll(songs.map { it.videoId }) }
            }
        }
        viewModelScope.launch {
            signedIn.collect { if (!it) clearAccountState() }
        }
        viewModelScope.launch {
            downloads.store.items.collect { list ->
                downloaded = list
                downloadedIds = list.map { it.videoId }.toSet()
            }
        }
        viewModelScope.launch {
            downloads.queue.collect { downloadQueue = it }
        }
    }

    override fun onCleared() {
        player.release()
        super.onCleared()
    }
}
