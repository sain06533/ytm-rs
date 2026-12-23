package io.github.ytmrs.android

import io.github.ytmrs.android.core.Http
import io.github.ytmrs.android.core.HttpBytes
import io.github.ytmrs.android.core.HttpResult
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** The core's [Http] on top of OkHttp. Calls block, so run them off the main thread. */
class OkHttpAdapter(private val client: OkHttpClient) : Http {

    override fun get(url: String, headers: Map<String, String>, timeoutMs: Long): HttpResult {
        val req = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        return execute(req, timeoutMs)
    }

    override fun postJson(url: String, headers: Map<String, String>, body: String, timeoutMs: Long): HttpResult {
        val req = Request.Builder()
            .url(url)
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        return execute(req, timeoutMs)
    }

    override fun postForm(url: String, headers: Map<String, String>, form: Map<String, String>, timeoutMs: Long): HttpResult {
        val body = FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
        val req = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.post(body).build()
        return execute(req, timeoutMs)
    }

    override fun getBytes(url: String, headers: Map<String, String>, timeoutMs: Long): HttpBytes {
        val req = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        val c = client.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        c.newCall(req).execute().use { r ->
            return HttpBytes(r.code, r.body?.bytes() ?: ByteArray(0), r.headers.toMultimap())
        }
    }

    private fun execute(req: Request, timeoutMs: Long): HttpResult {
        val c = client.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        c.newCall(req).execute().use { r ->
            return HttpResult(r.code, r.body?.string().orEmpty(), r.headers.toMultimap(), r.request.url.toString())
        }
    }
}
