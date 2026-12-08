package io.github.ytmrs.android.playback

import android.content.Intent
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import io.github.ytmrs.android.YtmApplication
import io.github.ytmrs.android.core.StreamResolver
import io.github.ytmrs.android.downloads.DownloadManager
import java.io.IOException

/**
 * Owns the player, so music keeps playing with the screen off. A media item's URI is
 * `ytm://audio/<videoId>`; the real stream URL is only looked up when the player opens it.
 */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    /** How many times a song has failed since it last played; drives the fallbacks. */
    private val failures = HashMap<String, Int>()

    override fun onCreate() {
        super.onCreate()
        val container = (application as YtmApplication).container
        val streams = container.streams

        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(StreamResolver.UA)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
        // DefaultDataSource also reads content:// files, which is what downloaded songs are.
        val upstream = DefaultDataSource.Factory(this, http)
        val dataSource = ResolvingDataSource.Factory(upstream, YtmUriResolver(streams, container.downloads))

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(dataSource))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    player.currentMediaItem?.mediaId?.let { failures.remove(it) }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                recover(player, streams)
            }
        })

        session = MediaSession.Builder(this, player).build()
    }

    /**
     * A song that won't play: first look its URL up again (they expire), then try its HLS
     * stream (some networks cut the plain file off after 1 MiB), then move on to the next one.
     */
    private fun recover(player: ExoPlayer, streams: StreamResolver) {
        val item = player.currentMediaItem ?: return
        val id = item.mediaId
        val index = player.currentMediaItemIndex
        val position = player.currentPosition.coerceAtLeast(0)
        val count = (failures[id] ?: 0) + 1
        failures[id] = count
        when (count) {
            1 -> {
                streams.invalidate(id)
                player.seekTo(index, position)
                player.prepare()
                player.play()
            }
            2 -> {
                val hls = item.buildUpon()
                    .setUri(Uri.parse("ytmhls://audio/$id"))
                    .setMimeType(MimeTypes.APPLICATION_M3U8)
                    .build()
                player.replaceMediaItem(index, hls)
                player.seekTo(index, position)
                player.prepare()
                player.play()
            }
            else -> {
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                    player.prepare()
                    player.play()
                }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    // Swiping the app away stops playback only when nothing is playing.
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}

/** Swaps `ytm://audio/<id>` (and `ytmhls://…`) for the real stream URL, when the player opens it. */
private class YtmUriResolver(
    private val streams: StreamResolver,
    private val downloads: DownloadManager,
) : ResolvingDataSource.Resolver {
    override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        val uri = dataSpec.uri
        val mode = when (uri.scheme) {
            "ytm" -> StreamResolver.Mode.PROGRESSIVE
            "ytmhls" -> StreamResolver.Mode.HLS
            else -> return dataSpec
        }
        val id = uri.lastPathSegment ?: throw IOException("Bad song address: $uri")
        // A song that was downloaded plays from its file: no network, no expiring URLs.
        if (mode == StreamResolver.Mode.PROGRESSIVE) {
            downloads.localUri(id)?.let { return dataSpec.withUri(it) }
        }
        val resolved = try {
            streams.resolve(id, mode)
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException(e.message ?: "Couldn't find a stream", e)
        }
        return dataSpec
            .withUri(Uri.parse(resolved.url))
            .withAdditionalHeaders(mapOf("User-Agent" to resolved.userAgent))
    }
}
