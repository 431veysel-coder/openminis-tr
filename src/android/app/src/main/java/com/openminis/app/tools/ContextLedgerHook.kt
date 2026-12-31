package com.openminis.app.tools

import android.content.Context
import com.openminis.app.data.ContextLedger
import java.io.File

/**
 * [T-baglam-kanca] `file_write` / `file_edit` / `multi_edit` başarılı olduktan
 * sonra çağrılan tek nokta: yazılan/edilen dosya dış bellek defterine düşer.
 *
 * Neden: defter (ContextLedger) Faz 0'da vardı ama satır yalnız ajan elle
 * `context action=defter_guncelle` çağırınca yazılıyordu. Ajan unutunca defter
 * boş kalıyordu. Kanca bunu otomatiğe bağlar; ajanın elle çağırması hâlâ
 * mümkün ve satır günceller (aynı yol = tek satır).
 *
 * Best-effort: deftere yazma başarısız olsa bile aracın sonucu değişmez —
 * dosya yazıldıysa "yazıldı" der.
 */
internal object ContextLedgerHook {
    /** Üstünde defter için dosya içeriği okunmaz; satır yine düşer (özet + durum). */
    private const val READ_LIMIT_BYTES = 1L * 1024 * 1024

    fun record(
        context: Context,
        sessionId: String,
        displayPath: String,
        file: File,
        summary: String,
        status: String = "M",
    ) {
        if (sessionId.isBlank() || displayPath.isBlank()) return
        runCatching {
            val text = if (file.isFile && file.length() <= READ_LIMIT_BYTES) {
                runCatching { file.readText() }.getOrDefault("")
            } else {
                ""
            }
            ContextLedger.record(
                context, sessionId, displayPath,
                summary = summary.trim().ifEmpty { displayPath },
                content = text,
                status = status,
            )
        }
    }
}
