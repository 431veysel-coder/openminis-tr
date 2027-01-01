package com.openminis.app.screenuse.live

import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import com.openminis.app.accessibility.MinisAccessibilityService

/**
 * [T-canli-ekran-02-arac] Canlı oturumda modelin çağırdığı eylemleri gerçekten
 * yürüten yürütücü.
 *
 * Koruma katmanı ayrıdır: [LiveActionGuard] kararı verir, bu sınıf yalnız
 * **doğrulanmış** çağrıyı uygular. Sonuç sözlüğü modele döner:
 * `{ok:true, detail:"..."}` ya da `{ok:false, error:"..."}`.
 *
 * Koordinatlar ekran pikseli cinsindendir. Dokunma/kaydırma erişilebilirlik
 * `dispatchGesture` ile yapılır; `text` odaklı düzenlenebilir düğüme `ACTION_SET_TEXT`
 * uygular; `launch` paketi `getLaunchIntentForPackage` ile başlatır.
 */
object LiveActionExecutor {

    data class Result(val ok: Boolean, val detail: String = "", val error: String? = null)

    fun execute(ctx: Context, name: String, args: Map<String, Any?>): Result = when (name.lowercase()) {
        "screen_read" -> screenRead(ctx)
        "tap" -> tap(ctx, args)
        "swipe" -> swipe(ctx, args)
        "text" -> typeText(ctx, args)
        "key" -> key(ctx, args)
        "home" -> home()
        "launch" -> launch(ctx, args)
        "apps" -> apps(ctx)
        "notifications" -> Result(true, detail = "bildirim erişimi yok (NotificationListener açıksa genişler)")
        // [T-canli-ekran-06-vscreen] adımı kullanıcıya devret: açık sanal ekranın üst görevi
        // ana ekrana taşınır, "sana ihtiyacım var" bildirimi çıkar (HandoffController).
        "hand_to_user" -> handToUser(ctx, args)
        "stop_live" -> Result(true, detail = "stop_live")
        else -> Result(false, error = "bilinmeyen araç: $name")
    }

    private fun svc(): MinisAccessibilityService? =
        runCatching { MinisAccessibilityService.getInstance() }.getOrNull()

    private fun screenRead(ctx: Context): Result {
        val snap = runCatching {
            AccessibilityFrameSource().capture(scale = 0.3f, includeJpeg = false, includeTree = true)
        }.getOrNull()
        val text = snap?.treeText
        return if (text.isNullOrBlank()) Result(false, error = "ekran ağacı okunamadı (erişilebilirlik servisi kapalı olabilir)")
        else Result(true, detail = text.take(6000))
    }

    private fun num(args: Map<String, Any?>, key: String): Float? = when (val v = args[key]) {
        null -> null
        is Number -> v.toFloat()
        is String -> v.trim().toFloatOrNull()
        else -> null
    }

    private fun tap(ctx: Context, args: Map<String, Any?>): Result {
        val s = svc() ?: return Result(false, error = "erişilebilirlik servisi yok")
        val x = num(args, "x") ?: return Result(false, error = "tap: x gerekli")
        val y = num(args, "y") ?: return Result(false, error = "tap: y gerekli")
        val path = Path().apply { moveTo(x, y); lineTo(x, y) }
        val ok = s.dispatchSimpleGesture(path, 0L, 50L)
        return if (ok) Result(true, detail = "dokundu ($x,$y)") else Result(false, error = "dokunma başarısız")
    }

    private fun swipe(ctx: Context, args: Map<String, Any?>): Result {
        val s = svc() ?: return Result(false, error = "erişilebilirlik servisi yok")
        val x1 = num(args, "x1") ?: return Result(false, error = "swipe: x1 gerekli")
        val y1 = num(args, "y1") ?: return Result(false, error = "swipe: y1 gerekli")
        val x2 = num(args, "x2") ?: return Result(false, error = "swipe: x2 gerekli")
        val y2 = num(args, "y2") ?: return Result(false, error = "swipe: y2 gerekli")
        val dur = (num(args, "duration_ms") ?: 250f).toLong().coerceIn(80L, 2000L)
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        val ok = s.dispatchSimpleGesture(path, 0L, dur)
        return if (ok) Result(true, detail = "kaydırdı ($x1,$y1 → $x2,$y2)") else Result(false, error = "kaydırma başarısız")
    }

    private fun key(ctx: Context, args: Map<String, Any?>): Result {
        val s = svc() ?: return Result(false, error = "erişilebilirlik servisi yok")
        val raw = args["key"]?.toString()?.trim()?.lowercase().orEmpty()
        val action = when (raw) {
            "back", "geri" -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
            "home", "ana ekran" -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME
            "recents", "son uygulamalar" -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications", "bildirimler" -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            else -> null
        }
        if (action == null) return Result(false, error = "key: back|home|recents|notifications")
        val ok = s.performGlobalAction(action)
        return if (ok) Result(true, detail = "tuş: $raw") else Result(false, error = "tuş başarısız: $raw")
    }

