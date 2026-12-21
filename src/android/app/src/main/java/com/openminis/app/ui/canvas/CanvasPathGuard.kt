package com.openminis.app.ui.canvas

import java.io.File

/**
 * [T-live-canvas] Tuvalin hangi dosyaları gösterebileceğini ve ajan istemine
 * hangi proje kökünü yazabileceğini sınırlar.
 *
 * Kural: tuval YALNIZ `/var/minis/workspace` altındaki göreli yolları açar.
 * Mutlak yol, `..` kaçışı ve kökün dışına taşan sembolik bağlantılar reddedilir.
 * Guest yolu aynı kuralın guest tarafındaki karşılığıdır (ajan yolu guest'te
 * çalışır, host yolu WebView'e verilir).
 */
object CanvasPathGuard {

    const val GUEST_WORKSPACE = "/var/minis/workspace"

    /** Varsayılan tasarım projesi (tasarım modu). */
    const val DESIGNER_DIR = "designer"
    const val DESIGNER_ENTRY = "index.html"

    /** Web projeleri bu klasörün altında durur: `sites/<ad>/index.html`. */
    const val SITES_DIR = "sites"

    data class Resolved(val relative: String, val host: File, val guest: String)

    /** Göreli yolu normalleştirir; kaçış varsa null. */
    fun normalizeRelative(raw: String): String? {
        val s = raw.trim().replace('\\', '/')
        if (s.isEmpty() || s.startsWith("/")) return null
        val parts = ArrayList<String>()
        for (seg in s.split('/')) {
            when (seg) {
                "", "." -> Unit
                ".." -> {
                    if (parts.isEmpty()) return null
                    parts.removeAt(parts.size - 1)
                }
                else -> {
                    if (seg.startsWith(".minis")) return null
                    parts.add(seg)
                }
            }
        }
        return if (parts.isEmpty()) null else parts.joinToString("/")
    }

    /**
     * `workspaceRoot` içindeki [relative] yolunu çözer. Yol kökün dışına
     * çıkıyorsa (canonical path kontrolü — sembolik bağlantılar dahil) null.
     */
    fun resolve(workspaceRoot: File, relative: String): Resolved? {
        val rel = normalizeRelative(relative) ?: return null
        val root = runCatching { workspaceRoot.canonicalFile }.getOrNull() ?: return null
        val target = File(root, rel)
        val canonical = runCatching { target.canonicalFile }.getOrNull() ?: return null
        if (canonical != root && !canonical.path.startsWith(root.path + File.separator)) return null
        return Resolved(rel, canonical, "$GUEST_WORKSPACE/$rel")
    }

    /** Ajan istemine yazılacak guest yolu (kök varsayılan olarak güvenlidir). */
    fun guestPath(relative: String): String? = normalizeRelative(relative)?.let { "$GUEST_WORKSPACE/$it" }

    /** Bu guest yolu tuvalin kapsamı içinde mi? (`/var/minis/workspace/...`) */
    fun isInWorkspace(guestPath: String): Boolean {
        val p = guestPath.trim()
        return p == GUEST_WORKSPACE || p.startsWith("$GUEST_WORKSPACE/")
    }

    /** Dosya değişikliği tuvalin proje kökünü etkiliyor mu? (debounce girdisi) */
    fun affectsProject(guestPath: String, projectRelative: String): Boolean {
        val proj = normalizeRelative(projectRelative) ?: return false
        val prefix = "$GUEST_WORKSPACE/$proj"
        return guestPath == prefix || guestPath.startsWith("$prefix/")
    }

    /** Tasarım modu için varsayılan giriş dosyası. */
    fun designerEntry(): String = "$DESIGNER_DIR/$DESIGNER_ENTRY"

    /** `sites/<ad>/index.html` web projesi girişi. */
    fun siteEntry(name: String): String? {
        val n = normalizeRelative(name) ?: return null
        return "$SITES_DIR/$n/$DESIGNER_ENTRY"
    }

    /** Bir giriş dosyasından proje kökünü türetir (index.html dışındaki dosya dahil). */
    fun projectRootOf(entryRelative: String): String? {
        val rel = normalizeRelative(entryRelative) ?: return null
        return rel.substringBeforeLast('/', missingDelimiterValue = "")
            .ifEmpty { rel }
    }
}
