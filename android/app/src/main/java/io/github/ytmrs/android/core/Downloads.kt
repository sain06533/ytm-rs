package io.github.ytmrs.android.core

import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.CancellationException

object DownloadNames {
    private val BAD = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")

    /** A name safe on every file system (Android's, FAT, exFAT), at most 120 characters. */
    fun sanitize(s: String): String =
        s.replace(BAD, "_").replace(Regex("\\s+"), " ").trim().trimEnd('.').take(120).trim().ifEmpty { "untitled" }

    fun fileName(t: Track, ext: String): String {
        val base = if (t.artists.isEmpty()) t.title else "${t.artistLine} - ${t.title}"
        return "${sanitize(base)}.$ext"
    }

    /** The same name with " (2)", " (3)"... until [taken] says it is free. */
    fun unique(name: String, taken: (String) -> Boolean): String {
        if (!taken(name)) return name
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 2
        while (taken("$stem ($n)$ext")) n++
        return "$stem ($n)$ext"
    }
}

/**
 * Downloads a stream URL in ranged pieces. Google's servers cut a plain request off or throttle
 * it, but answer ranged requests, so the file is fetched [chunkSize] bytes at a time.
 */
class ChunkedDownload(private val http: Http) {

    fun run(
        url: String,
        userAgent: String,
        out: OutputStream,
        chunkSize: Int = 2 * 1024 * 1024,
        isCancelled: () -> Boolean = { false },
        onProgress: (done: Long, total: Long) -> Unit = { _, _ -> },
    ): Long {
        var done = 0L
        var total = -1L
        while (total < 0 || done < total) {
            if (isCancelled()) throw CancellationException("Download cancelled")
            val res = fetch(url, userAgent, done, done + chunkSize - 1)
            when (res.code) {
                206 -> {
                    if (res.bytes.isEmpty()) throw IOException("The server sent an empty piece")
                    out.write(res.bytes)
                    done += res.bytes.size
                    val t = totalOf(res.headers["content-range"]?.firstOrNull())
                    if (t != null) total = t else if (res.bytes.size < chunkSize) total = done
                }
                200 -> {
                    // The server ignored the range and sent everything.
                    if (done != 0L) throw IOException("The server ignored the range request")
                    out.write(res.bytes)
                    done = res.bytes.size.toLong()
                    total = done
                }
                416 -> {
                    // Asked past the end: what we have is everything.
                    if (done > 0) total = done else throw ApiException("The stream is empty", 416)
                }
                else -> throw ApiException("The download was refused (HTTP ${res.code})", res.code)
            }
            onProgress(done, total)
        }
        out.flush()
        return done
    }

    private fun fetch(url: String, ua: String, from: Long, to: Long): HttpBytes {
        var last: IOException? = null
        for (attempt in 0 until 3) {
            try {
                return http.getBytes(url, mapOf("User-Agent" to ua, "Range" to "bytes=$from-$to"), 30_000)
            } catch (e: IOException) {
                last = e
            }
        }
        throw last ?: IOException("download failed")
    }

    /** `bytes 0-1023/4096` -> 4096; null when the total is unknown (`*`). */
    private fun totalOf(contentRange: String?): Long? =
        contentRange?.substringAfter('/', "")?.trim()?.toLongOrNull()
}