    private fun home(): Result {
        val s = svc() ?: return Result(false, error = "erişilebilirlik servisi yok")
        val ok = s.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME)
        return if (ok) Result(true, detail = "ana ekran") else Result(false, error = "ana ekran başarısız")
    }

    private fun typeText(ctx: Context, args: Map<String, Any?>): Result {
        val text = args["text"]?.toString().orEmpty()
        if (text.isEmpty()) return Result(false, error = "text: metin gerekli")
        val s = svc() ?: return Result(false, error = "erişilebilirlik servisi yok")
        val root = runCatching { s.rootInActiveWindow }.getOrNull()
            ?: return Result(false, error = "odaklı pencere yok")
        val node = findEditable(root, 0) ?: return Result(false, error = "düzenlenebilir alan bulunamadı")
        // Parola alanına yazma yasak (Faz 0 güvenlik kuralı).
        if (runCatching { node.isPassword }.getOrDefault(false)) {
            return Result(false, error = "parola alanına yazmak yasak (hand_to_user önerilir)")
        }
        val ok = s.setNodeText(node, text)
        return if (ok) Result(true, detail = "yazdı: ${text.take(60)}") else Result(false, error = "yazma başarısız")
    }

    private fun findEditable(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
        if (node == null || depth > 12) return null
        val editable = runCatching { node.isEditable }.getOrDefault(false)
        val focused = runCatching { node.isFocused }.getOrDefault(false)
        if ((editable || focused) && runCatching { node.isVisibleToUser }.getOrDefault(true)) return node
        for (i in 0 until runCatching { node.childCount }.getOrDefault(0)) {
            val c = runCatching { node.getChild(i) }.getOrNull() ?: continue
            findEditable(c, depth + 1)?.let { return it }
        }
        return null
    }

    private fun launch(ctx: Context, args: Map<String, Any?>): Result {
        val raw = args["package"]?.toString()?.trim().orEmpty()
        if (raw.isEmpty()) return Result(false, error = "launch: package gerekli")
        val pm = ctx.packageManager
        val pkg = if (raw.contains('.')) raw else resolveAlias(ctx, raw)
        val intent: Intent? = runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull()
            ?: runCatching { pm.getLaunchIntentForPackage(raw) }.getOrNull()
        if (intent == null) return Result(false, error = "uygulama bulunamadı: $raw")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            ctx.startActivity(intent)
            Result(true, detail = "açtı: $pkg")
        }.getOrElse { Result(false, error = "açılamadı: ${it.message}") }
    }

    /** Ad → paket: kurulu uygulamaların etiketi ya da `live_commands_tr.json` eşlemesi. */
    private fun resolveAlias(ctx: Context, name: String): String {
        val n = name.lowercase()
        val pm = ctx.packageManager
        runCatching {
            val pkgs = pm.getInstalledApplications(0)
            for (app in pkgs) {
                val label = runCatching { pm.getApplicationLabel(app).toString() }.getOrDefault("")
                val pkg = app.packageName
                if (label.lowercase() == n || pkg.lowercase() == n || pkg.lowercase().endsWith(".$n")) return pkg
            }
        }
        return n
    }

    private fun apps(ctx: Context): Result {
        val pm = ctx.packageManager
        val list = runCatching {
            pm.getInstalledApplications(0)
                .filter { pm.getLaunchIntentForPackage(it.packageName) != null }
                .map { app ->
                    val label = runCatching { pm.getApplicationLabel(app).toString() }.getOrDefault(app.packageName)
                    "$label (${app.packageName})"
                }
                .sorted()
        }.getOrDefault(emptyList())
        return Result(true, detail = list.take(120).joinToString("; "))
    }


    /**
     * [T-canli-ekran-08-faz3-native] Yön adı ("up"/"down"/"left"/"right") → ekran
     * boyutundan oransal kaydırma koordinatları ("aşağı kaydır" model çağrısı olmadan çalışır).
     */
    fun swipeArgsFor(ctx: Context, dir: String): Map<String, Any?> {
        val dm = ctx.resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        return when (dir) {
            "up" -> mapOf("x1" to cx, "y1" to h * 0.72f, "x2" to cx, "y2" to h * 0.28f)
            "down" -> mapOf("x1" to cx, "y1" to h * 0.28f, "x2" to cx, "y2" to h * 0.72f)
            "left" -> mapOf("x1" to w * 0.8f, "y1" to cy, "x2" to w * 0.2f, "y2" to cy)
            else -> mapOf("x1" to w * 0.2f, "y1" to cy, "x2" to w * 0.8f, "y2" to cy)
        }
    }

    private fun handToUser(ctx: Context, args: Map<String, Any?>): Result {
        val screen = runCatching { com.openminis.app.vscreen.VirtualScreenManager.list().firstOrNull() }.getOrNull()
            ?: return Result(false, error = "açık sanal ekran yok — hand_to_user için önce virtual_screen create")
        val ctrl = runCatching { com.openminis.app.vscreen.VirtualScreenManager.handoffController(ctx) }.getOrNull()
            ?: return Result(false, error = "handoff denetleyicisi yok")
        val reason = args["reason"]?.toString().orEmpty().ifBlank { "bu adım sende" }
        val kind = com.openminis.app.vscreen.HandoffStateMachine.parseKind(args["kind"]?.toString()) ?: "other"
        return when (val out = ctrl.start(screen.displayId, kind, reason)) {
            is com.openminis.app.vscreen.HandoffController.StartOutcome.Started ->
                Result(true, detail = "kullanıcıya devredildi (display=${screen.displayId})")
            is com.openminis.app.vscreen.HandoffController.StartOutcome.AlreadyWaiting ->
                Result(true, detail = "zaten kullanıcıda (display=${screen.displayId})")
            is com.openminis.app.vscreen.HandoffController.StartOutcome.NoScreen ->
                Result(false, error = out.message)
            is com.openminis.app.vscreen.HandoffController.StartOutcome.MoveUnavailable ->
                Result(false, error = out.message)
            is com.openminis.app.vscreen.HandoffController.StartOutcome.MoveFailed ->
                Result(false, error = out.message)
        }
    }

    @Suppress("unused")
    private fun available(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP
}
