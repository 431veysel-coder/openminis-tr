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
import com.openminis.app.canvas.CanvasAgentQueue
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

    var htmlVisible by remember(sessionId) { mutableStateOf(true) }
    var showLayers by remember { mutableStateOf(false) }
    var showCheckpoints by remember { mutableStateOf(false) }
    var showExport by remember { mutableStateOf(false) }
    var rendererNotice by remember { mutableStateOf<String?>(null) }

    // Ensure the designer template exists before the first load (never overwrites).
    var entryFile by remember(sessionId) { mutableStateOf<File?>(null) }
    var hasCheckpoint by remember(sessionId) { mutableStateOf(CanvasCheckpoint.hasCheckpoint(workspaceDir)) }
    fun saveCanvasState() {
        val hidden = controller.hiddenLayers + if (htmlVisible) emptySet() else setOf(CanvasLayer.HTML)
        CanvasStateStore.save(workspaceDir, controller.exportState().copy(hiddenLayers = hidden.toList()))
    }
    LaunchedEffect(sessionId) {
        // [T-canvas-deepening] Uygulama kapatılıp açıldığında son hali geri yükle.
        CanvasStateStore.load(workspaceDir)?.let { saved ->
            controller.restoreState(saved, undoable = false)
            htmlVisible = CanvasLayer.HTML !in saved.hiddenLayers
        }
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
        bump()
    }
    // [T-canvas-deepening] Her değişiklikten kısa süre sonra durumu diske yaz.
    LaunchedEffect(tick, htmlVisible) {
        if (tick > 0) {
            kotlinx.coroutines.delay(300)
            saveCanvasState()
        }
    }
    androidx.compose.runtime.DisposableEffect(sessionId) {
        onDispose { saveCanvasState() }
    }
    // [T-canvas-deepening] Ajanın canvas_edit kuyruğunu tüket (geri alınabilir).
    LaunchedEffect(sessionId) {
        while (true) {
            kotlinx.coroutines.delay(700)
            val pending = CanvasAgentQueue.pending(workspaceDir)
            if (pending.isNotEmpty()) {
                for (f in pending) {
                    CanvasAgentQueue.read(f)?.let { controller.applyAgentEdit(it) }
                    CanvasAgentQueue.ack(f)
                }
                bump()
            }
        }
    }

    val gate = remember { CanvasRefreshGate() }
    var reloadKey by remember { mutableIntStateOf(0) }
    // [T-team-canvas] Ekip manifesti değişince köşe katmanı beklemeden yenilenir.
    var teamCanvasKey by remember { mutableIntStateOf(0) }
    LaunchedEffect(sessionId) {
        runCatching { FileChangeHub.watch(sessionId, context) }
        val projectRoot = CanvasPathGuard.projectRootOf(controller.entryRelative) ?: "designer"
        FileChangeHub.eventsFor(sessionId).collect { ev ->
            if (ev.guestPath.endsWith("/" + TeamCanvasStore.PATH)) teamCanvasKey++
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
            annotations = controller.visibleAnnotations(),
            projectRelative = project,
            entryRelative = controller.entryRelative,
            mode = controller.mode,
            selected = controller.selected,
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
            CanvasLocalCommand.SAVE -> { showCheckpoints = true }
            CanvasLocalCommand.CHECKPOINT -> { showCheckpoints = true }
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
            CanvasWebHost(
                file = file,
                workspaceDir = workspaceDir,
                viewport = viewport,
                allowExternal = prefs.allowExternal,
                reloadKey = reloadKey,
                devUrl = devPort?.let { CanvasDevServer.url(it) },
                htmlVisible = htmlVisible,
                modifier = previewModifier,
                onWebView = { webViewRef = it },
                onConsoleError = { line -> consoleErrors = consoleErrors + listOf(line) },
                onRendererCrash = { recovered ->
                    rendererNotice = if (recovered) {
                        context.getString(R.string.canvas_renderer_crashed)
                    } else {
                        context.getString(R.string.canvas_renderer_exhausted)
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
                        } else if (controller.tool == CanvasTool.SELECT) {
                            Modifier.pointerInput(tick) {
                                var handle = CanvasSelection.Handle.NONE
                                var last = CanvasPoint(0f, 0f)
                                detectDragGestures(
                                    onDragStart = { off ->
                                        if (canvasSize.width > 0 && canvasSize.height > 0) {
                                            val x = off.x / canvasSize.width
                                            val y = off.y / canvasSize.height
                                            val cur = controller.selected
                                            val h = cur?.let { CanvasSelection.handleAt(it, x, y) }
                                                ?.takeIf { it != CanvasSelection.Handle.NONE }
                                                ?: run {
                                                    controller.selectAt(x, y)
                                                    if (controller.selected != null) CanvasSelection.Handle.MOVE
                                                    else CanvasSelection.Handle.NONE
                                                }
                                            handle = h
                                            last = CanvasPoint(x, y)
                                            if (h != CanvasSelection.Handle.NONE) controller.beginTransform()
                                            bump()
                                        }
                                    },
                                    onDrag = { change, _ ->
                                        if (handle == CanvasSelection.Handle.NONE || canvasSize.width <= 0 || canvasSize.height <= 0) {
                                            return@detectDragGestures
                                        }
                                        val x = change.position.x / canvasSize.width
                                        val y = change.position.y / canvasSize.height
                                        when (handle) {
                                            CanvasSelection.Handle.MOVE -> controller.moveSelectedBy(x - last.x, y - last.y)
                                            CanvasSelection.Handle.ROTATE -> controller.selected?.let {
                                                controller.rotateSelectedBy(CanvasSelection.angleDelta(it, last.x, last.y, x, y))
                                            }
                                            CanvasSelection.Handle.SCALE -> controller.selected?.let { item ->
                                                val (sx, sy) = CanvasSelection.scaleFactorFor(item, x, y)
                                                controller.scaleSelectedBy(sx, sy)
                                            }
                                            CanvasSelection.Handle.NONE -> Unit
                                        }
                                        last = CanvasPoint(x, y)
                                    },
                                    onDragEnd = { controller.endTransform(); bump() },
                                    onDragCancel = { controller.endTransform(); bump() },
                                )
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
                                            controller.addAnnotation(s.copy(points = CanvasSelection.simplify(s.points)))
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
                drawAnnotations(all, size, controller.hiddenLayers)
                controller.selected?.let { drawSelection(it, size) }
            }
            }
        }

        // 3) Top strip: close, title, module buttons (CanvasTopBar.kt).
        CanvasTopStrip(
            title = stringResource(R.string.canvas_title),
            handsFreeOn = handsFreeOn,
            viewport = viewport,
            allowExternal = prefs.allowExternal,
            hasCheckpoint = hasCheckpoint,
            consoleErrorCount = consoleErrors.size,
            onClose = onClose,
            onAppMap = { showAppMap = true },
            onToggleHandsFree = { handsFreeOn = handsFree.toggle() },
            onHistory = { showHistory = true },
            onCheckpoints = { showCheckpoints = true },
            onExport = { showExport = true },
            onExportZip = {
                val root = CanvasPathGuard.projectRootOf(controller.entryRelative) ?: "designer"
                CanvasZipExport.export(workspaceDir, root)
                lastHeard = ""
            },
            onFiles = { showFiles = true },
            onViewport = { viewport = viewport.next() },
            onTemplates = { showTemplates = true },
            onToggleNetwork = { prefs = prefs.copy(allowExternal = !prefs.allowExternal); reloadKey++ },
            onRestoreCheckpoint = { restoreCheckpoint() },
            onConsole = { showConsoleDialog = true },
            onSnapshot = { captureSnapshot() },
            onRefresh = { reloadKey++; consoleErrors = emptyList() },
        )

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

        // [T-canvas-deepening] Renderer çökme bildirimi.
        rendererNotice?.let { notice ->
            Text(
                text = notice,
                color = Color(0xFFFFAB91),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 92.dp)
                    .background(Color(0xAA000000), RoundedCornerShape(8.dp))
                    .clickable { rendererNotice = null }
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
                    onLayers = { showLayers = true },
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

        // [T-team-canvas] Köşe katmanı: hangi rol hangi işte (.canvas/team.json).
        TeamCanvasOverlay(workspaceDir, teamCanvasKey, Modifier.align(Alignment.TopEnd).padding(top = 52.dp, end = 8.dp))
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

    if (showHistory) CanvasHistoryDialog(workspaceDir) { showHistory = false }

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
        CanvasTemplatesDialog(
            onPick = { k -> showTemplates = false; applyTemplate(k) },
            onDismiss = { showTemplates = false },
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

    if (showConsoleDialog) {
        CanvasConsoleDialog(consoleErrors, onDismiss = { showConsoleDialog = false }, onClear = { consoleErrors = emptyList() })
    }

    // [T-canvas-deepening] Katman paneli, adlandırılmış checkpoint ve dışa aktarma.
    if (showLayers) {
        CanvasLayersPanel(
            controller = controller,
            htmlVisible = htmlVisible,
            onHtmlVisibleChange = { htmlVisible = it },
            onChanged = { bump() },
            onDismiss = { showLayers = false },
        )
    }
    if (showCheckpoints) {
        CanvasCheckpointsDialog(
            workspaceDir = workspaceDir,
            controller = controller,
            entryFile = entryFile,
            onRestored = { reloadKey++; hasCheckpoint = CanvasCheckpoint.hasCheckpoint(workspaceDir) },
            onChanged = { bump() },
            onDismiss = { showCheckpoints = false },
        )
    }
    if (showExport) {
        CanvasExportDialog(
            workspaceDir = workspaceDir,
            entryRelative = controller.entryRelative,
            controller = controller,
            captureBitmap = {
                val wv = webViewRef
                if (wv != null && wv.width > 0 && wv.height > 0) {
                    runCatching {
                        val bmp = Bitmap.createBitmap(wv.width, wv.height, Bitmap.Config.ARGB_8888)
                        wv.draw(android.graphics.Canvas(bmp))
                        bmp
                    }.getOrNull()
                } else null
            },
            onDismiss = { showExport = false },
        )
    }

    // Stop listening if the engine finishes without a final callback.
    val recState by SpeechRecognitionManager.state.collectAsStateWithLifecycle()
    LaunchedEffect(recState) {
        if (listening && recState == RecognitionState.IDLE) listening = false
    }
}
