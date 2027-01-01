package com.openminis.app.screenuse.live

import android.content.Context
import android.util.Log
import com.openminis.app.debug.HeadlessChatRunner

/**
 * [T-canli-ekran-04-gorev] `delegate_task` görevini **tam ajan döngüsüne** çalıştırır.
 *
 * Kullanıcı "YouTube'a gir şu müziği aç" dediğinde kuyruğa giren `goal` için
 * ayrı bir ajan oturumu açılır (canlı oturum başına bir tane, tekrar kullanılır)
 * ve `HeadlessChatRunner.prompt(wait=true)` ile koşulur. Ajan oturumu uygulamanın
 * **tüm araçlarına** erişir (dosya, kabuk, kod, miynapp, ekip, plan…) — canlı
 * katmanın 30 eylem/dk sınırı burada yok; ajan kendi güvenlik kapılarından geçer.
 *
 * Sonuç [LiveTaskLedger]'a yazılır ve `announce` ile sesli bildirilir.
 */
internal object LiveTaskRunner {

    private const val TAG = "LiveTaskRunner"
    private const val TIMEOUT_MS = 180_000L

    @Volatile private var liveSessionId: String? = null

    /** Canlı oturum başına tek ajan oturumu (görevler arası bağlam sürekliliği). */
    suspend fun sessionFor(ctx: Context): String {
        liveSessionId?.let { return it }
        val id = runCatching { HeadlessChatRunner.ensureSession(ctx) }.getOrNull()
            ?: return ""
        runCatching { HeadlessChatRunner.applyModelOverride(ctx, id, null, null) }
        liveSessionId = id
        return id
    }

    fun reset() {
        liveSessionId = null
    }

    /**
     * Görevi çalıştır. Dönüş: `(başarılı, kısa özet)`.
     * [onProgress] çağrısı görev başlarken ve bitince yapılır (sesli anons için).
     */
    suspend fun runGoal(ctx: Context, goal: String, onProgress: (String) -> Unit = {}): Pair<Boolean, String> {
        val sid = sessionFor(ctx)
        if (sid.isBlank()) return false to "ajan oturumu açılamadı"
        onProgress("üzerindeyim: ${goal.take(60)}")
        val res = runCatching {
            HeadlessChatRunner.prompt(
                context = ctx,
                sessionId = sid,
                text = goal,
                wait = true,
                timeoutMs = TIMEOUT_MS,
            )
        }.getOrNull()
        if (res == null) {
            Log.w(TAG, "prompt threw for goal=${goal.take(40)}")
            return false to "ajan yanıt vermedi"
        }
        if (res.timedOut) return false to "zaman aşımı"
        val ok = res.status == "ok"
        val text = res.responseText?.trim().orEmpty()
        return ok to (text.ifEmpty { if (ok) "tamam" else "başarısız" }).take(300)
    }
}
