package com.openminis.app.ui.chat

import com.openminis.app.data.CompactMarkerArchive

/**
 * [T-oturum-baglam-01] Compact geri alma (revert) artık satırı SİLMEZ:
 * `active = 0` + `invalidated_at`, ayrıca arşive `USER_UNDO` kaydı.
 *
 * Neden: silinen marker ekseninde geri alma (undo) imkânsız; kullanıcı
 * yanlışlıkla revert ederse özet geri gelmiyordu. Pasif satır
 * `reactivateCompactMarker` ile geri açılabilir, okuma tarafı
 * (`latestCompactMarker` → `active = 1`) pasif satırı hiç görmez.
 *
 * ChatViewModel'ın satır tavanı dolu olduğu için gövde bu dosyada.
 */
internal suspend fun ChatViewModel.deactivateCompactMarkerForUndo(
    markerId: String,
    sessionId: String,
    summary: String,
): Int {
    val n = runCatching {
        chatRepository.dao.deactivateCompactMarker(markerId, System.currentTimeMillis())
    }.getOrNull() ?: 0
    if (n > 0) {
        runCatching {
            CompactMarkerArchive.record(context, markerId, sessionId, "USER_UNDO", summary)
        }
    }
    return n
}
