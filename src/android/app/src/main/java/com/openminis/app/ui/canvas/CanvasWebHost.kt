package com.openminis.app.ui.canvas

import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File

/**
 * [T-canvas-deepening] Tuvalin WebView katmanı, CanvasScreen'den ayrılmış hali.
 *
 * Üstlendikleri:
 * - Büyük HTML'de bellek sınırı: [CanvasWebContent.plan] eşiği aşan sayfayı
 *   parça parça okuyup kısaltılmış önizleme dosyasına yazar.
 * - Renderer çökme koruması (Issue #341 sınıfı): [WebViewClient.onRenderProcessGone]
 *   true döner; [CanvasRendererGuard] izin verdiği sürece WebView yeni bir
 *   nesneyle yeniden yaratılır, uygulama çökmez. Üst üste çökmelerde yeniden
 *   deneme bırakılır ve kullanıcıya kalıcı hata bildirilir.
 * - Dış ağ politikası: [CanvasNetworkPolicy] izin vermiyorsa istek 403 döner.
 */
@Composable
fun CanvasWebHost(
    file: File,
    workspaceDir: File,
    viewport: CanvasViewport,
    allowExternal: Boolean,
    reloadKey: Int,
    devUrl: String?,
    htmlVisible: Boolean,
    modifier: Modifier = Modifier,
    onWebView: (WebView?) -> Unit,
    onConsoleError: (String) -> Unit,
    onRendererCrash: (Boolean) -> Unit,
) {
    val guard = remember { CanvasRendererGuard() }
    var generation by remember { mutableIntStateOf(0) }
    val plan = remember(file, reloadKey) { CanvasWebContent.plan(file, workspaceDir) }

    LaunchedEffect(plan.mode) {
        if (plan.mode == WebLoadMode.TRUNCATED_PREVIEW) onConsoleError("[canvas] large page truncated for preview")
    }

    key(generation) {
        AndroidView(
            modifier = modifier.then(if (htmlVisible) Modifier else Modifier.alpha(0f)),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = true
                    settings.setSupportZoom(false)
                    // Bellek dostu WebView ayarları: otomatik medya oynatma yok,
                    // çoklu pencere yok, disk önbelleği kapalı (içerik yerel).
                    settings.mediaPlaybackRequiresUserGesture = true
                    settings.setSupportMultipleWindows(false)
                    settings.cacheMode = WebSettings.LOAD_NO_CACHE
                    settings.useWideViewPort = viewport == CanvasViewport.DESKTOP
                    settings.loadWithOverviewMode = viewport == CanvasViewport.DESKTOP
                    webViewClient = object : WebViewClient() {
                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) = Unit

                        override fun onPageFinished(view: WebView?, url: String?) {
                            guard.onPageFinished()
                        }

                        // [T-canvas-deepening] Renderer çöktüğünde uygulamayı
                        // öldürmek yerine WebView'i yeniden yarat.
                        override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                            runCatching { (view?.parent as? ViewGroup)?.removeView(view) }
                            runCatching { view?.destroy() }
                            onWebView(null)
                            val recovered = guard.onRenderProcessGone(System.currentTimeMillis())
                            onRendererCrash(recovered)
                            if (recovered) generation++
                            return true
                        }

                        // [T-live-canvas-v2] Dış ağ yalnız kullanıcı izniyle.
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): WebResourceResponse? {
                            val u = request?.url?.toString().orEmpty()
                            if (CanvasNetworkPolicy.shouldBlock(u, allowExternal)) {
                                return WebResourceResponse(
                                    "text/plain", "utf-8", 403, "Blocked",
                                    emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)),
                                )
                            }
                            return null
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(msg: ConsoleMessage?): Boolean {
                            if (msg != null && msg.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                onConsoleError(
                                    "[${msg.messageLevel()}] ${msg.message()} " +
                                        "(${msg.sourceId()}:${msg.lineNumber()})"
                                )
                            }
                            return true
                        }
                    }
                    tag = -1
                    onWebView(this)
                }
            },
            update = { wv ->
                val target = devUrl ?: "file://${plan.file.absolutePath}"
                val tagValue = reloadKey * 31 + plan.mode.ordinal
                if (wv.tag != tagValue || wv.url != target) {
                    wv.tag = tagValue
                    wv.loadUrl(target)
                }
            },
        )
    }
}
