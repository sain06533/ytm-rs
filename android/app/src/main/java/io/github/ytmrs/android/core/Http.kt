package io.github.ytmrs.android.core

/** A minimal blocking HTTP client, so the API code has no Android or OkHttp dependency. */
interface Http {
    fun get(url: String, headers: Map<String, String> = emptyMap(), timeoutMs: Long = 15_000): HttpResult
    fun postJson(url: String, headers: Map<String, String>, body: String, timeoutMs: Long = 15_000): HttpResult

    /** A form (`application/x-www-form-urlencoded`) POST. */
    fun postForm(url: String, headers: Map<String, String>, form: Map<String, String>, timeoutMs: Long = 20_000): HttpResult =
        throw UnsupportedOperationException("postForm")

    /** A GET whose body is bytes, for downloads. */
    fun getBytes(url: String, headers: Map<String, String> = emptyMap(), timeoutMs: Long = 30_000): HttpBytes =
        throw UnsupportedOperationException("getBytes")
}

class HttpBytes(val code: Int, val bytes: ByteArray, val headers: Map<String, List<String>>) {
    val ok: Boolean get() = code in 200..299
}

class HttpResult(
    val code: Int,
    val body: String,
    val headers: Map<String, List<String>>,
    /** Where the answer came from, after redirects (empty when the client doesn't say). */
    val url: String = "",
) {
    val ok: Boolean get() = code in 200..299
}

class ApiException(message: String, val code: Int = 0) : Exception(message)

/** YouTube would not hand out a stream: [status] is LOGIN_REQUIRED, UNPLAYABLE, ERROR... */
class PlaybackRefused(val status: String, val reason: String) : Exception("$status: $reason")
