// SPDX-License-Identifier: GPL-3.0-only
//
// Direct InnerTube /player calls that return plain stream URLs (no signature cipher and
// no PO token). The client definitions, the itag choice, the "original audio track" rule
// and the HLS fallback follow ytm-rs (src/innertube.rs) by grapedjuice:
// https://github.com/grapedjuice/ytm-rs  (GPL-3.0), which in turn mirrors yt-dlp's client
// definitions. YouTube changes these now and then: update them together with upstream.

package io.github.ytmrs.android.core

import org.json.JSONObject
import java.io.IOException
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

class StreamResolver(
    private val http: Http,
    private val api: YtmApi,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    enum class Mode { PROGRESSIVE, HLS }

    class Resolved(val url: String, val userAgent: String, val expiresAt: Long)

    private class PlayerClient(
        val name: String, val id: String, val version: String, val ua: String,
        val model: String, val os: String, val osVersion: String,
    )

    private val cache = ConcurrentHashMap<String, Resolved>()

    fun invalidate(videoId: String) {
        cache.remove("${Mode.PROGRESSIVE}:$videoId")
        cache.remove("${Mode.HLS}:$videoId")
    }

    /** A playable URL for [videoId]; cached until shortly before YouTube says it expires. */
    fun resolve(videoId: String, mode: Mode): Resolved {
        val key = "$mode:$videoId"
        cache[key]?.let { if (it.expiresAt > clock()) return it }
        val r = when (mode) {
            Mode.PROGRESSIVE -> progressive(videoId)
            Mode.HLS -> hls(videoId)
        }
        cache[key] = r
        return r
    }

    private fun progressive(videoId: String): Resolved {
        val visitor = api.visitorData()
        var last: Exception? = null
        for (client in listOf(VISIONOS, IOS_PRODUCER)) {
            try {
                val resp = player(videoId, visitor, client)
                // iOS Producer is only asked for AAC files, which is what it serves.
                val url = pickAudioUrl(resp, aacOnly = client === IOS_PRODUCER)
                    ?: throw IOException("no audio stream in the ${client.name} player response")
                return Resolved(url, client.ua, expiry(url))
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IOException("no stream")
    }

    /** A stream to save as a file: AAC in an .m4a (plays everywhere), or Opus in .webm. */
    class DownloadStream(val url: String, val userAgent: String, val ext: String, val mime: String)

    fun resolveDownload(videoId: String, preferOpus: Boolean = false): DownloadStream {
        val visitor = api.visitorData()
        var last: Exception? = null
        for (client in listOf(VISIONOS, IOS_PRODUCER)) {
            try {
                val resp = player(videoId, visitor, client)
                val formats = resp.objs("streamingData", "adaptiveFormats")
                val order = when {
                    client === IOS_PRODUCER -> listOf(140, 139)
                    preferOpus -> listOf(251, 140, 139)
                    else -> listOf(140, 139, 251)
                }
                for (itag in order) {
                    val url = audioFormat(formats, itag)?.optString("url", "")
                    if (!url.isNullOrEmpty()) {
                        return if (itag == 251) DownloadStream(url, client.ua, "webm", "audio/webm")
                        else DownloadStream(url, client.ua, "m4a", "audio/mp4")
                    }
                }
                throw IOException("no audio stream in the ${client.name} player response")
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IOException("no stream")
    }

    private fun hls(videoId: String): Resolved {
        val resp = player(videoId, api.visitorData(), VISIONOS)
        val master = resp.str("streamingData", "hlsManifestUrl") ?: throw IOException("no HLS manifest")
        val res = http.get(master, mapOf("User-Agent" to VISIONOS.ua), 10_000)
        if (!res.ok) throw ApiException("HLS manifest answered HTTP ${res.code}", res.code)
        val formats = resp.objs("streamingData", "adaptiveFormats")
        val track = audioFormat(formats, 140)?.str("audioTrack", "id")
        val url = hlsAudioPlaylist(res.body, "234", track) ?: throw IOException("no AAC audio in the HLS manifest")
        return Resolved(url, VISIONOS.ua, clock() + 2 * 3600 * 1000L)
    }

    private fun player(videoId: String, visitor: String, c: PlayerClient): JSONObject {
        val client = JSONObject()
            .put("clientName", c.name)
            .put("clientVersion", c.version)
            .put("deviceMake", "Apple")
            .put("deviceModel", c.model)
            .put("userAgent", c.ua)
            .put("osName", c.os)
            .put("osVersion", c.osVersion)
            // English: why a song can't play comes back as English text.
            .put("hl", "en")
            .put("gl", "US")
            .put("visitorData", visitor)
        val body = JSONObject()
            .put("context", JSONObject().put("client", client))
            .put("videoId", videoId)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
        val headers = mapOf(
            "User-Agent" to c.ua,
            "X-YouTube-Client-Name" to c.id,
            "X-YouTube-Client-Version" to c.version,
            "X-Goog-Visitor-Id" to visitor,
            "Origin" to "https://www.youtube.com",
        )
        val res = http.postJson("https://www.youtube.com/youtubei/v1/player?prettyPrint=false", headers, body.toString(), 10_000)
        if (!res.ok) throw ApiException("The player answered HTTP ${res.code}", res.code)
        val resp = JSONObject(res.body)
        val status = resp.str("playabilityStatus", "status")
        if (status != "OK") {
            throw PlaybackRefused(status ?: "UNPLAYABLE", resp.str("playabilityStatus", "reason") ?: "no reason given")
        }
        return resp
    }

    private fun expiry(url: String): Long {
        val m = EXPIRE.find(url)
        val secs = m?.groupValues?.get(1)?.toLongOrNull()
        return if (secs != null) secs * 1000 - 5 * 60 * 1000 else clock() + 4 * 3600 * 1000L
    }

    companion object {
        const val UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
        private const val IOS_PRODUCER_UA = "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
        private val EXPIRE = Regex("[?&]expire=(\\d+)")

        private val VISIONOS = PlayerClient("VISIONOS", "101", "1.02", UA, "RealityDevice17,1", "visionOS", "26.5.23O471")
        private val IOS_PRODUCER = PlayerClient("IOS_PRODUCER", "92", "0.147.945", IOS_PRODUCER_UA, "iPhone16,2", "iPhone", "18.3.2.22D82")

        /** Opus (itag 251) when there is one, else AAC-LC (140) or HE-AAC (139). */
        fun pickAudioUrl(resp: JSONObject, aacOnly: Boolean = false): String? {
            val formats = resp.objs("streamingData", "adaptiveFormats")
            val itags = if (aacOnly) listOf(140, 139) else listOf(251, 140, 139)
            for (itag in itags) {
                val url = audioFormat(formats, itag)?.optString("url", "")
                if (!url.isNullOrEmpty()) return url
            }
            return null
        }

        /**
         * The format with [itag] in the video's own language. A video with dubbed audio lists
         * each itag once per language; the original says so in its `xtags`.
         */
        fun audioFormat(formats: List<JSONObject>, itag: Int): JSONObject? {
            val same = formats.filter { it.optInt("itag", -1) == itag }
            return same.firstOrNull { isOriginal(it.optString("xtags", "")) }
                ?: same.firstOrNull { it.obj("audioTrack")?.optBoolean("audioIsDefault", false) == true }
                ?: same.firstOrNull()
        }

        /** `xtags` is URL-safe base64 of key/value pairs; the original track has acont=original. */
        fun isOriginal(xtags: String): Boolean {
            if (xtags.isEmpty()) return false
            val bytes = try {
                Base64.getUrlDecoder().decode(xtags.trimEnd('='))
            } catch (e: IllegalArgumentException) {
                return false
            }
            val needle = "\u0005acont\u0012\u0008original".toByteArray(Charsets.ISO_8859_1)
            if (bytes.size < needle.size) return false
            for (i in 0..bytes.size - needle.size) {
                var hit = true
                for (j in needle.indices) {
                    if (bytes[i + j] != needle[j]) { hit = false; break }
                }
                if (hit) return true
            }
            return false
        }

        /** URI of an HLS master playlist's audio rendition in [group] (the [track]'s one for dubs). */
        fun hlsAudioPlaylist(master: String, group: String, track: String?): String? {
            val groupAttr = "GROUP-ID=\"$group\""
            val renditions = master.lines().filter {
                it.startsWith("#EXT-X-MEDIA:") && it.contains("TYPE=AUDIO") && it.contains(groupAttr) && it.contains("URI=\"")
            }
            val wanted = track?.let { "YT-EXT-AUDIO-CONTENT-ID=\"$it\"" }
            val line = (if (wanted != null) renditions.firstOrNull { it.contains(wanted) } else null)
                ?: renditions.firstOrNull() ?: return null
            val rest = line.substring(line.indexOf("URI=\"") + 5)
            val end = rest.indexOf('"')
            return if (end < 0) null else rest.substring(0, end)
        }
    }
}
