package io.github.ytmrs.android

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.ytmrs.android.core.ArtistPage
import io.github.ytmrs.android.core.Card
import io.github.ytmrs.android.core.CardKind
import io.github.ytmrs.android.core.CollectionPage
import io.github.ytmrs.android.core.Entry
import io.github.ytmrs.android.core.Lyrics
import io.github.ytmrs.android.core.PlaybackRefused
import io.github.ytmrs.android.core.SearchFilter
import io.github.ytmrs.android.core.Shelf
import io.github.ytmrs.android.core.Track
import io.github.ytmrs.android.playback.PlayerController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.UnknownHostException

enum class Tab { HOME, SEARCH }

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

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val container = (app as YtmApplication).container
    private val api = container.api
    val player = PlayerController(app)

    // ---------------------------------------------------------------- navigation

    var tab by mutableStateOf(Tab.HOME)
    val stack = mutableStateListOf<Screen>()
    var showAbout by mutableStateOf(false)

    fun selectTab(t: Tab) {
        tab = t
        stack.clear()
        showAbout = false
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
            CardKind.SONG -> io.github.ytmrs.android.core.Parsers.cardToTrack(card)?.let { playSong(it) }
        }
    }

    fun openCollection(id: String, title: String) {
        showAbout = false
        val screen = Screen.CollectionScreen(id, title)
        stack.add(screen)
        load(screen)
    }

    fun openArtist(id: String, title: String) {
        showAbout = false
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

    // ---------------------------------------------------------------------- home

    var home by mutableStateOf<UiState<List<Shelf>>>(UiState.Loading)
        private set
    var homeHasMore by mutableStateOf(false)
        private set
    private var homeToken: String? = null
    private var homeBusy = false

    init {
        loadHome()
    }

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
                .onSuccess { page ->
                    val current = (home as? UiState.Ready)?.data.orEmpty()
                    home = UiState.Ready(current + page.shelves)
                    homeToken = page.continuation
                    homeHasMore = page.continuation != null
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

    fun selectFilter(f: SearchFilter) {
        filter = f
        if (query.isNotBlank()) runSearch()
    }

    fun runSearch() {
        val q = query.trim()
        if (q.isEmpty()) return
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
                .onSuccess { page ->
                    val current = (search as? UiState.Ready)?.data.orEmpty()
                    search = UiState.Ready(current + page.entries)
                    searchToken = page.continuation
                    searchHasMore = page.continuation != null
                }
                .onFailure { searchHasMore = false }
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

    var notice by mutableStateOf<String?>(null)

    // -------------------------------------------------------------------- lyrics

    var lyrics by mutableStateOf<UiState<Lyrics?>>(UiState.Loading)
        private set
    var lyricsMediaId by mutableStateOf<String?>(null)
        private set

    /** Looks lyrics up once the song's length is known (it picks the matching version). */
    fun loadLyrics(mediaId: String, title: String, artist: String, durationMs: Long) {
        if (durationMs <= 0 || lyricsMediaId == mediaId) return
        lyricsMediaId = mediaId
        lyrics = UiState.Loading
        viewModelScope.launch {
            io { container.lyrics.find(title, artist, (durationMs / 1000).toInt()) }
                .onSuccess { if (lyricsMediaId == mediaId) lyrics = UiState.Ready(it) }
                .onFailure { if (lyricsMediaId == mediaId) lyrics = UiState.Error(describe(it)) }
        }
    }

    // ------------------------------------------------------------------- helpers

    private suspend fun <T> io(block: () -> T): Result<T> =
        withContext(Dispatchers.IO) { runCatching(block) }

    private fun describe(t: Throwable): String = when (t) {
        is PlaybackRefused -> t.reason
        is UnknownHostException -> "No internet connection"
        else -> t.message ?: "Something went wrong"
    }

    override fun onCleared() {
        player.release()
        super.onCleared()
    }
}
