package io.github.ytmrs.android

import android.app.Application
import android.content.Context
import io.github.ytmrs.android.core.ElsewhereReader
import io.github.ytmrs.android.core.Http
import io.github.ytmrs.android.core.LinkResolver
import io.github.ytmrs.android.core.LyricsService
import io.github.ytmrs.android.core.LrcLib
import io.github.ytmrs.android.core.Session
import io.github.ytmrs.android.core.StreamResolver
import io.github.ytmrs.android.core.YtmApi
import io.github.ytmrs.android.data.Settings
import io.github.ytmrs.android.data.SessionVault
import io.github.ytmrs.android.downloads.DownloadManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** The app's long-lived objects, shared by the UI and the playback and download services. */
class AppContainer(context: Context) {
    private val okHttp = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    val http: Http = OkHttpAdapter(okHttp)
    val settings = Settings(context)
    private val vault = SessionVault(context)
    val api = YtmApi(http)
    val streams = StreamResolver(http, api)
    val downloads = DownloadManager(context, streams, http, settings)

    // LRCLib asks clients to say who they are. Point this at your own fork if you publish one.
    private val userAgent = "ytm-android/${BuildConfig.VERSION_NAME} ($PROJECT_URL)"
    val lyrics = LrcLib(http, userAgent)
    val lyricsService = LyricsService(http, lyrics, userAgent)

    /** Opens pasted links to songs and albums on other services. */
    val links = LinkResolver(api, ElsewhereReader(http))

    private val _signedIn = MutableStateFlow(false)
    val signedIn: StateFlow<Boolean> = _signedIn.asStateFlow()

    init {
        val saved = vault.load()
        api.session = saved
        _signedIn.value = saved != null
        // YouTube rotates the account's cookies as it goes; keep the newest ones.
        api.onSessionChanged = { vault.save(it) }
        api.onSignedOut = {
            vault.clear()
            _signedIn.value = false
        }
    }

    fun signIn(session: Session) {
        api.session = session
        vault.save(session)
        _signedIn.value = true
    }

    fun signOut() {
        api.session = null
        vault.clear()
        _signedIn.value = false
    }

    companion object {
        const val PROJECT_URL = "https://github.com/grapedjuice/ytm-rs"
    }
}

class YtmApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}
