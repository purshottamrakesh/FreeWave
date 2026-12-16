package com.freewave.app.playback.source

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.freewave.app.data.remote.ytm.InnerTubeApi
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

data class PoTokenBundle(
    val visitorData: String,
    val poToken: String,
    val fetchedAtMs: Long = System.currentTimeMillis(),
)

fun interface PoTokenSource {
    suspend fun getPoToken(forceRefresh: Boolean): PoTokenBundle?
}

/**
 * Generates session-scoped `visitorData` and proof-of-origin (`poToken`) integrity bundles
 * on-device using InnerTube visitor initialization plus a hidden ephemeral Android `WebView`
 * running YouTube Music's public integrity bootstrap when challenged.
 */
@Singleton
class AndroidPoTokenSource @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val innerTubeApi: InnerTubeApi,
) : PoTokenSource {

    private val mutex = Mutex()
    @Volatile
    private var cached: PoTokenBundle? = null

    override suspend fun getPoToken(forceRefresh: Boolean): PoTokenBundle? {
        val now = System.currentTimeMillis()
        val existing = cached
        if (!forceRefresh && existing != null && (now - existing.fetchedAtMs) < TOKEN_TTL_MS) {
            return existing
        }

        return mutex.withLock {
            val recheck = cached
            val currentNow = System.currentTimeMillis()
            if (!forceRefresh && recheck != null && (currentNow - recheck.fetchedAtMs) < TOKEN_TTL_MS) {
                return@withLock recheck
            }

            val visitorData = innerTubeApi.getOrFetchVisitorData().orEmpty()
            val generated = withTimeoutOrNull(WEBVIEW_TIMEOUT_MS) {
                runWebViewBootstrap(visitorData)
            }
            if (generated != null) {
                cached = generated
            }
            generated
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun runWebViewBootstrap(fallbackVisitorData: String): PoTokenBundle? =
        withContext(Dispatchers.Main.immediate) {
            if (Looper.myLooper() != Looper.getMainLooper()) return@withContext null

            suspendCancellableCoroutine { cont ->
                val webView = runCatching { WebView(context) }.getOrNull()
                if (webView == null) {
                    cont.resume(null)
                    return@suspendCancellableCoroutine
                }

                var settled = false
                fun finish(bundle: PoTokenBundle?) {
                    if (settled) return
                    settled = true
                    runCatching {
                        webView.stopLoading()
                        webView.removeJavascriptInterface(BRIDGE_NAME)
                        webView.destroy()
                    }
                    if (cont.isActive) {
                        cont.resume(bundle)
                    }
                }

                val bridge = object {
                    @JavascriptInterface
                    fun onTokens(visitor: String?, poToken: String?) {
                        val resolvedVisitor = visitor?.takeIf { it.isNotBlank() } ?: fallbackVisitorData
                        val resolvedPoToken = poToken?.takeIf { it.isNotBlank() }
                        if (resolvedPoToken != null && resolvedVisitor.isNotBlank()) {
                            Handler(Looper.getMainLooper()).post {
                                finish(PoTokenBundle(visitorData = resolvedVisitor, poToken = resolvedPoToken))
                            }
                        }
                    }
                }

                runCatching {
                    webView.settings.javaScriptEnabled = true
                    webView.settings.domStorageEnabled = true
                    webView.settings.mediaPlaybackRequiresUserGesture = true
                    webView.addJavascriptInterface(bridge, BRIDGE_NAME)

                    webView.webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ) = super.shouldInterceptRequest(view, request)

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            view?.evaluateJavascript(EXTRACT_POTOKEN_JS) { _ -> }
                            Handler(Looper.getMainLooper()).postDelayed(
                                {
                                    view?.evaluateJavascript(EXTRACT_POTOKEN_JS) { _ -> }
                                },
                                2_500L,
                            )
                            Handler(Looper.getMainLooper()).postDelayed(
                                { finish(null) },
                                8_000L,
                            )
                        }
                    }

                    cont.invokeOnCancellation {
                        Handler(Looper.getMainLooper()).post { finish(null) }
                    }
                    webView.loadUrl("https://music.youtube.com/")
                }.onFailure { err ->
                    Log.w(TAG, "Hidden WebView poToken bootstrap unavailable: ${err.message}")
                    finish(null)
                }
            }
        }

    companion object {
        private const val TAG = "AndroidPoTokenSource"
        private const val BRIDGE_NAME = "FreeWavePoBridge"
        private const val TOKEN_TTL_MS = 6 * 60 * 60 * 1000L
        private const val WEBVIEW_TIMEOUT_MS = 12_000L

        private val EXTRACT_POTOKEN_JS = """
            (function() {
                try {
                    var visitor = (window.ytcfg && window.ytcfg.get) ? window.ytcfg.get('VISITOR_DATA') : '';
                    var po = '';
                    if (window.ytcfg && window.ytcfg.get) {
                        var sid = window.ytcfg.get('SERVICE_INTEGRITY_DIMENSIONS') || {};
                        po = sid.poToken || window.ytcfg.get('PO_TOKEN') || '';
                    }
                    if (!po && window.botguard && typeof window.botguard.bg === 'function') {
                        window.FreeWavePoBridge.onTokens(visitor || '', '');
                        return;
                    }
                    if (po) {
                        window.FreeWavePoBridge.onTokens(visitor || '', po);
                    }
                } catch (e) {}
            })();
        """.trimIndent()
    }
}
