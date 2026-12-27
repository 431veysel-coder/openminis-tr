package com.openminis.app.miniapp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.openminis.app.sandbox.ExecutionCoordinator
import com.openminis.app.service.OverlayComposeBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * [T-mini-apps] Mini uygulama çalıştırıcı — çekmece, UiPatch eylemi ve
 * `miniapp` aracı aynı yolu kullanır.
 *
 * Türler:
 *  - `prompt`  : sohbete istem gönderir (OverlayComposeBus) ve sohbeti açar
 *  - `route`   : `minis://route/<value>` ile uygulama içi ekrana gider
 *  - `url`     : dış bağlantıyı açar
 *  - `copy`    : metni panoya kopyalar
 *  - `text`    : kısa bildirim (Toast) gösterir
 *  - `miniapp` : BAŞKA bir mini uygulamayı çalıştırır (bileşen bağlantısı, en fazla 3 derinlik)
 *  - `shell`   : oturum sandbox'ında komut çalıştırır ([args] = ek argümanlar)
 *  - `tool`    : `android-*` / `minis-*` CLI komutu çalıştırır (ör. android-toast)
 */
object MiniAppRunner {

    private const val MAX_DEPTH = 3
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Uygulamayı çalıştırır; sonuç mesajını döner (Toast de gösterilir). */
    fun run(context: Context, idOrName: String, sessionId: String? = null): String {
        val app = MiniAppStore.find(context, idOrName)
        if (app == null) {
            toast(context, "Mini uygulama bulunamadı: $idOrName")
            return "Mini uygulama bulunamadı: $idOrName"
        }
        if (!app.enabled) {
            toast(context, "${app.name} kapalı")
            return "${app.name} kapalı"
        }
        return runApp(context, app, sessionId, depth = 0)
    }

    private fun runApp(context: Context, app: MiniApp, sessionId: String?, depth: Int): String {
        val ctx = context.applicationContext
        return when (app.kind) {
            "prompt" -> {
                val sid = sessionId
                if (sid.isNullOrBlank()) {
                    toast(ctx, "${app.name}: sohbet oturumu yok")
                    "sohbet oturumu yok"
                } else {
                    OverlayComposeBus.submit(sid, app.value)
                    openRoute(ctx, com.openminis.app.navigation.Routes.chat(sid))
                    "istek sohbete gönderildi"
                }
            }
            "route" -> { openRoute(ctx, app.value); "rota açıldı: ${app.value}" }
            "url" -> {
                runCatching {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(app.value)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                }.onFailure { toast(ctx, "URL açılamadı") }
                "url açıldı"
            }
            "copy" -> {
                runCatching {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText(app.name, app.value))
                }
                toast(ctx, "Kopyalandı: ${app.name}")
                "panoya kopyalandı"
            }
            "text" -> { toast(ctx, app.value.ifBlank { app.name }); "gösterildi" }
            // [T-miniapp-library] Web/HTML mini uygulaması: çekmeceden bir uygulama gibi açılır.
            "web" -> {
                runCatching {
                    openRoute(ctx, com.openminis.app.navigation.Routes.miniAppViewer(app.id))
                }.onFailure { toast(ctx, "Uygulama açılamadı") }
                "uygulama açıldı: ${app.name}"
            }
            "miniapp" -> {
                if (depth >= MAX_DEPTH) return "zincir derinliği aşıldı"
                val target = MiniAppStore.find(ctx, app.value)
                if (target == null) { toast(ctx, "Hedef mini uygulama yok: ${app.value}"); "hedef yok" }
                else runApp(ctx, target, sessionId, depth + 1)
            }
            "shell", "tool" -> {
                val sid = sessionId
                if (sid.isNullOrBlank()) {
                    toast(ctx, "${app.name}: oturum yok (sandbox komutu çalıştırılamadı)")
                    "oturum yok"
                } else {
                    val cmd = if (app.kind == "shell") app.value else "minis ${app.value}"
                    val full = if (app.args.isNotBlank()) "$cmd ${app.args}" else cmd
                    scope.launch {
                        val out = withContext(Dispatchers.IO) {
                            runCatching { ExecutionCoordinator.execute(sid, full, timeout = 60_000L).output }
                                .getOrElse { "hata: ${it.message}" }
                        }
                        toast(ctx, out.take(120).ifBlank { "tamam" })
                    }
                    "komut çalıştırılıyor"
                }
            }
            else -> { toast(ctx, "bilinmeyen tür: ${app.kind}"); "bilinmeyen tür" }
        }
    }

    private fun openRoute(context: Context, route: String) {
        runCatching {
            val uri = Uri.parse("minis://route/" + Uri.encode(route))
            val intent = Intent(Intent.ACTION_VIEW, uri)
                .setPackage(context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            context.startActivity(intent)
        }
    }

    private fun toast(context: Context, text: String) {
        runCatching {
            val app = context.applicationContext
            ContextCompat.getMainExecutor(app).execute {
                Toast.makeText(app, text, Toast.LENGTH_SHORT).show()
            }
        }
    }
}
