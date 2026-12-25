package com.openminis.app.canvas

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * [T-canvas-deepening] Ajandan tuvale gelen tek bir düzenleme.
 *
 * Ajan yalnızca HTML üretmez: çizim katmanına not ekleyebilir, bir öğeyi
 * vurgulayabilir, belirli bir bölgeyi güncelleyebilir veya bir öğeyi silebilir.
 * Bu model UI'dan bağımsız tutulur (ui/canvas paketi import edilmez) çünkü
 * hem araç katmanı (`tools/CanvasEditTool`) hem tuval (`ui/canvas`) aynı
 * dosyayı okur/yazar.
 *
 * Koordinatlar tuvalin görünür alanına göre 0..1 arası göreli değerlerdir —
 * [CanvasAnnotation] ile aynı sözleşme.
 */
@Serializable
data class CanvasAgentEdit(
    val id: String = "",
    /** note | highlight | update_region | delete */
    val action: String,
    val x: Float? = null,
    val y: Float? = null,
    val w: Float? = null,
    val h: Float? = null,
    val text: String = "",
    val targetId: String? = null,
    val color: Long? = null,
    val createdAt: Long = 0L,
) {
    fun isValid(): Boolean = action in SUPPORTED_ACTIONS && when (action) {
        ACTION_NOTE -> text.isNotBlank() && (x != null || targetId != null)
        ACTION_HIGHLIGHT -> targetId != null || (x != null && y != null && w != null && h != null)
        ACTION_UPDATE_REGION -> targetId != null || (x != null && y != null && w != null && h != null)
        ACTION_DELETE -> targetId != null || (x != null && y != null && w != null && h != null)
        else -> false
    }

    companion object {
        const val ACTION_NOTE = "note"
        const val ACTION_HIGHLIGHT = "highlight"
        const val ACTION_UPDATE_REGION = "update_region"
        const val ACTION_DELETE = "delete"

        val SUPPORTED_ACTIONS: List<String> = listOf(
            ACTION_NOTE, ACTION_HIGHLIGHT, ACTION_UPDATE_REGION, ACTION_DELETE,
        )

        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun encode(edit: CanvasAgentEdit): String = json.encodeToString(edit)

        fun decode(raw: String): CanvasAgentEdit? = runCatching {
            json.decodeFromString<CanvasAgentEdit>(raw)
        }.getOrNull()

        /**
         * Model çıktısındaki sayısal alanları güvenli aralığa çeker: koordinat
         * ve boyutlar 0..1, metin en fazla 280 karakter. Geçersiz eylem null.
         */
        fun sanitize(edit: CanvasAgentEdit, now: Long = System.currentTimeMillis()): CanvasAgentEdit? {
            val action = edit.action.trim().lowercase()
            if (action !in SUPPORTED_ACTIONS) return null
            fun unit(v: Float?): Float? = v?.let { if (it.isNaN()) null else it.coerceIn(0f, 1f) }
            val out = edit.copy(
                action = action,
                x = unit(edit.x),
                y = unit(edit.y),
                w = unit(edit.w),
                h = unit(edit.h),
                text = edit.text.trim().take(280),
                targetId = edit.targetId?.trim()?.take(64)?.ifEmpty { null },
                createdAt = if (edit.createdAt > 0L) edit.createdAt else now,
            )
            return if (out.isValid()) out else null
        }
    }
}
