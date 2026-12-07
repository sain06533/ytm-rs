package io.github.ytmrs.android

import android.app.Application
import io.github.ytmrs.android.core.Http
import io.github.ytmrs.android.core.LrcLib
import io.github.ytmrs.android.core.StreamResolver
import io.github.ytmrs.android.core.YtmApi
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** The app's long-lived objects, shared by the UI and the playback service. */
class AppContainer {
    private val okHttp = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    val http: Http = OkHttpAdapter(okHttp)
    val api = YtmApi(http)
    val streams = StreamResolver(http, api)

    // LRCLib asks clients to say who they are. Point this at your own fork if you publish one.
    val lyrics = LrcLib(http, "ytm-android/${BuildConfig.VERSION_NAME} ($PROJECT_URL)")

    companion object {
        const val PROJECT_URL = "https://github.com/grapedjuice/ytm-rs"
    }
}

class YtmApplication : Application() {
    val container: AppContainer by lazy { AppContainer() }
}
