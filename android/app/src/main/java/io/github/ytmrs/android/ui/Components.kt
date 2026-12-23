package io.github.ytmrs.android.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ytmrs.android.AppViewModel
import io.github.ytmrs.android.R
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import io.github.ytmrs.android.core.Card
import io.github.ytmrs.android.core.CardKind
import io.github.ytmrs.android.core.Shelf
import io.github.ytmrs.android.core.Track

@Composable
fun Cover(url: String?, size: Dp, modifier: Modifier = Modifier, round: Boolean = false) {
    AsyncImage(
        model = url,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(size)
            .clip(if (round) CircleShape else RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    )
}

@Composable
fun Tile(title: String, subtitle: String, thumb: String?, round: Boolean, onClick: () -> Unit) {
    Column(
        Modifier
            .width(144.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(6.dp),
    ) {
        Cover(thumb, 132.dp, round = round)
        Spacer(Modifier.height(6.dp))
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
        if (subtitle.isNotEmpty()) {
            Text(
                subtitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 6.dp),
    )
}

@Composable
fun ShelfRow(shelf: Shelf, onTrack: (Track) -> Unit, onCard: (Card) -> Unit) {
    Column {
        SectionTitle(shelf.title)
        LazyRow(contentPadding = PaddingValues(horizontal = 10.dp)) {
            items(shelf.entries) { entry ->
                when (entry) {
                    is Track -> Tile(entry.title, entry.artistLine, entry.thumb, false) { onTrack(entry) }
                    is Card -> Tile(entry.title, entry.subtitle, entry.thumb, entry.kind == CardKind.ARTIST) { onCard(entry) }
                }
            }
        }
    }
}

@Composable
fun TrackRow(track: Track, current: Boolean, vm: AppViewModel?, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(track.thumb, 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
                color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                listOfNotNull(track.artistLine.ifEmpty { null }, track.album).joinToString(" • "),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        track.durationSec?.let {
            Spacer(Modifier.width(8.dp))
            Text(formatTime(it * 1000L), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (vm != null) TrackMenu(vm, track)
    }
}

/** The "more" button of a song: queue, like, playlists, download. */
@Composable
fun TrackMenu(vm: AppViewModel, track: Track, player: io.github.ytmrs.android.playback.PlayerState? = null) {
    var open by remember { mutableStateOf(false) }
    var showTimer by remember { mutableStateOf(false) }
    var showInfo by remember { mutableStateOf(false) }
    if (showTimer && player != null) SleepTimerDialog(vm, player) { showTimer = false }
    if (showInfo && player != null) SongInfoDialog(player, vm.downloadedIds.contains(track.videoId)) { showInfo = false }
    val signedIn by vm.signedIn.collectAsStateWithLifecycle()
    Box {
        IconButton(onClick = { open = true }) {
            Icon(painterResource(R.drawable.ic_more), contentDescription = "More")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (player != null) {
                DropdownMenuItem(
                    text = { Text(if (player.sleepAt > 0 || player.sleepAtSongEnd) "Sleep timer (on)" else "Sleep timer") },
                    onClick = { open = false; showTimer = true },
                )
                DropdownMenuItem(text = { Text("Song info") }, onClick = { open = false; showInfo = true })
            } else {
                DropdownMenuItem(text = { Text("Play next") }, onClick = { open = false; vm.player.playNext(track) })
            }
            if (player == null) {
                DropdownMenuItem(text = { Text("Add to queue") }, onClick = { open = false; vm.player.enqueue(track) })
            }
            if (signedIn) {
                val liked = track.videoId in vm.likedIds
                DropdownMenuItem(
                    text = { Text(if (liked) "Remove like" else "Like") },
                    onClick = { open = false; vm.toggleLike(track.videoId) },
                )
                DropdownMenuItem(text = { Text("Add to playlist…") }, onClick = { open = false; vm.openAddToPlaylist(listOf(track)) })
            }
            if (track.videoId in vm.downloadedIds) {
                DropdownMenuItem(text = { Text("Remove download") }, onClick = { open = false; vm.removeDownload(track.videoId) })
            } else {
                DropdownMenuItem(text = { Text("Download") }, onClick = { open = false; vm.download(listOf(track)) })
            }
        }
    }
}

@Composable
fun CardRow(card: Card, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(card.thumb, 56.dp, round = card.kind == CardKind.ARTIST)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(card.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            Text(
                card.subtitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun LoadingBox(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@Composable
fun ErrorBox(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(message, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(12.dp))
        Button(onClick = onRetry) { Text("Try again") }
    }
}

fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}


/** "Export" for a playlist or album: its songs as a CSV or JSON file, saved where the person picks. */
@Composable
fun ExportMenu(vm: AppViewModel, page: io.github.ytmrs.android.core.CollectionPage) {
    var open by remember { mutableStateOf(false) }
    val name = io.github.ytmrs.android.core.DownloadNames.sanitize(page.title)
    val csv = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri -> if (uri != null) vm.exportPlaylist(page, asJson = false, uri = uri) }
    val json = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> if (uri != null) vm.exportPlaylist(page, asJson = true, uri = uri) }
    Box {
        androidx.compose.material3.TextButton(onClick = { open = true }, enabled = page.tracks.isNotEmpty()) { Text("Export") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("As CSV") }, onClick = { open = false; csv.launch("$name.csv") })
            DropdownMenuItem(text = { Text("As JSON") }, onClick = { open = false; json.launch("$name.json") })
        }
    }
}
