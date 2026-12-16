package com.freewave.app.ui.accounts

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import com.freewave.app.data.remote.ytm.SapisidHashUtil

private const val YTM_SIGN_IN_URL =
    "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F"

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YtmLoginWebViewDialog(
    onDismiss: () -> Unit,
    onAuthenticatedCookie: (cookieHeader: String, label: String) -> Unit,
) {
    var showManualPaste by remember { mutableStateOf(false) }
    var manualCookieText by remember { mutableStateOf("") }
    var statusText by remember { mutableStateOf("Sign in to your Google account to sync Liked Music & Playlists") }
    var captured by remember { mutableStateOf(false) }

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
                            text = "YouTube Music Sign-In",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                        )
                    }
                    TextButton(onClick = { showManualPaste = !showManualPaste }) {
                        Text(if (showManualPaste) "WebView" else "Paste Cookie")
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close Sign-In")
                    }
                }

                if (showManualPaste) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "Optional fallback: paste your `music.youtube.com` Cookie header containing `SAPISID` / `__Secure-3PAPISID`. Stored encrypted via Android Keystore.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
                        )
                        OutlinedTextField(
                            value = manualCookieText,
                            onValueChange = { manualCookieText = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            placeholder = { Text("SAPISID=...; SID=...; __Secure-3PAPISID=...") },
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = onDismiss,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Cancel")
                            }
                            Button(
                                onClick = {
                                    if (SapisidHashUtil.hasAuthenticatedSession(manualCookieText)) {
                                        onAuthenticatedCookie(manualCookieText.trim(), "YouTube Music")
                                    } else {
                                        statusText = "Cookie must include SAPISID or __Secure-3PAPISID"
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Save Session")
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
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                    ): Boolean = false

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        if (captured || url.isNullOrBlank()) return
                                        val cookie = cm.getCookie("https://music.youtube.com")
                                            ?: cm.getCookie("https://www.youtube.com")
                                        if (SapisidHashUtil.hasAuthenticatedSession(cookie) &&
                                            url.contains("music.youtube.com")
                                        ) {
                                            captured = true
                                            cm.flush()
                                            onAuthenticatedCookie(cookie.orEmpty(), "YouTube Music")
                                        }
                                    }
                                }
                                loadUrl(YTM_SIGN_IN_URL)
                            }.also { webViewRef = it }
                        },
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                }
            }
        }
    }
}
