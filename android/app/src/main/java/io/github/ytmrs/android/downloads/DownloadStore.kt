package io.github.ytmrs.android.downloads

import android.content.Context
import io.github.ytmrs.android.core.Track
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A song saved in the download folder. [uri] is the file's document URI. */
data class DownloadedTrack(
    val videoId: String,
    val title: String,
    val artists: List<String>,
    val album: String?,
    val durationSec: Int?,
    val thumb: String?,
    val uri: String,
    val fileName: String,
) {
    fun toTrack() = Track(videoId, title, artists, album, durationSec, thumb)
}

/** The list of downloaded songs, kept in the app's private storage. */
class DownloadStore(context: Context) {
    private val file = File(context.filesDir, "downloads.json")
    private val lock = Any()
    private val _items = MutableStateFlow(read())
    val items: StateFlow<List<DownloadedTrack>> = _items.asStateFlow()

    fun find(videoId: String): DownloadedTrack? = _items.value.firstOrNull { it.videoId == videoId }

    fun add(item: DownloadedTrack) = update { list -> list.filter { it.videoId != item.videoId } + item }

    fun remove(videoId: String) = update { list -> list.filter { it.videoId != videoId } }

    private fun update(change: (List<DownloadedTrack>) -> List<DownloadedTrack>) {
        synchronized(lock) {
            val next = change(_items.value)
            _items.value = next
            write(next)
        }
    }

    private fun read(): List<DownloadedTrack> {
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("videoId", "")
                val uri = o.optString("uri", "")
                if (id.isEmpty() || uri.isEmpty()) return@mapNotNull null
                val artists = o.optJSONArray("artists")
                DownloadedTrack(
                    id,
                    o.optString("title", ""),
                    if (artists == null) emptyList() else (0 until artists.length()).map { artists.optString(it) },
                    o.optString("album", "").ifEmpty { null },
                    if (o.has("durationSec")) o.optInt("durationSec") else null,
                    o.optString("thumb", "").ifEmpty { null },
                    uri,
                    o.optString("fileName", ""),
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun write(list: List<DownloadedTrack>) {
        val arr = JSONArray()
        for (d in list) {
            arr.put(
                JSONObject()
                    .put("videoId", d.videoId).put("title", d.title)
                    .put("artists", JSONArray(d.artists))
                    .put("album", d.album ?: "")
                    .apply { d.durationSec?.let { put("durationSec", it) } }
                    .put("thumb", d.thumb ?: "")
                    .put("uri", d.uri).put("fileName", d.fileName),
            )
        }
        try {
            val tmp = File(file.parentFile, "downloads.json.tmp")
            tmp.writeText(arr.toString())
            tmp.renameTo(file)
        } catch (e: Exception) {
            // The list is rebuilt from what's in memory next time; a failed write only loses the latest change.
        }
    }
}
