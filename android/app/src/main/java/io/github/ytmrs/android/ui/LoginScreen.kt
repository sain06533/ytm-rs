package io.github.ytmrs.android.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

private const val LOGIN_URL = "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F"

// Looks like Chrome on Android: Google's sign-in refuses browsers that call themselves a WebView.
private const val BROWSER_UA = "Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/146.0.0.0 Mobile Safari/537.36"

/**
 * Google's own sign-in page. The app never sees the password: it only reads the cookies
 * Google sets once you're in, the same ones a browser tab keeps.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginScreen(onCookies: (String) -> Unit, onPastedCookies: (String) -> Unit) {
    val callback by rememberUpdatedState(onCookies)
    val sent = remember { mutableStateOf(false) }

    var pasting by remember { mutableStateOf(false) }
    var pasted by remember { mutableStateOf("") }
    if (pasting) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pasting = false },
            title = { Text("Sign in with cookies") },
            text = {
                Column {
                    Text(
                        "If Google won't let you sign in here: in a computer's browser that's signed in to music.youtube.com, open DevTools (F12), go to Network, click any request to music.youtube.com and copy its \"Cookie\" request header. Paste it below.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    androidx.compose.material3.OutlinedTextField(
                        value = pasted,
                        onValueChange = { pasted = it },
                        minLines = 3,
                        maxLines = 6,
                        placeholder = { Text("SID=…; SAPISID=…; …") },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = { pasting = false; onPastedCookies(pasted) },
                    enabled = pasted.isNotBlank(),
                ) { Text("Sign in") }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { pasting = false }) { Text("Cancel") } },
        )
    }

    Column(Modifier.fillMaxSize()) {
        androidx.compose.material3.TextButton(onClick = { pasting = true }, modifier = Modifier.padding(horizontal = 4.dp)) {
            Text("Can't sign in here? Paste cookies instead")
        }
        Text(
            "Sign in with Google. Your password goes straight to Google; this app keeps only the session it gets back, encrypted on this device.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(12.dp),
        )
        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            factory = { ctx ->
                val cookies = CookieManager.getInstance()
                // Start clean so the account chooser appears instead of an old session.
                cookies.removeAllCookies(null)
                cookies.setAcceptCookie(true)
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.userAgentString = BROWSER_UA
                    cookies.setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                            maybeDone(url)
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            maybeDone(url)
                        }

                        private fun maybeDone(url: String?) {
                            if (sent.value || url == null) return
                            val host = android.net.Uri.parse(url).host.orEmpty()
                            if (host != "music.youtube.com" && host != "www.youtube.com") return
                            val cookie = cookies.getCookie("https://www.youtube.com").orEmpty()
                            if (cookie.contains("SAPISID=")) {
                                sent.value = true
                                callback(cookie)
                            }
                        }
                    }
                    loadUrl(LOGIN_URL)
                }
            },
            onRelease = { it.destroy() },
        )
    }
}
