package io.github.ytmrs.android.downloads

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import io.github.ytmrs.android.core.ApiException
import io.github.ytmrs.android.core.ChunkedDownload
import io.github.ytmrs.android.core.DownloadNames
import io.github.ytmrs.android.core.Http
import io.github.ytmrs.android.core.StreamResolver
import io.github.ytmrs.android.core.Track
import io.github.ytmrs.android.data.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import kotlin.coroutines.coroutineContext

/**
 * Saves songs as audio files in the folder the person picked. A song is fetched in ranged
 * pieces (see [ChunkedDownload]) one at a time, by [DownloadService], so downloading continues
 * with the screen off.
 */
class DownloadManager(
    private val context: Context,
    private val streams: StreamResolver,
    http: Http,
    private val settings: Settings,
) {
    enum class Status { QUEUED, DOWNLOADING, DONE, FAILED }

    data class Item(
        val track: Track,
        /** Name of the folder (inside the chosen one) to put it in, or null for the chosen folder itself. */
        val folder: String?,
        val status: Status = Status.QUEUED,
        val done: Long = 0,
        val total: Long = 0,
        val error: String? = null,
    )

    val store = DownloadStore(context)
    private val downloader = ChunkedDownload(http)
    private val _queue = MutableStateFlow<List<Item>>(emptyList())
    val queue: StateFlow<List<Item>> = _queue.asStateFlow()

    @Volatile private var cancelled = emptySet<String>()

    fun isDownloaded(videoId: String) = store.find(videoId) != null

    /** The file of a downloaded song if it is still there, else null (so playback can stream it). */
    fun localUri(videoId: String): Uri? {
        val d = store.find(videoId) ?: return null
        val uri = Uri.parse(d.uri)
        val exists = try {
            DocumentFile.fromSingleUri(context, uri)?.exists() == true
        } catch (e: Exception) {
            false
        }
        return if (exists) uri else null
    }

    fun hasFolder(): Boolean = folderOrNull() != null

    private fun folderOrNull(): DocumentFile? {
        val tree = settings.downloadTree ?: return null
        val root = try { DocumentFile.fromTreeUri(context, Uri.parse(tree)) } catch (e: Exception) { null }
        return if (root != null && root.exists() && root.canWrite()) root else null
    }

    /** Queues [tracks] (skipping ones already saved or queued) and starts the service. */
    fun enqueue(tracks: List<Track>, folder: String?) {
        val subfolder = if (settings.perListFolders) folder?.let { DownloadNames.sanitize(it) } else null
        // A song cancelled earlier can be asked for again.
        cancelled = cancelled - tracks.map { it.videoId }.toSet()
        _queue.update { current ->
            val known = current.filter { it.status != Status.FAILED && it.status != Status.DONE }.map { it.track.videoId }.toSet()
            val fresh = tracks.filter { it.videoId !in known && !isDownloaded(it.videoId) }
                .distinctBy { it.videoId }
                .map { Item(it, subfolder) }
            current.filter { it.status != Status.DONE } + fresh
        }
        ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
    }

    fun cancel(videoId: String) {
        cancelled = cancelled + videoId
        _queue.update { list -> list.filter { it.track.videoId != videoId || it.status == Status.DOWNLOADING } }
    }

    fun cancelAll() {
        cancelled = cancelled + _queue.value.map { it.track.videoId }
        _queue.update { list -> list.filter { it.status == Status.DOWNLOADING } }
    }

    fun retryFailed() {
        _queue.update { list -> list.map { if (it.status == Status.FAILED) it.copy(status = Status.QUEUED, error = null, done = 0) else it } }
        if (_queue.value.any { it.status == Status.QUEUED }) {
            ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
        }
    }

    fun clearFinished() {
        _queue.update { list -> list.filter { it.status == Status.QUEUED || it.status == Status.DOWNLOADING } }
    }

    /** Deletes the saved file and forgets the song. */
    fun remove(videoId: String) {
        val d = store.find(videoId) ?: return
        try {
            DocumentFile.fromSingleUri(context, Uri.parse(d.uri))?.delete()
        } catch (e: Exception) {
            // Already gone is fine.
        }
        store.remove(videoId)
    }

    /** Works through the queue until it is empty; the service calls this. [onChange] fires after each update. */
    suspend fun runQueue(onChange: () -> Unit) {
        while (true) {
            val next = _queue.value.firstOrNull { it.status == Status.QUEUED } ?: return
            val id = next.track.videoId
            setItem(id) { it.copy(status = Status.DOWNLOADING, done = 0, total = 0, error = null) }
            onChange()
            try {
                withContext(Dispatchers.IO) {
                    // The download loop is blocking; this lets it notice when the service is stopped.
                    val job = coroutineContext[Job]
                    download(next, onChange) { job?.isActive == false }
                }
                setItem(id) { it.copy(status = Status.DONE) }
            } catch (e: CancellationException) {
                if (id in cancelled) {
                    _queue.update { list -> list.filter { it.track.videoId != id } }
                } else {
                    setItem(id) { it.copy(status = Status.QUEUED) }
                    throw e
                }
            } catch (e: Exception) {
                setItem(id) { it.copy(status = Status.FAILED, error = e.message ?: "Download failed") }
            }
            onChange()
        }
    }

    private fun setItem(id: String, change: (Item) -> Item) {
        _queue.update { list -> list.map { if (it.track.videoId == id) change(it) else it } }
    }

    private fun download(item: Item, onChange: () -> Unit, stopped: () -> Boolean) {
        val track = item.track
        val root = folderOrNull() ?: throw IllegalStateException("The download folder isn't available. Pick it again in Settings.")
        val dir = if (item.folder == null) root else {
            root.findFile(item.folder)?.takeIf { it.isDirectory } ?: root.createDirectory(item.folder)
                ?: throw IllegalStateException("Couldn't create the folder \"${item.folder}\"")
        }
        var lastFailure: Exception? = null
        for (attempt in 0 until 2) {
            val stream = streams.resolveDownload(track.videoId)
            val name = DownloadNames.unique(DownloadNames.fileName(track, stream.ext)) { dir.findFile(it) != null }
            // Android's providers add an extension to match the type, so ask for a type whose own
            // extension is the one in the name.
            val mime = if (stream.ext == "webm") "video/webm" else stream.mime
            val doc = dir.createFile(mime, name) ?: throw IllegalStateException("Couldn't create the file in the download folder")
            try {
                val out = context.contentResolver.openOutputStream(doc.uri) ?: throw IllegalStateException("Couldn't write to the download folder")
                out.use { raw ->
                    BufferedOutputStream(raw, 64 * 1024).use { buffered ->
                        downloader.run(
                            stream.url, stream.userAgent, buffered,
                            isCancelled = { track.videoId in cancelled || stopped() },
                            onProgress = { done, total ->
                                setItem(track.videoId) { it.copy(done = done, total = if (total > 0) total else 0) }
                                onChange()
                            },
                        )
                    }
                }
                store.add(
                    DownloadedTrack(track.videoId, track.title, track.artists, track.album, track.durationSec, track.thumb,
                        doc.uri.toString(), doc.name ?: name),
                )
                return
            } catch (e: ApiException) {
                doc.delete()
                // A refused URL is usually an expired one: look it up again once.
                if ((e.code == 403 || e.code == 410) && attempt == 0) {
                    streams.invalidate(track.videoId)
                    lastFailure = e
                    continue
                }
                throw e
            } catch (e: Exception) {
                doc.delete()
                throw e
            }
        }
        throw lastFailure ?: IllegalStateException("Download failed")
    }
}
