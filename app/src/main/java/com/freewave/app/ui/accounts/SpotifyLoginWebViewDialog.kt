package com.freewave.app.ui.accounts

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.freewave.app.data.remote.spotify.SpotifyAuthRepository

private const val SPOTIFY_LOGIN_URL =
    "https://accounts.spotify.com/en/login?continue=https%3A%2F%2Fopen.spotify.com%2F"

private val ALLOWED_SPOTIFY_AUTH_SUFFIXES = listOf(
    "spotify.com",
    "spotifycdn.com",
    "scdn.co",
    "accounts.google.com",
    "googleusercontent.com",
    "gstatic.com",
    "appleid.apple.com",
    "facebook.com",
    "fbcdn.net",
)

internal fun isAllowedSpotifyLoginUri(scheme: String?, host: String?): Boolean {
    if (!scheme.equals("https", ignoreCase = true)) return false
    val h = host?.lowercase().orEmpty()
    if (h.isBlank()) return false
    return ALLOWED_SPOTIFY_AUTH_SUFFIXES.any { suffix ->
        h == suffix || h.endsWith(".$suffix")
    }
}

/**
 * In-app Spotify authentication window (`$0` / zero Developer key) that signs directly into
 * `accounts.spotify.com`, extracts the `sp_dc` session cookie encrypted via Android Keystore,
 * or accepts a manually pasted `sp_dc` cookie as fallback.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SpotifyLoginWebViewDialog(
    isVerifying: Boolean = false,
    authErrorMessage: String? = null,
    onDismiss: () -> Unit,
    onSpDcCaptured: (rawSpDc: String, label: String) -> Unit,
) {
    var showManualPaste by remember { mutableStateOf(false) }
    var manualSpDcText by remember { mutableStateOf("") }
    var localStatus by remember { mutableStateOf<String?>(null) }
    var pageLoading by remember { mutableStateOf(true) }
    var captured by remember { mutableStateOf(false) }

    LaunchedEffect(authErrorMessage) {
        if (!authErrorMessage.isNullOrBlank()) {
            captured = false
        }
    }

    val statusText = when {
        isVerifying -> "Verifying Spotify session & generating Web Player token..."
        !authErrorMessage.isNullOrBlank() -> authErrorMessage
        !localStatus.isNullOrBlank() -> localStatus!!
        else -> "Sign in to Spotify to sync Liked Songs, Playlists, Artists & Search ($0 / no API key)"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Spotify Account Sign-In",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (!authErrorMessage.isNullOrBlank()) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
                            },
                        )
                    }
                    TextButton(
                        enabled = !isVerifying,
                        onClick = { showManualPaste = !showManualPaste },
                    ) {
                        Text(if (showManualPaste) "Browser Login" else "Paste sp_dc")
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close Spotify Sign-In")
                    }
                }

                if (isVerifying || (pageLoading && !showManualPaste)) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                if (showManualPaste) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "Optional fallback: paste your `sp_dc` cookie value (or full `Cookie:` header from `open.spotify.com`). Encrypted locally via Android Keystore.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
                        )
                        OutlinedTextField(
                            value = manualSpDcText,
                            onValueChange = { manualSpDcText = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            placeholder = { Text("sp_dc=AQ... or raw AQ... cookie value") },
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = onDismiss,
                                enabled = !isVerifying,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Cancel")
                            }
                            Button(
                                enabled = !isVerifying,
                                onClick = {
                                    val spDc = SpotifyAuthRepository.extractSpDcCookie(manualSpDcText)
                                    if (spDc != null) {
                                        localStatus = null
                                        onSpDcCaptured(spDc, "Spotify Account")
                                    } else {
                                        localStatus = "Invalid input: paste a valid `sp_dc` cookie value."
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                if (isVerifying) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(modifier = Modifier.width(6.dp))
                                }
                                Text(if (isVerifying) "Connecting..." else "Connect Spotify")
                            }
                        }
                    }
                } else {
                    var webViewRef by remember { mutableStateOf<WebView?>(null) }

                    DisposableEffect(Unit) {
                        onDispose {
                            webViewRef?.stopLoading()
                            webViewRef?.destroy()
                            webViewRef = null
                        }
                    }

                    AndroidView(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        factory = { ctx ->
                            val cm = CookieManager.getInstance()
                            cm.setAcceptCookie(true)
                            WebView(ctx).apply {
                                cm.setAcceptThirdPartyCookies(this, true)
                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    allowFileAccess = false
                                    allowContentAccess = false
                                    @Suppress("DEPRECATION")
                                    allowFileAccessFromFileURLs = false
                                    @Suppress("DEPRECATION")
                                    allowUniversalAccessFromFileURLs = false
                                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                    setSupportMultipleWindows(false)
                                }

                                fun tryCaptureFromCookies(currentUrl: String?) {
                                    if (captured || isVerifying) return
                                    val cookies = listOf(
                                        cm.getCookie("https://open.spotify.com"),
                                        cm.getCookie("https://accounts.spotify.com"),
                                        currentUrl?.takeIf { it.startsWith("https://") }?.let { cm.getCookie(it) },
                                    ).firstNotNullOfOrNull { header ->
                                        SpotifyAuthRepository.extractSpDcCookie(header)?.let { header to it }
                                    }
                                    if (cookies != null && !currentUrl.isNullOrBlank() &&
                                        !currentUrl.contains("/login") && !currentUrl.contains("/challenge")
                                    ) {
                                        captured = true
                                        cm.flush()
                                        onSpDcCaptured(cookies.second, "Spotify Account")
                                    }
                                }

                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                    ): Boolean {
                                        val uri = request?.url ?: return true
                                        return !isAllowedSpotifyLoginUri(uri.scheme, uri.host)
                                    }

                                    override fun onPageStarted(
                                        view: WebView?,
                                        url: String?,
                                        favicon: android.graphics.Bitmap?,
                                    ) {
                                        pageLoading = true
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        pageLoading = false
                                        tryCaptureFromCookies(url)
                                    }

                                    override fun doUpdateVisitedHistory(
                                        view: WebView?,
                                        url: String?,
                                        isReload: Boolean,
                                    ) {
                                        tryCaptureFromCookies(url)
                                    }
                                }
                                loadUrl(SPOTIFY_LOGIN_URL)
                            }.also { webViewRef = it }
                        },
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                }
            }
        }
    }
}

fun clearSpotifyWebViewSessionCookies() {
    runCatching {
        val cm = CookieManager.getInstance()
        cm.removeSessionCookies(null)
        cm.flush()
    }
}
