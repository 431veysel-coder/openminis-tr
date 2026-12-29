package com.openminis.app.desktop

/**
 * [T-desktop-events-kind] Masaüstü olay türü süzgeci — saf Kotlin.
 *
 * Olay satırları `HH:mm · [tür] metin` biçiminde saklanır (eski satırlarda tür
 * yoktur, `other` sayılır). Bildirim merkezi filtre çipleri bunu kullanır.
 */
object DesktopEventKinds {
    const val MINIAPP = "miniapp"
    const val ERROR = "error"
    const val BUILD = "build"
    const val OTHER = "other"

    val ALL = listOf(MINIAPP, ERROR, BUILD, OTHER)

    /** Satırdaki türü çıkarır; `[tür]` yoksa OTHER. */
    fun kindOf(line: String): String {
        val m = Regex("\\[([a-z]+)]").find(line) ?: return OTHER
        return m.groupValues[1].takeIf { it in ALL } ?: OTHER
    }

    /** İstenen türe göre süz; [kind] null/blank ise tüm satırlar. */
    fun filter(lines: List<String>, kind: String?): List<String> {
        if (kind.isNullOrBlank()) return lines
        return lines.filter { kindOf(it) == kind }
    }

    /** Olayı kayıt biçimine çevirir: `HH:mm · [tür] metin`, 160 karakter. */
    fun format(clock: String, kind: String, text: String): String =
        "$clock · [${if (kind in ALL) kind else OTHER}] ${text.trim().take(160)}"
}
