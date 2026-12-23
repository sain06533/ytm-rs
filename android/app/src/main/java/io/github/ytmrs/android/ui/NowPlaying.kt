package io.github.ytmrs.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import coil.compose.AsyncImage
import io.github.ytmrs.android.AppViewModel
import io.github.ytmrs.android.R
import io.github.ytmrs.android.UiState
import io.github.ytmrs.android.core.Lrc
import io.github.ytmrs.android.core.Lyrics
import io.github.ytmrs.android.core.Track
import io.github.ytmrs.android.playback.PlayerState

/** The small bar above the navigation: tap to open the player. */
@Composable
fun MiniPlayer(state: PlayerState, onOpen: () -> Unit, onToggle: () -> Unit) {
    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Column {
            val fraction = if (state.durationMs > 0) (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().height(2.dp))
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(state.artwork, 44.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(state.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        state.artist,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (state.isBuffering && !state.isPlaying) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                IconButton(onClick = onToggle) {
                    Icon(
                        painterResource(if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                        contentDescription = if (state.isPlaying) "Pause" else "Play",
                    )
                }
            }
        }
    }
}

@Composable
fun NowPlayingScreen(vm: AppViewModel, state: PlayerState, onClose: () -> Unit) {
    // 0 artwork, 1 lyrics, 2 queue
    var panel by rememberSaveable { mutableStateOf(0) }
    var drag by remember { mutableStateOf<Float?>(null) }

    val mediaId = state.mediaId
    LaunchedEffect(mediaId, state.durationMs > 0) {
        if (mediaId != null) vm.loadLyrics(mediaId, state.title, state.artist, state.album, state.durationMs)
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(painterResource(R.drawable.ic_expand_more), contentDescription = "Close player")
                }
                Spacer(Modifier.weight(1f))
                FilterChip(selected = panel == 0, onClick = { panel = 0 }, label = { Text("Song") })
                Spacer(Modifier.width(6.dp))
                FilterChip(selected = panel == 1, onClick = { panel = 1 }, label = { Text("Lyrics") })
                Spacer(Modifier.width(6.dp))
                FilterChip(selected = panel == 2, onClick = { panel = 2 }, label = { Text("Queue") })
            }

            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                when (panel) {
                    0 -> AsyncImage(
                        model = state.artwork,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    )
                    1 -> LyricsPanel(vm, state)
                    else -> QueuePanel(vm, state)
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        state.title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        state.artist,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (mediaId != null) {
                    val liked = mediaId in vm.likedIds
                    IconButton(onClick = { vm.toggleLike(mediaId) }) {
                        Icon(
                            painterResource(if (liked) R.drawable.ic_heart else R.drawable.ic_heart_outline),
                            contentDescription = if (liked) "Remove like" else "Like",
                            tint = if (liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    TrackMenu(
                        vm,
                        player = state,
                        track = Track(mediaId, state.title, state.artist.split(", ").filter { it.isNotEmpty() }, null, null, state.artwork),
                    )
                }
            }
            state.error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            val duration = state.durationMs.coerceAtLeast(1)
            val shown = drag ?: (state.positionMs.toFloat() / duration).coerceIn(0f, 1f)
            Slider(
                value = shown,
                onValueChange = { drag = it },
                onValueChangeFinished = {
                    drag?.let { vm.player.seekTo((it * duration).toLong()) }
                    drag = null
                },
                enabled = state.durationMs > 0,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatTime((shown * duration).toLong()), style = MaterialTheme.typography.bodySmall)
                Text(formatTime(state.durationMs), style = MaterialTheme.typography.bodySmall)
            }

            Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { vm.player.toggleShuffle() }) {
                    Icon(
                        painterResource(R.drawable.ic_shuffle),
                        contentDescription = "Shuffle",
                        tint = if (state.shuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                }
                IconButton(onClick = { vm.player.previous() }) {
                    Icon(painterResource(R.drawable.ic_skip_prev), contentDescription = "Previous", modifier = Modifier.size(32.dp))
                }
                FilledIconButton(onClick = { vm.player.togglePlay() }, modifier = Modifier.size(64.dp)) {
                    if (state.isBuffering && !state.isPlaying) {
                        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp, color = MaterialTheme.colorScheme.onPrimary)
                    } else {
                        Icon(
                            painterResource(if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                            contentDescription = if (state.isPlaying) "Pause" else "Play",
                            modifier = Modifier.size(36.dp),
                        )
                    }
                }
                IconButton(onClick = { vm.player.next() }) {
                    Icon(painterResource(R.drawable.ic_skip_next), contentDescription = "Next", modifier = Modifier.size(32.dp))
                }
                IconButton(onClick = { vm.player.cycleRepeat() }) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painterResource(R.drawable.ic_repeat),
                            contentDescription = "Repeat",
                            tint = if (state.repeatMode != Player.REPEAT_MODE_OFF) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                        if (state.repeatMode == Player.REPEAT_MODE_ONE) {
                            Text("1", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricsPanel(vm: AppViewModel, state: PlayerState) {
    val loadedForThisSong = vm.lyricsMediaId == state.mediaId
    val result: UiState<Lyrics?> = if (loadedForThisSong) vm.lyrics else UiState.Loading
    when (result) {
        is UiState.Loading -> CircularProgressIndicator()
        is UiState.Error -> Text(
            "Couldn't load lyrics: ${result.message}",
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        is UiState.Ready -> {
            val lyrics = result.data
            if (lyrics == null || lyrics.lines.isEmpty()) {
                Text("No lyrics found for this song", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f)) { LyricLines(vm, lyrics, state.positionMs) }
                    lyrics.source?.let {
                        Text(
                            "Lyrics: $it",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricLines(vm: AppViewModel, lyrics: Lyrics, positionMs: Long) {
    val listState = rememberLazyListState()
    val current = if (lyrics.synced) Lrc.currentIndex(lyrics.lines, positionMs) else -1
    LaunchedEffect(current) {
        if (current >= 0) listState.animateScrollToItem((current - 2).coerceAtLeast(0))
    }
    LazyColumn(Modifier.fillMaxSize(), state = listState) {
        itemsIndexed(lyrics.lines) { index, line ->
            val isCurrent = index == current
            Text(
                line.text.ifEmpty { "♪" },
                style = if (isCurrent) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (isCurrent || !lyrics.synced) 1f else 0.6f)
                    .clickable(enabled = lyrics.synced) { vm.player.seekTo(line.startMs) }
                    .padding(vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun QueuePanel(vm: AppViewModel, state: PlayerState) {
    val listState = rememberLazyListState()
    LaunchedEffect(state.currentIndex) {
        if (state.currentIndex >= 0) listState.scrollToItem(state.currentIndex)
    }
    LazyColumn(Modifier.fillMaxSize(), state = listState) {
        itemsIndexed(state.queue) { index, entry ->
            val isCurrent = index == state.currentIndex
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { vm.player.skipTo(index) }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(entry.artwork, 44.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        entry.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        entry.artist,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
