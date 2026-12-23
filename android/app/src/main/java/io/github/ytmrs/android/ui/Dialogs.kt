package io.github.ytmrs.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ytmrs.android.AppViewModel
import io.github.ytmrs.android.LibrarySection
import io.github.ytmrs.android.UiState
import io.github.ytmrs.android.core.Track

/** Choose a playlist (or make a new one) for [tracks]. */
@Composable
fun AddToPlaylistDialog(vm: AppViewModel, tracks: List<Track>) {
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { vm.playlistPicker = null },
        title = { Text(if (tracks.size == 1) "Add to playlist" else "Add ${tracks.size} songs to playlist") },
        text = {
            if (creating) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("Playlist name") },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                when (val s = vm.libPlaylists) {
                    null, is UiState.Loading -> CircularProgressIndicator()
                    is UiState.Error -> Column {
                        Text(s.message, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { vm.loadLibrary(LibrarySection.PLAYLISTS, true) }) { Text("Try again") }
                    }
                    is UiState.Ready -> LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        item {
                            Text(
                                "New playlist…",
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.fillMaxWidth().clickable { creating = true }.padding(vertical = 12.dp),
                            )
                        }
                        // "Your Likes" can't be added to like this.
                        items(s.data.filter { it.browseId != "VLLM" }) { card ->
                            Text(
                                card.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth().clickable { vm.addToPlaylist(card, tracks) }.padding(vertical = 12.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (creating) {
                TextButton(onClick = { vm.createPlaylist(name, tracks) }, enabled = name.isNotBlank()) { Text("Create") }
            }
        },
        dismissButton = {
            TextButton(onClick = { if (creating) creating = false else vm.playlistPicker = null }) {
                Text(if (creating) "Back" else "Cancel")
            }
        },
    )
}


/** Pause playback after a while, or when the song ends. */
@Composable
fun SleepTimerDialog(vm: AppViewModel, player: io.github.ytmrs.android.playback.PlayerState, onClose: () -> Unit) {
    val on = player.sleepAt > 0 || player.sleepAtSongEnd
    val left = if (player.sleepAt > 0) ((player.sleepAt - System.currentTimeMillis()) / 60_000 + 1).coerceAtLeast(1) else 0
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Sleep timer") },
        text = {
            Column {
                if (on) {
                    Text(
                        if (player.sleepAtSongEnd) "Pausing when this song ends." else "Pausing in about $left min.",
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                for (min in listOf(15, 30, 45, 60)) {
                    Text(
                        "$min minutes",
                        modifier = Modifier.fillMaxWidth().clickable { vm.player.setSleepTimer(min); onClose() }.padding(vertical = 12.dp),
                    )
                }
                Text(
                    "At the end of this song",
                    modifier = Modifier.fillMaxWidth().clickable { vm.player.sleepAtEndOfSong(true); onClose() }.padding(vertical = 12.dp),
                )
            }
        },
        confirmButton = {
            if (on) TextButton(onClick = { vm.player.setSleepTimer(null); vm.player.sleepAtEndOfSong(false); onClose() }) { Text("Turn off") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}

/** What is playing and how it is being decoded. */
@Composable
fun SongInfoDialog(player: io.github.ytmrs.android.playback.PlayerState, downloaded: Boolean, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Song info") },
        text = {
            Column {
                InfoLine("Title", player.title)
                InfoLine("Artist", player.artist)
                player.album?.let { InfoLine("Album", it) }
                if (player.durationMs > 0) InfoLine("Length", formatTime(player.durationMs))
                InfoLine("Audio", player.audioInfo ?: "Not known yet")
                InfoLine("Source", if (downloaded) "Downloaded file" else "Streamed from YouTube Music")
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}

@Composable
private fun InfoLine(label: String, value: String) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
