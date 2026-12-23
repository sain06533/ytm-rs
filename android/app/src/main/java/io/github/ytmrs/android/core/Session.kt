// SPDX-License-Identifier: GPL-3.0-only
//
// A signed-in YouTube session: the account's cookies plus what requests need to be signed
// as that account. The SAPISIDHASH signing, the cookie-jar update rules and the page
// scraping follow ytm-rs (src/webmusic.rs, src/ytmapi.rs) by grapedjuice:
// https://github.com/grapedjuice/ytm-rs  (GPL-3.0).

package io.github.ytmrs.android.core

import org.json.JSONObject
import java.security.MessageDigest

class Session(
    val cookie: String,
    val sessionIndex: Int = 0,
    /** Set when the account is a brand channel (X-Goog-PageId). */
    val pageId: String? = null,
    val visitorData: String? = null,
) {
    fun cookieValue(name: String): String? {
        for (kv in cookie.split(';')) {
            val t = kv.trim()
            val i = t.indexOf('=')
            if (i > 0 && t.substring(0, i) == name) return t.substring(i + 1)
        }
        return null
    }

    /** Whether the cookies carry what music.youtube.com needs: a first-party SAPISID with a value. */
    val hasAuthCookie: Boolean
        get() = listOf("SAPISID", "__Secure-1PAPISID").any { !cookieValue(it).isNullOrBlank() }

    /** `SAPISIDHASH <ts>_<sha1>` (plus the 1P/3P variants), the way youtube.com signs requests. */
    fun authorization(origin: String, nowSec: Long): String {
        val schemes = listOf(
            "SAPISIDHASH" to "SAPISID",
            "SAPISID1PHASH" to "__Secure-1PAPISID",
            "SAPISID3PHASH" to "__Secure-3PAPISID",
        )
        val parts = schemes.mapNotNull { (scheme, name) ->
            val value = cookieValue(name) ?: return@mapNotNull null
            "$scheme ${nowSec}_${sha1("$nowSec $value $origin")}"
        }
        if (parts.isEmpty()) throw ApiException("The signed-in session has no SAPISID cookie", 401)
        return parts.joinToString(" ")
    }

    fun signedHeaders(origin: String, nowSec: Long): Map<String, String> {
        val h = LinkedHashMap<String, String>()
        h["Cookie"] = cookie
        h["Authorization"] = authorization(origin, nowSec)
        h["X-Goog-AuthUser"] = sessionIndex.toString()
        h["X-Origin"] = origin
        pageId?.let { h["X-Goog-PageId"] = it }
        return h
    }

    /**
     * This session with the cookies YouTube just rotated (`Set-Cookie` lines), or null when
     * nothing changed. Only site-wide (`Domain=.youtube.com`) cookies count, and deletions
     * (empty value, Max-Age <= 0, an expiry in a past year) are ignored.
     */
    fun updated(setCookies: List<String>, currentYear: Int): Session? {
        val jar = LinkedHashMap<String, String>()
        for (kv in cookie.split(';')) {
            val t = kv.trim()
            val i = t.indexOf('=')
            if (i > 0) jar[t.substring(0, i)] = t.substring(i + 1)
        }
        var changed = false
        for (line in setCookies) {
            val parts = line.split(';')
            val first = parts[0].trim()
            val i = first.indexOf('=')
            if (i <= 0) continue
            val name = first.substring(0, i)
            val value = first.substring(i + 1)
            fun attr(key: String): String? = parts.drop(1).firstNotNullOfOrNull { a ->
                val t = a.trim()
                val j = t.indexOf('=')
                if (j > 0 && t.substring(0, j).equals(key, ignoreCase = true)) t.substring(j + 1).trim() else null
            }
            val wide = attr("domain")?.trimStart('.')?.equals("youtube.com", ignoreCase = true) == true
            val expired = attr("max-age")?.toLongOrNull()?.let { it <= 0 } == true ||
                attr("expires")?.let { e -> Regex("\\d{4}").find(e)?.value?.toIntOrNull() }?.let { it < currentYear } == true
            if (!wide || value.isEmpty() || expired) continue
            if (jar[name] != value) {
                jar[name] = value
                changed = true
            }
        }
        if (!changed) return null
        return Session(jar.entries.joinToString("; ") { "${it.key}=${it.value}" }, sessionIndex, pageId, visitorData)
    }

    fun toJson(): String = JSONObject()
        .put("cookie", cookie)
        .put("sessionIndex", sessionIndex)
        .put("pageId", pageId ?: JSONObject.NULL)
        .put("visitorData", visitorData ?: JSONObject.NULL)
        .toString()

    companion object {
        fun fromJson(text: String): Session? = try {
            val o = JSONObject(text)
            val cookie = o.optString("cookie", "")
            if (cookie.isEmpty()) null else Session(
                cookie,
                o.optInt("sessionIndex", 0),
                if (o.isNull("pageId")) null else o.optString("pageId"),
                if (o.isNull("visitorData")) null else o.optString("visitorData"),
            )
        } catch (e: Exception) {
            null
        }

        /** A session from the cookies and the youtube.com page they fetched; null if signed out. */
        fun fromPage(cookie: String, html: String): Session? {
            if (!html.contains("\"USER_SESSION_ID\":\"")) return null
            val datasync = YtmApi.between(html, "\"datasyncId\":\"", "\"")
            // "<page>||<user>": a brand channel has both, the account's own channel only "<user>||".
            val pageId = datasync?.let {
                val k = it.indexOf("||")
                if (k > 0 && it.substring(k + 2).isNotEmpty()) it.substring(0, k) else null
            }
            val index = YtmApi.between(html, "\"SESSION_INDEX\":\"", "\"")?.toIntOrNull() ?: 0
            val visitor = YtmApi.between(html, "\"VISITOR_DATA\":\"", "\"")
            return Session(cookie, index, pageId, visitor)
        }

        fun sha1(s: String): String =
            MessageDigest.getInstance("SHA-1").digest(s.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}
