package com.openminis.app.miniapp

import android.content.Context
import java.io.File

/**
 * [T-miniapp-library] Kütüphane tarayıcısı.
 *
 * Kullanıcının oturum çalışma alanında / paylaşılan klasörde ürettiği web
 * siteleri, platformlar, HTML uygulamaları — "bir web sitesi yaptık" dalında
 * kalan işler — çekmecede birer mini uygulama olarak görünür. Bu nesne
 * ağaçları tarar, `index.html` / `*.html` giriş noktalarını bulur ve
 * "eklenebilir" adaylar döner; kullanıcı tek dokunuşla [MiniAppStore]'a
 * yazar (kind = "web").
 */
object MiniAppLibrary {

    data class Candidate(
        /** Çekmecede görünecek ad (klasör adı ya da dosya soru). */
        val name: String,
        /** HTML dosyasının mutlak yolu. */
        val htmlPath: String,
        val isShared: Boolean,
    )

    private const val MAX_SCAN_DIRS = 200

    /** Aday HTML'leri döner (önce index.html'ler, sonra diğer html'ler). */
    fun scan(context: Context): List<Candidate> {
        val roots = listOf(
            File(context.filesDir, "workspace") to false,
            File(context.filesDir, "shared") to true,
        ).filter { it.first.isDirectory }
        val out = mutableListOf<Candidate>()
        for ((root, shared) in roots) {
            collect(root, shared, out, intArrayOf(0), depth = 0)
        }
        return out.sortedWith(compareBy({ it.name.lowercase() }, { it.htmlPath }))
    }

    private fun collect(
        dir: File,
        shared: Boolean,
        out: MutableList<Candidate>,
        visited: IntArray,
        depth: Int,
    ) {
        if (depth > 4 || visited[0] > MAX_SCAN_DIRS) return
        visited[0]++
        val files = dir.listFiles() ?: return
        val index = files.firstOrNull { it.isFile && it.name.equals("index.html", ignoreCase = true) }
        if (index != null && depth >= 1) {
            out += Candidate(name = dir.name, htmlPath = index.absolutePath, isShared = shared)
        }
        files.filter { it.isFile && it.name.endsWith(".html", true) && it !== index }.forEach { f ->
            out += Candidate(name = f.nameWithoutExtension, htmlPath = f.absolutePath, isShared = shared)
        }
        files.filter { it.isDirectory && !it.name.startsWith(".") }.forEach { d ->
            collect(d, shared, out, visited, depth + 1)
        }
    }

    /** Adayı çekmeceye ekler: kind="web", value = dosya yolu. */
    fun addAsMiniApp(context: Context, c: Candidate): Result<MiniApp> {
        val name = c.name.ifBlank { "Uygulama" }.take(40)
        MiniAppStore.ensureLoaded(context)
        val existing = MiniAppStore.apps.value.firstOrNull { it.kind == "web" && it.value == c.htmlPath }
        if (existing != null) return Result.success(existing)
        return MiniAppStore.add(
            context,
            MiniApp(
                id = "",
                name = name,
                desc = if (c.isShared) "shared · $name" else "workspace · $name",
                icon = "widgets",
                kind = "web",
                value = c.htmlPath,
                category = "Uygulamalar",
                createdAtMs = System.currentTimeMillis(),
            ),
        )
    }
}
