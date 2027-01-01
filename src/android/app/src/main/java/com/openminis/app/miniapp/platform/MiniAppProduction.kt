package com.openminis.app.miniapp.platform

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [T-miniapp-platform] Uygulama Üretim bölümünün veri kaynağı — "mini değilse"
 * ve "derleme gereken" işlerin ortak deposu.
 *
 * İki klasör (guest'te `/var/minis/shared/...` ile aynı yer):
 *  - `shared/builds/`      derleme çıktıları (APK, AAB, binary, zip, mpkg…)
 *  - `shared/linux-apps/`  Linux ortamında üretilen uygulamalar. Her uygulama
 *    bir klasördür: `app.json` ({name, desc, icon, command?, category?}) +
 *    `run.sh` (varsayılan komut: `bash /var/minis/shared/linux-apps/<id>/run.sh`).
 *
 * Tarama derinliği ve dosya sayısı sınırlıdır; bozuk `app.json` uygulamayı
 * gizlemez, adı klasör adından türetilir.
 */
object MiniAppProduction {

    private const val MAX_SCAN_FILES = 200
    private const val MAX_SCAN_DEPTH = 3

    data class BuildArtifact(
        val name: String,
        val relPath: String,
        val bytes: Long,
        val modifiedAt: Long,
        val kind: String,
    )

    data class LinuxApp(
        val id: String,
        val name: String,
        val desc: String,
        val icon: String,
        val command: String,
        val category: String,
    )

    /**
     * [FIX-production-shared-root] Guest'te `/var/minis/shared` → `<filesDir>/minis-global/shared`
     * bağıdır (proot bind; bkz. BackupImporter/UiPatchStore aynı yol). Eski kod
     * `<filesDir>/shared/...` okuyordu; ajans oraya hiçbir şey yazmıyor, bu yüzden
     * "Üretim" ekranı ve masaüstünün "Linux uygulamaları" listesi HER ZAMAN boştu ve
     * linux-app uygulamaları yalnızca `minis://linuxapp/<id>` deeplink'iyle açılabiliyordu.
     * Kanonik kök minis-global/shared; eski kök geriye uyum için ikinci sırada taranır.
     */
    private fun sharedRoots(context: Context): List<File> = listOf(
        File(context.applicationContext.filesDir, "minis-global/shared"),
        File(context.applicationContext.filesDir, "shared"),
    )

    fun buildsDir(context: Context): File = File(sharedRoots(context).first(), "builds")

    fun linuxAppsDir(context: Context): File = File(sharedRoots(context).first(), "linux-apps")

    fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f GB", bytes / (1024.0 * 1024 * 1024))
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024))
        bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    fun formatTime(ms: Long): String =
        SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(ms))

    fun kindOf(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "apk" -> "APK"
            "aab" -> "AAB"
            "mpkg" -> "MiniApp paketi"
            "zip", "tar", "gz", "xz" -> "Arşiv"
            "sh" -> "Betik"
            "so", "bin", "elf" -> "İkili"
            "deb" -> "Paket"
            else -> if (ext.isEmpty()) "Dosya" else ext.uppercase()
        }
    }

    /** Derleme çıktılarını en yeni önce listeler. */
    fun listBuilds(context: Context, limit: Int = 100): List<BuildArtifact> {
        val out = ArrayList<BuildArtifact>()
        val seen = HashSet<String>()
        for (root in sharedRoots(context).map { File(it, "builds") }) {
            if (!root.isDirectory) continue
            root.walkTopDown().maxDepth(MAX_SCAN_DEPTH)
                .onEnter { it == root || !it.name.startsWith(".") }
                .filter { it.isFile && !it.name.startsWith(".") }
                .take(MAX_SCAN_FILES)
                .forEach { f ->
                    val rel = f.relativeTo(root).path.replace('\\', '/')
                    if (!seen.add(rel)) return@forEach     // kanonik kök kazanır
                    out += BuildArtifact(f.name, rel, f.length(), f.lastModified(), kindOf(f.name))
                }
        }
        return out.sortedByDescending { it.modifiedAt }.take(limit)
    }

    fun buildFile(context: Context, relPath: String): File? {
        if (relPath.isBlank() || relPath.contains("..") || relPath.startsWith("/")) return null
        for (rootDir in sharedRoots(context)) {
            val root = runCatching { File(rootDir, "builds").canonicalFile }.getOrNull() ?: continue
            val f = File(root, relPath).canonicalFile
            if (f.canonicalPath.startsWith(root.path + File.separator) && f.isFile) return f
        }
        return null
    }

    /** Linux uygulamalarını okur (app.json + run.sh). */
    fun listLinuxApps(context: Context): List<LinuxApp> {
        val byId = LinkedHashMap<String, LinuxApp>()
        for (root in sharedRoots(context).map { File(it, "linux-apps") }) {
            if (!root.isDirectory) continue
            root.listFiles()
                ?.filter { it.isDirectory && !it.name.startsWith(".") }
                ?.mapNotNull { parseLinuxApp(it) }
                ?.forEach { byId.putIfAbsent(it.id, it) }   // kanonik kök kazanır
        }
        return byId.values.sortedBy { it.name.lowercase() }
    }

    fun linuxApp(context: Context, id: String): LinuxApp? =
        listLinuxApps(context).firstOrNull { it.id == id }

    private fun parseLinuxApp(dir: File): LinuxApp? {
        val id = dir.name.filter { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' }
        if (id.isBlank()) return null
        val meta = runCatching { JSONObject(File(dir, "app.json").readText()) }.getOrNull()
        val defaultCmd = "bash /var/minis/shared/linux-apps/$id/run.sh"
        return LinuxApp(
            id = id,
            name = meta?.optString("name")?.takeIf { it.isNotBlank() } ?: id,
            desc = meta?.optString("desc") ?: "",
            icon = meta?.optString("icon")?.takeIf { it.isNotBlank() } ?: "terminal",
            command = meta?.optString("command")?.takeIf { it.isNotBlank() } ?: defaultCmd,
            category = meta?.optString("category")?.takeIf { it.isNotBlank() } ?: "Linux",
        )
    }

    /** Linux uygulamasının çalıştırma komutu (terminalde koşar). */
    fun runCommand(app: LinuxApp): String = app.command
}
