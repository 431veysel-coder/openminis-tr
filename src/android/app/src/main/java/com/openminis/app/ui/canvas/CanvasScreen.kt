package com.openminis.app.ui.canvas

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.openminis.app.R
import com.openminis.app.sandbox.FileChangeHub
import com.openminis.app.sandbox.SessionWorkspace
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openminis.app.speech.RecognitionState
import com.openminis.app.speech.SpeechRecognitionManager
import com.openminis.app.ui.theme.m3Icon
import kotlinx.coroutines.launch
import java.io.File

/**
 * [T-live-canvas] Canlı Tuval: tam ekran WebView + üzerine çizim katmanı +
 * sesli komut. Yeni LLM yolu açmaz; metin [onSendPrompt] ile sohbetin normal
 * kullanıcı mesajı yoluna gider ve ajan dosyaları düzenleyince
 * [FileChangeHub] debounce'lu bir yenileme tetikler.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CanvasScreen(
    sessionId: String,
    onSendPrompt: (String) -> Unit,
    onClose: () -> Unit,
    busy: Boolean = false,
    speak: (String) -> Unit = {},
    lastAssistantText: () -> String = { "" },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val workspaceDir = remember(sessionId) { SessionWorkspace.hostDir(context.filesDir, sessionId, "workspace") }
    val controller = remember(sessionId) { CanvasController() }
    // [T-live-canvas-v2] Oturum tercihleri (.canvas/prefs.json): viewport + kalem katmanı varsayılanı + harici ağ + max hands-free.
    var prefs by remember(sessionId) { mutableStateOf(CanvasPrefs.load(workspaceDir)) }
    // [T-live-canvas-v2] Her tercih değişimi `.canvas/prefs.json`'a yazılır.
    LaunchedEffect(prefs) { CanvasPrefs.save(workspaceDir, prefs) }

    // Recompose driver: controller is plain Kotlin (JVM-testable), this tick is
    // bumped after every mutation.
    var tick by remember { mutableIntStateOf(0) }
    fun bump() { tick = controller.version }

    // Ensure the designer template exists before the first load (never overwrites).
    var entryFile by remember(sessionId) { mutableStateOf<File?>(null) }
    var hasCheckpoint by remember(sessionId) { mutableStateOf(CanvasCheckpoint.hasCheckpoint(workspaceDir)) }
    LaunchedEffect(sessionId) {
        val rel = controller.entryRelative
        val resolved = CanvasPathGuard.resolve(workspaceDir, rel)
        if (resolved != null) {
            val f = resolved.host
            if (!f.exists()) {
                f.parentFile?.mkdirs()
                runCatching { f.writeText(CanvasPromptBuilder.templateHtml("Live canvas")) }
            }
            entryFile = f
        }
        hasCheckpoint = CanvasCheckpoint.hasCheckpoint(workspaceDir)
    }

    val gate = remember { CanvasRefreshGate() }
    var reloadKey by remember { mutableIntStateOf(0) }
    LaunchedEffect(sessionId) {
        runCatching { FileChangeHub.watch(sessionId, context) }
        val projectRoot = CanvasPathGuard.projectRootOf(controller.entryRelative) ?: "designer"
        FileChangeHub.eventsFor(sessionId).collect { ev ->
            if (CanvasPathGuard.affectsProject(ev.guestPath, projectRoot)) {
                if (gate.onEvent(System.currentTimeMillis())) reloadKey++
            }
        }
    }

    var drawing by remember { mutableStateOf(prefs.penLayerDefault) }
    var liveStroke by remember { mutableStateOf<CanvasAnnotation?>(null) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var noteAt by remember { mutableStateOf<CanvasPoint?>(null) }
    var noteText by remember { mutableStateOf("") }
    var listening by remember { mutableStateOf(false) }
    var lastHeard by remember { mutableStateOf("") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var consoleErrors by remember { mutableStateOf<List<String>>(emptyList()) }
    var viewport by remember { mutableStateOf(prefs.viewport) }
    var templateKind by remember { mutableStateOf(CanvasTemplates.Kind.BLANK) }
    var showFiles by remember { mutableStateOf(false) }
    var showTemplates by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var showAppMap by remember { mutableStateOf(false) }
    var showConsoleDialog by remember { mutableStateOf(false) }
    // [T-live-canvas-v2] 3. mod kataloğu: önce workspace kopyası, yoksa asset.
    val appMapScreens = remember(sessionId) {
        val ws = File(workspaceDir, CanvasAppMap.WORKSPACE_CATALOG)
        val text = if (ws.isFile) runCatching { ws.readText() }.getOrDefault("")
        else runCatching { context.assets.open(CanvasAppMap.ASSET).bufferedReader().use { it.readText() } }.getOrDefault("")
        CanvasAppMap.parse(text)
    }
    val handsFree = remember { CanvasHandsFreeCycle(maxRestarts = prefs.maxHandsFreeRestarts) }
    var handsFreeOn by remember { mutableStateOf(false) }
    var lastSpokenText by remember { mutableStateOf("") }
    var devPort by remember { mutableStateOf<Int?>(null) }

    /** [T-live-canvas] Gönderim öncesi geri dönüş noktası: anotasyon listesi + giriş dosyası. */
    fun writeCheckpoint() {
        runCatching {
            val dir = File(workspaceDir, ".canvas/checkpoint")
            dir.mkdirs()
            File(dir, "annotations.json").writeText(controller.exportJson())
            entryFile?.takeIf { it.exists() }?.let { src ->
                runCatching { src.copyTo(File(dir, src.name), overwrite = true) }
            }
        }
    }

    /** [T-live-canvas] WebView'in o anki görüntüsünü .canvas/snapshot.png'ye yazar. */
    fun captureSnapshot() {
        val wv = webViewRef ?: return
        runCatching {
            if (wv.width <= 0 || wv.height <= 0) return
            val bmp = Bitmap.createBitmap(wv.width, wv.height, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bmp)
            wv.draw(canvas)
            val dir = File(workspaceDir, ".canvas")
            dir.mkdirs()
            java.io.FileOutputStream(File(dir, "snapshot.png")).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            bmp.recycle()
        }
    }

    fun projectDir(): File {
        val root = CanvasPathGuard.projectRootOf(controller.entryRelative) ?: "designer"
        return File(workspaceDir, root)
    }

    fun applyTemplate(kind: CanvasTemplates.Kind) {
        templateKind = kind
        val f = entryFile
        if (f != null) {
            runCatching {
                f.parentFile?.mkdirs()
                f.writeText(CanvasTemplates.html(kind))
            }
            reloadKey++
        }
    }

    fun restoreCheckpoint() {
        val json = CanvasCheckpoint.loadAnnotations(workspaceDir)
        if (json != null) controller.restore(json)
        entryFile?.let { CanvasCheckpoint.restoreEntry(workspaceDir, it) }
        reloadKey++
        bump()
    }

    fun sendToAgent(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val project = CanvasPathGuard.projectRootOf(controller.entryRelative) ?: "designer"
        val prompt = CanvasPromptBuilder.build(
            transcript = trimmed,
            annotations = controller.annotations,
            projectRelative = project,
            entryRelative = controller.entryRelative,
            mode = controller.mode,
        )
        writeCheckpoint()
        hasCheckpoint = CanvasCheckpoint.hasCheckpoint(workspaceDir)
        // [T-live-canvas-v2] Değişiklik geçmişi satırı: dosya + zaman + istem.
        CanvasChangeHistory.append(workspaceDir, CanvasChange(controller.entryRelative, System.currentTimeMillis(), trimmed))
        handsFree.onSent()
        onSendPrompt(prompt)
        if (prefs.clearDrawingsOnSend) controller.clearAll()
        bump()
    }

    fun handleTranscript(text: String) {
        when (CanvasLocalCommands.parse(text)) {
            CanvasLocalCommand.UNDO -> { controller.undo(); bump() }
            CanvasLocalCommand.REDO -> { controller.redo(); bump() }
            CanvasLocalCommand.CLEAR -> { controller.clearAll(); bump() }
            CanvasLocalCommand.REFRESH -> reloadKey++
            CanvasLocalCommand.SAVE -> reloadKey = reloadKey // files are already on disk; nothing to flush
            CanvasLocalCommand.NONE -> sendToAgent(text)
        }
    }

    // [T-live-canvas-v2] Ajan turu bitince: TTS (prefs.tts, CanvasSpeech.pickReadable) + eller serbest yeniden dinleme.
    LaunchedEffect(busy) {
        if (!busy) {
            if (prefs.tts) {
                val reply = CanvasSpeech.pickReadable(
                    listOf("assistant" to lastAssistantText()),
                    maxChars = 220
                ) ?: ""
                if (reply.isNotEmpty() && reply != lastSpokenText) {
                    lastSpokenText = reply
                    speak(reply)
                }
            }
            if (handsFree.onBusyChanged(false)) {
                listening = true
                runCatching {
                    SpeechRecognitionManager.startRecording(
                        onPartialOrFinal = { text, isFinal ->
                            lastHeard = text
                            if (isFinal) {
                                listening = false
                                handleTranscript(text)
                            }
                        },
                        onError = { _, _ -> listening = false },
                    )
                }
            }
        }
    }

    // [T-live-canvas-v2] Yerel dev-server varsa file:// yerine onu göster.
    LaunchedEffect(reloadKey, controller.entryRelative) {
        val root = CanvasPathGuard.projectRootOf(controller.entryRelative) ?: "designer"
        devPort = CanvasDevServer.detect(File(workspaceDir, root))
    }

    BackHandler(enabled = true) {
        if (drawing) { drawing = false } else onClose()
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {

        val screenWidthDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
        val previewModifier =
            if (viewport.widthDp <= 0 || viewport.widthDp >= screenWidthDp) Modifier.fillMaxSize()
            else Modifier.fillMaxHeight().width(viewport.widthDp.dp)

        // 1) Live preview: local file in the session workspace.
        entryFile?.let { file ->
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            AndroidView(
                modifier = previewModifier,
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = true
                        settings.setSupportZoom(false)
                        // Desktop viewport: enable wide viewport for proper scaling
                        settings.useWideViewPort = viewport == CanvasViewport.DESKTOP
                        settings.loadWithOverviewMode = viewport == CanvasViewport.DESKTOP
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) = Unit

                            // [T-live-canvas-v2] Dış ağ yalnız kullanıcı izniyle (prefs.allowExternal).
                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: android.webkit.WebResourceRequest?,
                            ): android.webkit.WebResourceResponse? {
                                val u = request?.url?.toString().orEmpty()
                                if (CanvasNetworkPolicy.shouldBlock(u, prefs.allowExternal)) {
                                    return android.webkit.WebResourceResponse(
                                        "text/plain", "utf-8", 403, "Blocked",
                                        emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)),
                                    )
                                }
                                return null
                            }
                        }
                        webChromeClient = object : android.webkit.WebChromeClient() {
                            override fun onConsoleMessage(msg: android.webkit.ConsoleMessage?): Boolean {
                                if (msg != null && msg.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR) {
                                    consoleErrors = consoleErrors + listOf(
                                        "[${msg.messageLevel()}] ${msg.message()} (${msg.sourceId()}:${msg.lineNumber()})"
                                    )
                                }
                                return true
                            }
                        }
                        webViewRef = this
                        tag = -1
                    }
                },
                update = { wv ->
                    val target = devPort?.let { CanvasDevServer.url(it) } ?: "file://${file.absolutePath}"
                    if (wv.tag != reloadKey || wv.url != target) {
                        wv.tag = reloadKey
                        wv.loadUrl(target)
                    }
                },
            )
            }
        }

        // 2) Drawing layer — only intercepts touches while a tool is active.
        if (drawing) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Canvas(
                modifier = previewModifier
                    .onSizeChanged { canvasSize = it }
                    .then(
                        if (controller.tool == CanvasTool.NOTE) {
                            Modifier.pointerInput(tick) {
                                detectTapGestures { off ->
                                    if (canvasSize.width > 0 && canvasSize.height > 0) {
                                        noteAt = CanvasPoint(off.x / canvasSize.width, off.y / canvasSize.height)
                                        noteText = ""
                                    }
                                }
                            }
                        } else {
                            Modifier.pointerInput(controller.tool, tick) {
                                detectDragGestures(
                                    onDragStart = { off ->
                                        if (canvasSize.width > 0 && canvasSize.height > 0) {
                                            liveStroke = CanvasAnnotation(
                                                id = "s${System.nanoTime()}",
                                                tool = controller.tool,
                                                color = controller.color,
                                                width = controller.width,
                                                points = listOf(CanvasPoint(off.x / canvasSize.width, off.y / canvasSize.height)),
                                            )
                                        }
                                    },
                                    onDrag = { change, _ ->
                                        val s = liveStroke ?: return@detectDragGestures
                                        if (canvasSize.width > 0 && canvasSize.height > 0) {
                                            val p = CanvasPoint(
                                                change.position.x / canvasSize.width,
                                                change.position.y / canvasSize.height,
                                            )
                                            val last = s.points.lastOrNull()
                                            if (last == null || kotlin.math.abs(last.x - p.x) + kotlin.math.abs(last.y - p.y) > 0.002f) {
                                                liveStroke = s.copy(points = s.points + p)
                                            }
                                        }
                                    },
                                    onDragEnd = {
                                        val s = liveStroke
                                        if (s != null && (s.tool == CanvasTool.PEN || s.tool == CanvasTool.HIGHLIGHTER) && s.points.size >= CanvasController.MIN_STROKE_POINTS) {
                                            controller.addAnnotation(s)
                                        } else if (s != null && s.points.size >= 2) {
                                            controller.addAnnotation(s)
                                        }
                                        liveStroke = null
                                        bump()
                                    },
                                    onDragCancel = { liveStroke = null },
                                )
                            }
                        }
                    ),
            ) {
                val all = controller.annotations + listOfNotNull(liveStroke)
                drawAnnotations(all, size)
            }
            }
        }

        // 3) Top strip: close, mode label, refresh.
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .background(Color(0x66000000))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(onClick = onClose) {
                Icon(
                    m3Icon(Icons.Default.Close),
                    contentDescription = stringResource(R.string.canvas_close),
                    tint = Color.White,
                )
            }
            Text(
                text = stringResource(R.string.canvas_title),
                color = Color.White,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { showAppMap = true }) {
                Text(stringResource(R.string.canvas_app_map), color = Color.White)
            }
            TextButton(onClick = { handsFreeOn = handsFree.toggle() }) {
                Text(
                    stringResource(R.string.canvas_hands_free),
                    color = if (handsFreeOn) Color(0xFF80CBC4) else Color.White,
                )
            }
            TextButton(onClick = { showHistory = true }) {
                Text(stringResource(R.string.canvas_history), color = Color.White)
            }
            TextButton(onClick = {
                val root = CanvasPathGuard.projectRootOf(controller.entryRelative) ?: "designer"
                CanvasZipExport.export(workspaceDir, root)
                lastHeard = ""
            }) {
                Text(stringResource(R.string.canvas_export_zip), color = Color.White)
            }
            TextButton(onClick = { showFiles = true }) {
                Text(stringResource(R.string.canvas_files), color = Color.White)
            }
            TextButton(onClick = { viewport = viewport.next() }) {
                Text(
                    text = stringResource(
                        R.string.canvas_viewport,
                        stringResource(
                            when (viewport) {
                                CanvasViewport.FIT -> R.string.canvas_viewport_fit
                                CanvasViewport.PHONE -> R.string.canvas_viewport_phone
                                CanvasViewport.TABLET -> R.string.canvas_viewport_tablet
                                CanvasViewport.DESKTOP -> R.string.canvas_viewport_desktop
                            }
                        )
                    ),
                    color = Color.White,
                )
            }
            TextButton(onClick = { showTemplates = true }) {
                Text(stringResource(R.string.canvas_template), color = Color.White)
            }
            TextButton(
                onClick = { prefs = prefs.copy(allowExternal = !prefs.allowExternal); reloadKey++ },
                modifier = Modifier.background(if (prefs.allowExternal) Color(0xFF80CBC4) else Color.Transparent)
            ) {
                Text(
                    stringResource(R.string.canvas_network_external),
                    color = if (prefs.allowExternal) Color(0xFF80CBC4) else Color.White,
                )
            }
            if (hasCheckpoint) {
                TextButton(onClick = { restoreCheckpoint() }) {
                    Text(stringResource(R.string.canvas_restore_checkpoint), color = Color(0xFF80CBC4))
                }
            }
            if (consoleErrors.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.canvas_console_errors, consoleErrors.size),
                    color = Color(0xFFFFB74D),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showConsoleDialog = true }
                        .padding(horizontal = 8.dp),
                )
            }
            IconButton(onClick = { captureSnapshot() }) {
                Icon(
                    m3Icon(Icons.Default.CameraAlt),
                    contentDescription = stringResource(R.string.canvas_snapshot),
                    tint = Color.White,
                )
            }
            IconButton(onClick = { reloadKey++; consoleErrors = emptyList() }) {
                Icon(
                    m3Icon(Icons.Default.Refresh),
                    contentDescription = stringResource(R.string.canvas_refresh),
                    tint = Color.White,
                )
            }
        }

        // [T-live-canvas-v2] Dış ağ kapalıyken küçük uyarı şeridi (dokun → izin ver).
        val allowExternal = prefs.allowExternal
        if (CanvasNetworkPolicy.shouldBlock("https://example.com", allowExternal)) {
            Text(
                text = stringResource(R.string.canvas_network_blocked),
                color = Color(0xFFFFD54F),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(top = 56.dp, start = 12.dp)
                    .background(Color(0x88000000), RoundedCornerShape(8.dp))
                    .clickable { prefs = prefs.copy(allowExternal = true); reloadKey++ }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        // [T-live-canvas-v2] Ajan çalışırken üstte "değiştiriyor…" şeridi.
        if (busy) {
            Text(
                text = stringResource(R.string.canvas_busy),
                color = Color(0xFF90CAF9),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 56.dp)
                    .background(Color(0xAA000000), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }

        // 4) Bottom cluster: mic + pen FAB (+ tool palette when open).
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (drawing) {
                CanvasPalette(
                    controller = controller,
                    tick = tick,
                    onChanged = { bump() },
                    onUndo = { controller.undo(); bump() },
                    onRedo = { controller.redo(); bump() },
                    onClear = { controller.clearAll(); bump() },
                )
                Spacer(Modifier.height(10.dp))
            }
            if (lastHeard.isNotBlank()) {
                Text(
                    text = lastHeard,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .background(Color(0x66000000), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
                Spacer(Modifier.height(10.dp))
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Surface(shape = CircleShape, color = Color(0xCC1F2937)) {
                    IconButton(
                        onClick = {
                            if (!drawing) {
                                drawing = true
                            } else {
                                drawing = false
                                controller.tool = CanvasTool.PEN
                            }
                            bump()
                        },
                        modifier = Modifier.size(56.dp),
                    ) {
                        Icon(
                            m3Icon(if (drawing) Icons.Default.Add else Icons.Default.Edit),
                            contentDescription = stringResource(R.string.canvas_pen),
                            tint = if (drawing) Color(0xFF00E5FF) else Color.White,
                        )
                    }
                }
                Surface(shape = CircleShape, color = if (listening) Color(0xFFDC2626) else Color(0xFF2563EB)) {
                    IconButton(
                        onClick = {
                            if (listening) {
                                runCatching { SpeechRecognitionManager.stopRecording() }
                                listening = false
                            } else {
                                lastHeard = ""
                                listening = true
                                scope.launch {
                                    runCatching {
                                        SpeechRecognitionManager.startRecording(
                                            onPartialOrFinal = { text, isFinal ->
                                                lastHeard = text
                                                if (isFinal) {
                                                    listening = false
                                                    handleTranscript(text)
                                                }
                                            },
                                            onError = { _, _ -> listening = false },
                                        )
                                    }
                                }
                            }
                        },
                        modifier = Modifier.size(72.dp),
                    ) {
                        Icon(
                            m3Icon(if (listening) Icons.Default.Stop else Icons.Default.Mic),
                            contentDescription = stringResource(R.string.canvas_mic),
                            tint = Color.White,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                }
                Surface(shape = CircleShape, color = Color(0xCC1F2937)) {
                    IconButton(
                        onClick = { sendToAgent(lastHeard) },
                        enabled = lastHeard.isNotBlank(),
                        modifier = Modifier.size(56.dp),
                    ) {
                        Icon(
                            m3Icon(Icons.AutoMirrored.Filled.Send),
                            contentDescription = stringResource(R.string.canvas_send),
                            tint = if (lastHeard.isNotBlank()) Color.White else Color(0x66FFFFFF),
                        )
                    }
                }
            }
        }
    }

    // [T-live-canvas-v2] Uygulama Haritası (3. mod): ekran kataloğu + change-request.
    if (showAppMap) {
        CanvasAppMapDialog(
            screens = appMapScreens,
            workspaceDir = workspaceDir,
            onDismiss = { showAppMap = false },
            onPreview = { scr ->
                // "Şimdi" iskeletini geçici dosyaya yazıp WebView'e yükle.
                val f = File(workspaceDir, "designer/.canvas/appmap-preview.html")
                runCatching { f.parentFile?.mkdirs(); f.writeText(CanvasAppMap.renderPreviewHtml(scr)) }
                showAppMap = false
                entryFile = f
                reloadKey++
            },
        )
    }

    // [T-live-canvas-v2] Değişiklik geçmişi (dosya + zaman + istem) — arama desteği.
    if (showHistory) {
        var historyQuery by remember { mutableStateOf("") }
        val rows = remember(showHistory, historyQuery) { CanvasChangeHistory.read(workspaceDir, 50, historyQuery) }
        AlertDialog(
            onDismissRequest = { showHistory = false; historyQuery = "" },
            title = { Text(stringResource(R.string.canvas_history)) },
            text = {
                Column(modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                ) {
                    // Search box
                    OutlinedTextField(
                        value = historyQuery,
                        onValueChange = { historyQuery = it },
                        label = { Text("Ara...") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        singleLine = true,
                    )
                    if (rows.isEmpty()) {
                        Text(stringResource(R.string.canvas_history_empty), modifier = Modifier.padding(vertical = 16.dp))
                    }
                    for (r in rows) {
                        Text(
                            text = r.file + " · " + r.prompt.replace("\n", " ").take(120),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(vertical = 6.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showHistory = false; historyQuery = "" }) { Text(stringResource(R.string.canvas_close)) }
            },
        )
    }

    // [T-live-canvas-v2] Dosya ağacı çekmecesi.
    if (showFiles) {
        CanvasFilesDialog(
            sessionId = sessionId,
            workspaceDir = workspaceDir,
            projectDir = projectDir(),
            projectRelative = CanvasPathGuard.projectRootOf(controller.entryRelative) ?: "designer",
            onDismiss = { showFiles = false },
            onEditRequest = { rel ->
                val guest = CanvasPathGuard.guestPath(
                    (CanvasPathGuard.projectRootOf(controller.entryRelative)?.let { "$it/$rel" }) ?: rel
                ) ?: rel
                sendToAgent("Edit $guest")
            },
        )
    }

    // [T-live-canvas-v2] Hazır şablon seçimi (giriş dosyasının üzerine yazar).
    if (showTemplates) {
        AlertDialog(
            onDismissRequest = { showTemplates = false },
            title = { Text(stringResource(R.string.canvas_template)) },
            text = {
                Column {
                    for (k in CanvasTemplates.Kind.entries) {
                        Text(
                            text = stringResource(
                                when (k) {
                                    CanvasTemplates.Kind.BLANK -> R.string.canvas_tpl_blank
                                    CanvasTemplates.Kind.LANDING -> R.string.canvas_tpl_landing
                                    CanvasTemplates.Kind.PORTFOLIO -> R.string.canvas_tpl_portfolio
                                    CanvasTemplates.Kind.APP_SCREEN -> R.string.canvas_tpl_app
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showTemplates = false; applyTemplate(k) }
                                .padding(vertical = 10.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTemplates = false }) { Text(stringResource(R.string.canvas_cancel)) }
            },
        )
    }

    // Note dialog (NOTE tool tap).
    noteAt?.let { at ->
        AlertDialog(
            onDismissRequest = { noteAt = null },
            title = { Text(stringResource(R.string.canvas_note_title)) },
            text = {
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        controller.addNote(at.x, at.y, noteText)
                        noteAt = null
                        bump()
                    }),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    controller.addNote(at.x, at.y, noteText)
                    noteAt = null
                    bump()
                }) { Text(stringResource(R.string.canvas_add)) }
            },
            dismissButton = {
                TextButton(onClick = { noteAt = null }) { Text(stringResource(R.string.canvas_cancel)) }
            },
        )
    }

    // [T-live-canvas-v2] WebView konsol hataları dialogu.
    if (showConsoleDialog) {
        AlertDialog(
            onDismissRequest = { showConsoleDialog = false },
            title = { Text("Console Errors") },
            text = {
                Column(modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                ) {
                    if (consoleErrors.isEmpty()) {
                        Text("No console errors", modifier = Modifier.padding(vertical = 16.dp))
                    }
                    for (err in consoleErrors) {
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showConsoleDialog = false }) { Text("Close") }
            },
            dismissButton = {
                TextButton(onClick = { showConsoleDialog = false; consoleErrors = emptyList() }) { Text("Clear & Close") }
            },
        )
    }

    // Stop listening if the engine finishes without a final callback.
    val recState by SpeechRecognitionManager.state.collectAsStateWithLifecycle()
    LaunchedEffect(recState) {
        if (listening && recState == RecognitionState.IDLE) listening = false
    }
}
