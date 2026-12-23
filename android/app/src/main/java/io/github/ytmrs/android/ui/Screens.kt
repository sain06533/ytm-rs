package io.github.ytmrs.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ytmrs.android.AppViewModel
import io.github.ytmrs.android.BuildConfig
import io.github.ytmrs.android.R
import io.github.ytmrs.android.Screen
import io.github.ytmrs.android.UiState
import io.github.ytmrs.android.core.Card
import io.github.ytmrs.android.core.PlaylistExport
import io.github.ytmrs.android.core.SearchFilter
import io.github.ytmrs.android.core.Track

@Composable
fun HomeScreen(vm: AppViewModel, currentId: String?) {
    when (val s = vm.home) {
        is UiState.Loading -> LoadingBox()
        is UiState.Error -> ErrorBox(s.message, onRetry = { vm.loadHome() })
        is UiState.Ready -> LazyColumn(Modifier.fillMaxSize()) {
            items(s.data) { shelf ->
                ShelfRow(shelf, onTrack = { vm.playSong(it) }, onCard = { vm.openCard(it) })
            }
            if (vm.homeHasMore) {
                item {
                    LaunchedEffect(Unit) { vm.homeMore() }
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            }
        }
    }
}

@Composable
fun SearchScreen(vm: AppViewModel, currentId: String?) {
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = vm.query,
            onValueChange = { vm.onQueryChanged(it) },
            singleLine = true,
            placeholder = { Text("Search or paste a link") },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
            trailingIcon = {
                if (vm.query.isNotEmpty()) {
                    IconButton(onClick = { vm.onQueryChanged("") }) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = "Clear")
                    }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                vm.runSearch()
                focus.clearFocus()
            }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(SearchFilter.entries.toList()) { f ->
                FilterChip(
                    selected = vm.filter == f,
                    onClick = { vm.selectFilter(f) },
                    label = { Text(f.label) },
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        if (vm.suggestions.isNotEmpty()) {
            LazyColumn(Modifier.fillMaxSize()) {
                items(vm.suggestions) { text ->
                    Text(
                        text,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { vm.pickSuggestion(text) }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                    )
                }
            }
            return@Column
        }
        when (val s = vm.search) {
            null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Find songs, albums, artists and playlists, or paste a link", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            is UiState.Loading -> LoadingBox()
            is UiState.Error -> ErrorBox(s.message, onRetry = { vm.runSearch() })
            is UiState.Ready -> {
                if (s.data.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("No results") }
                } else {
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(s.data) { entry ->
                            when (entry) {
                                is Track -> TrackRow(entry, entry.videoId == currentId, vm) { vm.playSong(entry) }
                                is Card -> CardRow(entry) { vm.openCard(entry) }
                            }
                        }
                        if (vm.searchHasMore) {
                            item {
                                LaunchedEffect(s.data.size) { vm.searchMore() }
                                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CollectionScreen(vm: AppViewModel, screen: Screen.CollectionScreen, currentId: String?) {
    when (val s = screen.state) {
        is UiState.Loading -> LoadingBox()
        is UiState.Error -> ErrorBox(s.message, onRetry = { vm.load(screen) })
        is UiState.Ready -> {
            val page = s.data
            LazyColumn(Modifier.fillMaxSize()) {
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Cover(page.thumb, 200.dp)
                        Spacer(Modifier.height(12.dp))
                        Text(
                            page.title,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                        )
                        if (page.subtitle.isNotEmpty()) {
                            Text(
                                page.subtitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(onClick = { vm.playCollection(page.tracks, 0) }, enabled = page.tracks.isNotEmpty()) {
                                Icon(painterResource(R.drawable.ic_play), contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Play")
                            }
                            OutlinedButton(onClick = { vm.shuffleCollection(page.tracks) }, enabled = page.tracks.isNotEmpty()) {
                                Icon(painterResource(R.drawable.ic_shuffle), contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Shuffle")
                            }
                        }
                        PlaylistExport.totalTime(page.tracks)?.let { total ->
                            Text(
                                "${page.tracks.size} songs • $total",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        val signedIn by vm.signedIn.collectAsStateWithLifecycle()
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { vm.downloadCollection(page) }, enabled = page.tracks.isNotEmpty()) {
                                Icon(painterResource(R.drawable.ic_download), contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text("Download")
                            }
                            if (signedIn) {
                                TextButton(onClick = { vm.openAddToPlaylist(page.tracks) }, enabled = page.tracks.isNotEmpty()) {
                                    Text("Add to playlist")
                                }
                                if (page.playlistId != null && page.playlistId != "LM") {
                                    TextButton(onClick = { vm.saveToLibrary(page, true) }) { Text("Save") }
                                }
                            }
                            ExportMenu(vm, page)
                        }
                        page.description?.let {
                            Spacer(Modifier.height(12.dp))
                            Text(
                                it,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                itemsIndexed(page.tracks) { index, track ->
                    TrackRow(track, track.videoId == currentId, vm) { vm.playCollection(page.tracks, index) }
                }
            }
        }
    }
}

@Composable
fun ArtistScreen(vm: AppViewModel, screen: Screen.ArtistScreen, currentId: String?) {
    when (val s = screen.state) {
        is UiState.Loading -> LoadingBox()
        is UiState.Error -> ErrorBox(s.message, onRetry = { vm.load(screen) })
        is UiState.Ready -> {
            val page = s.data
            LazyColumn(Modifier.fillMaxSize()) {
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Cover(page.thumb, 160.dp, round = true)
                        Spacer(Modifier.height(12.dp))
                        Text(
                            page.name,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(onClick = { vm.playCollection(page.top, 0) }, enabled = page.top.isNotEmpty()) {
                                Icon(painterResource(R.drawable.ic_play), contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Play")
                            }
                            page.radioPlaylistId?.let { id ->
                                OutlinedButton(onClick = { vm.startRadio(id) }) { Text("Radio") }
                            }
                        }
                    }
                }
                if (page.top.isNotEmpty()) {
                    item { SectionTitle("Top songs") }
                    itemsIndexed(page.top) { index, track ->
                        TrackRow(track, track.videoId == currentId, vm) { vm.playCollection(page.top, index) }
                    }
                }
                items(page.shelves) { shelf ->
                    ShelfRow(shelf, onTrack = { vm.playSong(it) }, onCard = { vm.openCard(it) })
                }
            }
        }
    }
}

@Composable
fun AboutScreen() {
    val uri = LocalUriHandler.current
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
    ) {
        Text("ytm-android", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(
            "Version ${BuildConfig.VERSION_NAME}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            "An unofficial, open-source YouTube Music player for Android.",
            style = MaterialTheme.typography.bodyLarge,
        )

        SectionHeading("Credits")
        Text(
            "This app is an Android port of ytm-rs, the native YouTube Music desktop client written " +
                "in Rust by grapedjuice (the desktop app is now called Aeri, aerimusic.app). The way it talks to YouTube Music (the API requests, the " +
                "stream clients, the parsing, the lyrics matching) follows their work, and this " +
                "project would not exist without it. Thank you!",
            style = MaterialTheme.typography.bodyMedium,
        )
        TextButton(onClick = { uri.openUri("https://github.com/grapedjuice/ytm-rs") }) {
            Text("github.com/grapedjuice/ytm-rs")
        }
        TextButton(onClick = { uri.openUri("https://aerimusic.app") }) {
            Text("aerimusic.app")
        }

        SectionHeading("Also thanks to")
        Text(
            "yt-dlp, whose client definitions ytm-rs and this app mirror.\n" +
                "LRCLib (lrclib.net), Aeri's lyrics service and its providers for synced lyrics.\n" +
                "AndroidX Media3, Jetpack Compose, OkHttp and Coil.",
            style = MaterialTheme.typography.bodyMedium,
        )

        SectionHeading("License")
        Text(
            "Free software under the GNU General Public License v3.0, like the project it is " +
                "based on. You may study, change and share it under the same terms.",
            style = MaterialTheme.typography.bodyMedium,
        )
        TextButton(onClick = { uri.openUri("https://www.gnu.org/licenses/gpl-3.0.html") }) {
            Text("gnu.org/licenses/gpl-3.0")
        }

        SectionHeading("Disclaimer")
        Text(
            "Not affiliated with, endorsed by or sponsored by YouTube or Google. It uses YouTube " +
                "Music's non-public web API, which can change without notice. Use it in line with " +
                "YouTube's Terms of Service.",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun SectionHeading(text: String) {
    Spacer(Modifier.height(20.dp))
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.height(4.dp))
}
