package com.openminis.app.ui.miniapp

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.openminis.app.R
import com.openminis.app.miniapp.MiniApp
import com.openminis.app.miniapp.MiniAppBridge
import com.openminis.app.miniapp.MiniAppJsBridge
import com.openminis.app.miniapp.MiniAppHtml
import com.openminis.app.miniapp.MiniAppLiveAssist
import com.openminis.app.miniapp.MiniAppScripts
import com.openminis.app.miniapp.MiniAppStorage
import com.openminis.app.miniapp.MiniAppStore
import com.openminis.app.service.SessionActivityTracker
import com.openminis.app.ui.theme.m3Icon

/**
 * [T-miniapp-library] [T-miniapp-scripts] Mini uygulama görüntüleyici —
 * bir web/HTML mini uygulamasını "uygulama gibi" tam ekran açar.
 *
 * - `MiniApp.kind == "web"` için `value`: HTML metni, `minis://workspace/...`,
 *   mutlak dosya yolu ya da `files/miniapps/web/<appId>/index.html`.
 * - Sayfa yüklenince uygulamanın **js betikleri** WebView'a enjekte edilir.
 * - **shell betikleri** (`onOpen`) açılışta oturum sandbox'ında koşar.
 * - Başlıktaki `</>` düğmesi betik panelini açar (ekle / çalıştır / sil).
 */
@SuppressLint("SetJavaScriptEnabled")
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun MiniAppViewerScreen(
    appId: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var app by remember { mutableStateOf<MiniApp?>(null) }
    var reload by remember { mutableStateOf(0) }
    var showScripts by remember { mutableStateOf(false) }
    var scriptVersion by remember { mutableStateOf(0) }
    // [T-miniapp-live] canlı destek paneli + model düzenlemesiyle anında yenileme
    var showLive by remember { mutableStateOf(false) }
    val assistState by MiniAppLiveAssist.state.collectAsStateWithLifecycle()
    LaunchedEffect(assistState.version) {
        if (assistState.version > 0) reload++
    }

    LaunchedEffect(appId) {
        MiniAppStore.ensureLoaded(context)
        val a = MiniAppStore.find(context, appId)
        app = a
        // [T-miniapp-scripts] uygulama açılışında koşacak shell betikleri
        if (a != null) {
            val sid = SessionActivityTracker.activeSessions.value.firstOrNull()
                ?: SessionActivityTracker.presentSessions.value.firstOrNull()
            MiniAppScripts.runOnOpenShell(context, a.id, sid)
        }
    }

    val resolved = remember(app, reload, scriptVersion) {
        app?.let { MiniAppHtml.resolve(context, it, preferStorage = true) }
    }
    val jsToInject = remember(app, scriptVersion) {
        app?.let { MiniAppScripts.enabledJs(context, it.id) }.orEmpty()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(app?.name ?: stringResource(R.string.miniapp_drawer_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            m3Icon(Icons.AutoMirrored.Filled.ArrowBack),
                            contentDescription = stringResource(R.string.miniapp_close),
                        )
                    }
                },
                actions = {
                    // [T-miniapp-live] canlı destek: seçili modeller uygulamayı görür/düzenler
                    IconButton(onClick = { showLive = true }) {
                        Icon(
                            m3Icon(Icons.Filled.AutoFixHigh),
                            contentDescription = stringResource(R.string.miniapp_live_title),
                        )
                    }
                    IconButton(onClick = { showScripts = true }) {
                        Icon(
                            m3Icon(Icons.Filled.Code),
                            contentDescription = stringResource(R.string.miniapp_scripts_title),
                        )
                    }
                    IconButton(onClick = { reload++ }) {
                        Icon(
                            m3Icon(Icons.Filled.Refresh),
                            contentDescription = stringResource(R.string.miniapp_reload),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            val r = resolved
            if (r == null) {
                Text(
                    text = stringResource(R.string.miniapp_web_missing),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(24.dp),
                )
            } else {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    update = { wv ->
                        if (wv.tag == null) {
                            wv.tag = r
                            // [T-miniapp-bridge] JS köprüsü uygulama başına açılır (varsayılan kapalı).
                            val bridgeOn = app != null && MiniAppBridge.enabled(context, app!!.id)
                            if (bridgeOn) {
                                wv.addJavascriptInterface(MiniAppJsBridge(context, app!!.id), MiniAppBridge.BRIDGE_NAME)
                            }
                            // [T-miniapp-webview-hardening] file:// kapalı: içerik yalnızca
                            // WebViewAssetLoader'ın asset kökeninden servis edilir.
                            wv.settings.javaScriptEnabled = true
                            wv.settings.domStorageEnabled = true
                            wv.settings.allowFileAccess = false
                            wv.settings.allowContentAccess = false
                            wv.settings.loadWithOverviewMode = true
                            wv.settings.useWideViewPort = true
                            val loader = r.assetLoader(context)
                            wv.webViewClient = object : WebViewClient() {
                                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                                    loader?.shouldInterceptRequest(request.url)

                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                                    !MiniAppHtml.allowNavigation(request.url?.toString())

                                override fun onPageFinished(view: WebView, url: String?) {
                                    super.onPageFinished(view, url)
                                    if (bridgeOn) runCatching { view.evaluateJavascript(MiniAppBridge.JS_SHIM, null) }
                                    // [T-miniapp-scripts] js betikleri her yüklemede enjekte edilir.
                                    jsToInject.forEach { body ->
                                        runCatching { view.evaluateJavascript(body, null) }
                                    }
                                }
                            }
                            r.loadInto(wv, context)
                        }
                    },
                    factory = { ctx -> WebView(ctx).apply { settings.javaScriptEnabled = true } },
                )
            }
        }
    }

    if (showLive && app != null) {
        MiniAppLiveSheet(
            appId = app!!.id,
            appName = app!!.name,
            onDismiss = { showLive = false },
            onApplied = { scriptVersion++ },
        )
    }

    if (showScripts && app != null) {
        MiniAppScriptsSheet(
            appId = app!!.id,
            appName = app!!.name,
            onDismiss = { showScripts = false },
            onChanged = { scriptVersion++ },
        )
    }
}

/** [T-miniapp-storage] Uygulama dosya deposunun kısa özeti (çekmece için). */
internal fun storageSummary(context: android.content.Context, appId: String): String {
    val st = MiniAppStorage.stats(context, appId)
    if (st.fileCount == 0) return ""
    val kb = (st.bytes / 1024).coerceAtLeast(1)
    return "${st.fileCount} files · ${kb} KB"
}
