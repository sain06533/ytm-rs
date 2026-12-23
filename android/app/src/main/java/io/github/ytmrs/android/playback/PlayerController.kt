package io.github.ytmrs.android.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import io.github.ytmrs.android.core.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class QueueEntry(val mediaId: String, val title: String, val artist: String, val artwork: String?)

data class PlayerState(
    val connected: Boolean = false,
    val mediaId: String? = null,
    val title: String = "",
    val artist: String = "",
    val artwork: String? = null,
    val album: String? = null,
    /** What the player is decoding, e.g. "Opus, 130 kbps" (null until it knows). */
    val audioInfo: String? = null,
    /** When the sleep timer pauses playback (epoch millis), or 0 when none is set. */
    val sleepAt: Long = 0,
    /** Pause when the song that is playing ends. */
    val sleepAtSongEnd: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val queue: List<QueueEntry> = emptyList(),
    val currentIndex: Int = -1,
    val error: String? = null,
)

fun Track.toMediaItem(): MediaItem = MediaItem.Builder()
    .setMediaId(videoId)
    .setUri("ytm://audio/$videoId")
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artistLine)
            .setAlbumTitle(album)
            .setArtworkUri(thumb?.let { Uri.parse(it) })
            .build(),
    )
    .build()

/** The UI's handle on the playback service: commands in, [PlayerState] out. */
class PlayerController(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    private var controller: MediaController? = null
    private val pending = ArrayList<(MediaController) -> Unit>()
    private var lastError: String? = null
    private var sleepAt = 0L
    private var sleepAtSongEnd = false
    private var sleepJob: kotlinx.coroutines.Job? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            publish()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            lastError = null
            // "At the end of this song": the next one has just started, so pause it.
            if (sleepAtSongEnd && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                sleepAtSongEnd = false
                controller?.pause()
                publish()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            // The service retries and falls back on its own; this is only what the screen says.
            lastError = "Couldn't play this song (${error.errorCodeName})"
            publish()
        }
    }

    init {
        val token = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
        val future = MediaController.Builder(appContext, token).buildAsync()
        future.addListener({
            try {
                val c = future.get()
                controller = c
                c.addListener(listener)
                pending.forEach { it(c) }
                pending.clear()
                publish()
            } catch (e: Exception) {
                lastError = "Couldn't start the player: ${e.message}"
                _state.update { it.copy(error = lastError) }
            }
        }, ContextCompat.getMainExecutor(appContext))

        // Position isn't an event, so it's polled while something is playing.
        scope.launch {
            while (isActive) {
                delay(300)
                val c = controller ?: continue
                if (c.isPlaying || c.playbackState == Player.STATE_BUFFERING) {
                    val duration = if (c.duration == C.TIME_UNSET) 0L else c.duration
                    _state.update { it.copy(positionMs = c.currentPosition.coerceAtLeast(0), durationMs = duration) }
                }
            }
        }
    }

    private fun withController(block: (MediaController) -> Unit) {
        val c = controller
        if (c != null) block(c) else pending.add(block)
    }

    private fun publish() {
        val c = controller ?: return
        val item = c.currentMediaItem
        val md = item?.mediaMetadata
        val queue = ArrayList<QueueEntry>(c.mediaItemCount)
        for (i in 0 until c.mediaItemCount) {
            val m = c.getMediaItemAt(i)
            queue.add(
                QueueEntry(
                    m.mediaId,
                    m.mediaMetadata.title?.toString().orEmpty(),
                    m.mediaMetadata.artist?.toString().orEmpty(),
                    m.mediaMetadata.artworkUri?.toString(),
                ),
            )
        }
        _state.value = PlayerState(
            connected = true,
            mediaId = item?.mediaId,
            title = md?.title?.toString().orEmpty(),
            artist = md?.artist?.toString().orEmpty(),
            artwork = md?.artworkUri?.toString(),
            album = md?.albumTitle?.toString(),
            audioInfo = audioInfo(c),
            sleepAt = sleepAt,
            sleepAtSongEnd = sleepAtSongEnd,
            isPlaying = c.isPlaying,
            isBuffering = c.playbackState == Player.STATE_BUFFERING,
            positionMs = c.currentPosition.coerceAtLeast(0),
            durationMs = if (c.duration == C.TIME_UNSET) 0L else c.duration,
            shuffle = c.shuffleModeEnabled,
            repeatMode = c.repeatMode,
            queue = queue,
            currentIndex = c.currentMediaItemIndex,
            error = lastError,
        )
    }

    /** The codec and bitrate of the audio being decoded, as the player reports them. */
    private fun audioInfo(c: MediaController): String? {
        val group = c.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected } ?: return null
        val f = group.getTrackFormat(0)
        val codec = when (f.sampleMimeType) {
            MimeTypes.AUDIO_OPUS -> "Opus"
            MimeTypes.AUDIO_AAC -> "AAC"
            MimeTypes.AUDIO_VORBIS -> "Vorbis"
            MimeTypes.AUDIO_FLAC -> "FLAC"
            MimeTypes.AUDIO_MPEG -> "MP3"
            else -> f.sampleMimeType?.removePrefix("audio/")
        }
        val kbps = if (f.bitrate > 0) "${f.bitrate / 1000} kbps" else null
        val hz = if (f.sampleRate > 0) "${f.sampleRate / 1000.0} kHz".replace(".0 ", " ") else null
        return listOfNotNull(codec, kbps, hz).joinToString(", ").ifEmpty { null }
    }

    /** Pauses playback after [minutes] (null clears the timer). */
    fun setSleepTimer(minutes: Int?) {
        sleepJob?.cancel()
        sleepAtSongEnd = false
        sleepAt = if (minutes == null) 0L else System.currentTimeMillis() + minutes * 60_000L
        if (minutes != null) {
            sleepJob = scope.launch {
                delay(minutes * 60_000L)
                controller?.pause()
                sleepAt = 0L
                publish()
            }
        }
        publish()
    }

    /** Pauses when the song that is playing ends. */
    fun sleepAtEndOfSong(on: Boolean) {
        sleepJob?.cancel()
        sleepAt = 0L
        sleepAtSongEnd = on
        publish()
    }

    // ------------------------------------------------------------------ commands

    /** Replaces the queue with [tracks] and starts playing at [start]. */
    fun play(tracks: List<Track>, start: Int = 0, shuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        lastError = null
        withController { c ->
            c.shuffleModeEnabled = shuffle
            val first = if (shuffle) tracks.indices.random() else start.coerceIn(0, tracks.size - 1)
            c.setMediaItems(tracks.map { it.toMediaItem() }, first, 0L)
            c.prepare()
            c.play()
        }
    }

    fun append(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        withController { c -> c.addMediaItems(tracks.map { it.toMediaItem() }) }
    }

    /** Puts [track] right after the one playing (or starts it when nothing is). */
    fun playNext(track: Track) = withController { c ->
        if (c.mediaItemCount == 0) {
            c.setMediaItem(track.toMediaItem())
            c.prepare()
            c.play()
        } else {
            c.addMediaItem(c.currentMediaItemIndex + 1, track.toMediaItem())
        }
    }

    /** Adds [track] to the end of the queue (or starts it when nothing is playing). */
    fun enqueue(track: Track) = withController { c ->
        if (c.mediaItemCount == 0) {
            c.setMediaItem(track.toMediaItem())
            c.prepare()
            c.play()
        } else {
            c.addMediaItem(track.toMediaItem())
        }
    }

    fun togglePlay() = withController { c -> if (c.isPlaying) c.pause() else c.play() }

    fun next() = withController { c -> c.seekToNextMediaItem() }

    fun previous() = withController { c ->
        // Like most players: restart the song first, go back only near its start.
        if (c.currentPosition > 3_000 || !c.hasPreviousMediaItem()) c.seekTo(0) else c.seekToPreviousMediaItem()
    }

    fun seekTo(ms: Long) = withController { c -> c.seekTo(ms) }

    fun skipTo(index: Int) = withController { c ->
        c.seekTo(index, 0L)
        c.play()
    }

    fun toggleShuffle() = withController { c -> c.shuffleModeEnabled = !c.shuffleModeEnabled }

    fun cycleRepeat() = withController { c ->
        c.repeatMode = when (c.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    fun release() {
        scope.cancel()
        controller?.removeListener(listener)
        controller?.release()
        controller = null
    }
}
