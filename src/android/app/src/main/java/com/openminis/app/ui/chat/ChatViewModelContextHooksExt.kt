package com.openminis.app.ui.chat

import com.openminis.app.data.CompactMarkerArchive
import com.openminis.app.data.ContextAudit
import com.openminis.app.data.ContextManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [T-oturum-baglam-02] `ContextManager.hooks` bağlaması — `context` aracının
 * yazma eylemleri (`compact`, `undo_compact`, `clear_tool_results`,
 * `clear_reasoning`) artık `NOT_RUNNING` dönmez, gerçek işi bu VM yapar.
 *
 * Her eylem:
 *   - `ContextAudit`'e bir satır düşer (kind = eylem adı, ok = sonuç),
 *   - hata varsa `String` (araç `İşlem başarısız: ...` diye gösterir), yoksa null.
 *
 * Çağrı: `runAgentLoop` başında ([installContextHooks]); koşu bitince
 * `uninstallContextHooks` yalnız bu VM'e ait kancayı söker.
 */
internal fun ChatViewModel.installContextHooks() {
    val vm = this
    val h = object : ContextManager.Hooks {
        override suspend fun compact(sessionId: String, throughId: String?): String? {
            val ok = vm.awaitCompaction(throughId)
            ContextAudit.record(
                vm.context, "compact", sessionId,
                if (throughId.isNullOrBlank()) "tüm geçmiş" else "through=$throughId",
                ok = ok,
            )
            return if (ok) null else "sıkıştırma tamamlanamadı (sağlayıcı/oturum durumu)"
        }

        override suspend fun undoCompact(sessionId: String, markerId: String): String? {
            val id = markerId.trim()
            if (id.isEmpty()) return "markerId gerekli"
            // [T-oturum-baglam-02] undo = pasifleştirilmiş marker'ı geri aç
            // (satır silinmemişti; active=1, invalidated_at=null).
            val n = runCatching { vm.chatRepository.dao.reactivateCompactMarker(id) }.getOrNull() ?: 0
            if (n <= 0) {
                ContextAudit.record(vm.context, "undo_compact", sessionId, "marker=$id bulunamadı", ok = false)
                return "marker bulunamadı (pasif ya da yok): ${id.take(12)}"
            }
            runCatching { CompactMarkerArchive.record(vm.context, id, sessionId, "USER_RESTORE", "marker geri açıldı") }
            ContextAudit.record(vm.context, "undo_compact", sessionId, "marker=${id.take(8)}", ok = true)
            withContext(Dispatchers.Main) { vm.loadSession() }
            return null
        }

        override suspend fun clearToolResults(sessionId: String): String? {
            val window = vm.effectiveContextWindowTokens()
                ?: ContextManager.snapshot(vm.context, sessionId)?.window
                ?: return "bağlam penceresi bilinmiyor"
            val tokens = vm.estimateContextTokens()
            // Büyük araç çıktılarını diske stub'lar (force = tavan beklemeden).
            vm.offloadContextIfNeeded(window, tokens, force = true)
            ContextAudit.record(vm.context, "clear_tool_results", sessionId, "tokens=$tokens", ok = true)
            return null
        }

        override suspend fun clearReasoning(sessionId: String): String? {
            val before = vm.agentHistory
            val trimmed = ProgressiveTrim.trim(before, ProgressiveTrim.Level.STRIP_OLD_THINKING)
            if (trimmed === before) {
                ContextAudit.record(vm.context, "clear_reasoning", sessionId, "değişiklik yok", ok = true)
                return null
            }
            withContext(Dispatchers.Main) {
                vm.agentHistory.clear()
                vm.agentHistory.addAll(trimmed)
            }
            ContextAudit.record(vm.context, "clear_reasoning", sessionId, "thinking temizlendi", ok = true)
            return null
        }

        override fun markerCount(sessionId: String): Int =
            ContextManager.snapshot(vm.context, sessionId)?.markers ?: 0
    }
    installedHooks = h
    ContextManager.hooks = h
}

/** Bu VM'in bağladığı kanca (söküm için — başka VM'in kancasına dokunmayız). */
@Volatile
private var installedHooks: ContextManager.Hooks? = null

/**
 * [T-oturum-baglam-02] Tur başına bağlam ölçümü kaydı — `context status`
 * artık "kayıt yok" demez. `projection.estimate.tokens` + `projection.window`
 * zaten istek projeksiyonunda hesaplanmış değerler.
 */
internal suspend fun ChatViewModel.recordContextTurn(sid: String, projection: ProjectedChatRequest) {
    if (sid.isBlank()) return
    val markers = runCatching { chatRepository.dao.listCompactMarkers(sid).size }.getOrDefault(0)
    runCatching {
        ContextManager.record(
            context, sid,
            tokens = projection.estimate.tokens,
            window = projection.window,
            markers = markers,
        )
    }
}

/** Bu VM'e ait kanca hâlâ bağlıysa söker (başka VM bağladıysa dokunmaz). */
internal fun ChatViewModel.uninstallContextHooks() {
    val mine = installedHooks ?: return
    if (ContextManager.hooks === mine) ContextManager.hooks = null
    installedHooks = null
}
