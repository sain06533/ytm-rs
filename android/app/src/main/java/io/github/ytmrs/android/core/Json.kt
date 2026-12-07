package io.github.ytmrs.android.core

import org.json.JSONArray
import org.json.JSONObject

// Small helpers for walking YouTube's deeply nested InnerTube JSON without a wall of
// null checks. A path is a mix of String keys and Int indices; any missing step gives null.

fun Any?.at(vararg path: Any): Any? {
    var cur: Any? = this
    for (step in path) {
        val node = cur
        cur = when {
            node is JSONObject && step is String ->
                if (node.has(step) && !node.isNull(step)) node.get(step) else null
            node is JSONArray && step is Int ->
                if (step >= 0 && step < node.length() && !node.isNull(step)) node.get(step) else null
            else -> null
        }
        if (cur == null) return null
    }
    return cur
}

fun Any?.obj(vararg path: Any): JSONObject? = at(*path) as? JSONObject

fun Any?.str(vararg path: Any): String? = at(*path) as? String

/** The JSON objects of the array at [path]; empty when it is missing. */
fun Any?.objs(vararg path: Any): List<JSONObject> {
    val a = at(*path) as? JSONArray ?: return emptyList()
    val out = ArrayList<JSONObject>(a.length())
    for (i in 0 until a.length()) {
        a.optJSONObject(i)?.let { out.add(it) }
    }
    return out
}

/** Text of a `{ "runs": [ { "text": ... } ] }` node, joined; null when empty. */
fun textOf(v: Any?): String? {
    val s = v.objs("runs").joinToString("") { it.optString("text", "") }
    return if (s.isEmpty()) null else s
}

/** URL of the largest thumbnail in a `musicThumbnailRenderer`-like node. */
fun thumbUrl(renderer: Any?): String? =
    renderer.objs("thumbnail", "thumbnails").lastOrNull()?.optString("url")?.takeIf { it.isNotEmpty() }

private val SIZE_SUFFIX = Regex("=w\\d+-h\\d+[^/?]*$")

/** Asks Google's image CDN for a [px]-pixel square instead of the tiny default. */
fun hiRes(url: String?, px: Int = 544): String? {
    if (url == null) return null
    return SIZE_SUFFIX.replace(url, "=w$px-h$px-l90-rj")
}
