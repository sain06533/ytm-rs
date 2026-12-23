package io.github.ytmrs.android.ui

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ytmrs.android.AppViewModel
import io.github.ytmrs.android.LibrarySection
import io.github.ytmrs.android.Page
import io.github.ytmrs.android.R
import io.github.ytmrs.android.UiState
import io.github.ytmrs.android.core.Card

@Composable
fun LibraryScreen(vm: AppViewModel, currentId: String?) {
    val signedIn by vm.signedIn.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = { vm.page = Page.DOWNLOADS }) {
                Icon(painterResource(R.drawable.ic_download), contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Downloads")
            }
            OutlinedButton(onClick = { vm.openImport() }) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Import playlist")
            }
        }
        if (!signedIn) {
            SignInPrompt(vm)
        } else {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(LibrarySection.entries.toList()) { s ->
                    FilterChip(
                        selected = vm.librarySection == s,
                        onClick = { vm.selectLibrarySection(s) },
                        label = { Text(s.label) },
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            when (vm.librarySection) {
                LibrarySection.PLAYLISTS -> CardList(vm.libPlaylists, onRetry = { vm.loadLibrary(LibrarySection.PLAYLISTS, true) }, vm)
                LibrarySection.ALBUMS -> CardList(vm.libAlbums, onRetry = { vm.loadLibrary(LibrarySection.ALBUMS, true) }, vm)
                LibrarySection.ARTISTS -> CardList(vm.libArtists, onRetry = { vm.loadLibrary(LibrarySection.ARTISTS, true) }, vm)
                LibrarySection.SONGS -> LikedSongs(vm, currentId)
            }
        }
    }
}

@Composable
fun SignInPrompt(vm: AppViewModel) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            "Sign in to see your playlists, albums, artists and liked songs, to create playlists, and to get recommendations on Home.",
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyLarge,
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = { vm.page = Page.LOGIN }) { Text("Sign in with Google") }
    }
}

@Composable
private fun CardList(state: UiState<List<Card>>?, onRetry: () -> Unit, vm: AppViewModel) {
    when (state) {
        null, is UiState.Loading -> LoadingBox()
        is UiState.Error -> ErrorBox(state.message, onRetry)
        is UiState.Ready -> {
            if (state.data.isEmpty()) {
                Text("Nothing here yet", modifier = Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(state.data) { card -> CardRow(card) { vm.openCard(card) } }
                }
            }
        }
    }
}

@Composable
private fun LikedSongs(vm: AppViewModel, currentId: String?) {
    when (val state = vm.libSongs) {
        null, is UiState.Loading -> LoadingBox()
        is UiState.Error -> ErrorBox(state.message, onRetry = { vm.loadLibrary(LibrarySection.SONGS, true) })
        is UiState.Ready -> {
            val songs = state.data
            LazyColumn(Modifier.fillMaxSize()) {
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(onClick = { vm.playCollection(songs, 0) }, enabled = songs.isNotEmpty()) { Text("Play") }
                        OutlinedButton(onClick = { vm.shuffleCollection(songs) }, enabled = songs.isNotEmpty()) { Text("Shuffle") }
                        OutlinedButton(onClick = { vm.downloadList(songs, "Liked songs") }, enabled = songs.isNotEmpty()) { Text("Download all") }
                    }
                }
                itemsIndexed(songs) { index, track ->
                    TrackRow(track, track.videoId == currentId, vm) { vm.playCollection(songs, index) }
                }
            }
        }
    }
}
