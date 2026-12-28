package com.openminis.app.ui.miniapp

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.openminis.app.miniapp.MiniApp
import com.openminis.app.miniapp.MiniAppHtml
import com.openminis.app.miniapp.platform.MiniAppBridgeV2
import com.openminis.app.miniapp.platform.MiniAppJsShim
import com.openminis.app.miniapp.platform.MiniAppPlatformStore
import com.openminis.app.ui.theme.m3Icon

/**
 * [T-miniapp-platform] `ui: "web"` MiniApp çalışma ekranı.
 *
 * index.html dosyası güvenli asset kökeniyle yüklenir; `window.MinisHost`
 * üzerinden izin denetimli [MiniAppBridgeV2]'ye bağlanır ve [MiniAppJsShim.WEB_SHIM]
 * `window.minis` Promise API'sini + olay döngüsünü + yaşam döngüsü kancalarını kurar.
 */
@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiniAppWebRuntimeScreen(appId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val manifest = remember(appId) { MiniAppPlatformStore.manifest(context, appId) }
    val record = remember(appId) { MiniAppPlatformStore.get(context, appId) }
    var error by remember { mutableStateOf<String?>(null) }
    val webViewRef = remember { arrayOfNulls<WebView>(1) }
    // [T-miniapp-platform] <input type="file"> için dosya seçici.
    val pendingFileCallback = remember { arrayOfNulls<ValueCallback<Array<Uri>>>(1) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val cb = pendingFileCallback[0]
        pendingFileCallback[0] = null
        cb?.onReceiveValue(if (uri != null) arrayOf(uri) else emptyArray())
    }
    val lifecycleOwner = LocalLifecycleOwner.current

    var reloadKey by remember { mutableStateOf(0) }
    LaunchedEffect(appId) {
        if (record != null && (!record.enabled || record.suspended)) {
            error = "Uygulama devre dışı veya askıda — yöneticiden açın."
        }
    }
    // [T-miniapp-platform] hot reload: index.html / main.js değişince WebView'ı yenile.
    LaunchedEffect(appId) {
        fun stamp(): Long {
            val dir = com.openminis.app.miniapp.MiniAppStorage.appDir(context, appId)
            return dir.walkTopDown().filter { it.isFile && !it.path.contains("/data/") }
                .sumOf { it.lastModified() * 31 + it.length() }
        }
        var last = stamp()
        while (true) {
            kotlinx.coroutines.delay(1500)
            val now = stamp()
            if (now != last) { last = now; reloadKey++ }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            val wv = webViewRef[0] ?: return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_RESUME -> wv.evaluateJavascript("window.__minisHook && window.__minisHook('onResume')", null)
                Lifecycle.Event.ON_PAUSE -> wv.evaluateJavascript("window.__minisHook && window.__minisHook('onPause')", null)
                Lifecycle.Event.ON_STOP -> wv.evaluateJavascript("window.__minisHook && window.__minisHook('onStop')", null)
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(manifest?.name ?: appId) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(m3Icon(Icons.AutoMirrored.Filled.ArrowBack), contentDescription = "Geri") }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (error != null) {
                Text(error!!, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
            } else {
                androidx.compose.runtime.key(reloadKey) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        val wv = WebView(ctx)
                        wv.settings.javaScriptEnabled = true
                        wv.settings.domStorageEnabled = true
                        wv.settings.allowFileAccess = false
                        wv.settings.allowContentAccess = false
                        wv.webChromeClient = object : WebChromeClient() {
                            override fun onShowFileChooser(
                                webView: WebView?,
                                filePathCallback: ValueCallback<Array<Uri>>?,
                                fileChooserParams: FileChooserParams?,
                            ): Boolean {
                                pendingFileCallback[0]?.onReceiveValue(null)
                                pendingFileCallback[0] = filePathCallback
                                return runCatching {
                                    filePicker.launch(fileChooserParams?.acceptTypes?.firstOrNull()?.takeIf { it.contains("/") } ?: "*/*")
                                    true
                                }.getOrElse {
                                    pendingFileCallback[0] = null
                                    false
                                }
                            }
                        }
                        wv.webViewClient = object : WebViewClient() {
                            override fun onRenderProcessGone(view: WebView?, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                                com.openminis.app.miniapp.platform.MiniAppAudit.onCrash(context, appId, "webview render süreci öldü")
                                runCatching { view?.destroy() }
                                reloadKey++
                                return true
                            }

                            override fun shouldOverrideUrlLoading(view: WebView?, request: android.webkit.WebResourceRequest?): Boolean {
                                return !MiniAppHtml.allowNavigation(request?.url?.toString())
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                view?.evaluateJavascript(MiniAppJsShim.WEB_SHIM, null)
                                view?.evaluateJavascript("window.__minisHook && window.__minisHook('onStart')", null)
                                view?.evaluateJavascript("window.__minisHook && window.__minisHook('onResume')", null)
                            }
                        }
                        wv.addJavascriptInterface(object {
                            @JavascriptInterface
                            fun call(method: String, argsJson: String): String =
                                MiniAppBridgeV2.dispatch(context, appId, method, argsJson)
                        }, MiniAppJsShim.ANDROID_BRIDGE_NAME)
                        webViewRef[0] = wv
                        val stub = MiniApp(id = appId, name = manifest?.name ?: appId, kind = "web", value = manifest?.html ?: "index.html")
                        val res = MiniAppHtml.resolve(context, stub, preferStorage = true)
                        if (res != null) {
                            wv.webViewClient = object : WebViewClient() {
                                override fun onRenderProcessGone(view: WebView?, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                                    com.openminis.app.miniapp.platform.MiniAppAudit.onCrash(context, appId, "webview render süreci öldü")
                                    runCatching { view?.destroy() }
                                    reloadKey++
                                    return true
                                }

                                override fun shouldOverrideUrlLoading(view: WebView?, request: android.webkit.WebResourceRequest?): Boolean {
                                    return !MiniAppHtml.allowNavigation(request?.url?.toString())
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    view?.evaluateJavascript(MiniAppJsShim.WEB_SHIM, null)
                                    view?.evaluateJavascript("window.__minisHook && window.__minisHook('onStart')", null)
                                    view?.evaluateJavascript("window.__minisHook && window.__minisHook('onResume')", null)
                                }

                                override fun shouldInterceptRequest(view: WebView?, request: android.webkit.WebResourceRequest?) =
                                    res.assetLoader(context)?.shouldInterceptRequest(request!!.url)
                            }
                            res.loadInto(wv, context)
                        } else {
                            error = "index.html bulunamadı"
                        }
                        wv
                    },
                )
                }
            }
        }
    }
}
