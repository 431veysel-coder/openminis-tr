package com.openminis.app.ui.canvas

import java.io.File

/**
 * [T-live-canvas-v2] Tuvalin ikinci dilimi: responsive ön ayar, dış ağ
 * politikası, hazır şablonlar, dosya ağacı ve checkpoint geri yükleme.
 * Hepsi UI'dan bağımsız, JVM'de test edilebilir yardımcılar.
 */

/** Responsive genişlik ön ayarı (dp cinsinden tasarım genişliği; 0 = ekranı kapla). */
enum class CanvasViewport(val widthDp: Int) {
    FIT(0),
    PHONE(390),
    TABLET(768),
    DESKTOP(1280);

    fun next(): CanvasViewport = entries[(ordinal + 1) % entries.size]
}

/**
 * Dış ağ isteği yalnız kullanıcı izniyle. `file://`, `about:`, `data:`,
 * `javascript:`, `blob:` ve `content:` yerel şemalar serbesttir.
 */
object CanvasNetworkPolicy {
    private val LOCAL_SCHEMES = listOf("file:", "about:", "data:", "javascript:", "blob:", "content:")

    fun shouldBlock(url: String, allowNetwork: Boolean): Boolean {
        if (allowNetwork) return false
        val u = url.trim().lowercase()
        if (u.isEmpty()) return false
        if (LOCAL_SCHEMES.any { u.startsWith(it) }) return false
        // http(s) and anything else with a scheme is external.
        return u.startsWith("http://") || u.startsWith("https://") || u.contains("://")
    }
}

/** Hazır başlangıç şablonları. */
object CanvasTemplates {
    enum class Kind { BLANK, LANDING, PORTFOLIO, APP_SCREEN }

    fun next(kind: Kind): Kind = Kind.entries[(kind.ordinal + 1) % Kind.entries.size]

    fun title(kind: Kind): String = when (kind) {
        Kind.BLANK -> "Blank"
        Kind.LANDING -> "Landing page"
        Kind.PORTFOLIO -> "Portfolio"
        Kind.APP_SCREEN -> "App screen"
    }

    fun html(kind: Kind): String = when (kind) {
        Kind.BLANK -> CanvasPromptBuilder.templateHtml("Live canvas")
        Kind.LANDING -> """
            <!doctype html><html lang="en"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1"><title>Landing</title>
            <style>
            :root{color-scheme:dark}html,body{margin:0;height:100%}
            body{background:#0b0f14;color:#e6edf3;font-family:system-ui,-apple-system,"Segoe UI",Roboto,sans-serif;display:grid;place-items:center}
            main{max-width:640px;padding:32px;text-align:center}
            h1{font-size:34px;margin:0 0 12px}p{opacity:.75;font-size:16px;line-height:1.5}
            a.btn{display:inline-block;margin-top:20px;padding:12px 22px;border-radius:12px;background:#2563eb;color:#fff;text-decoration:none}
            .hero{width:64px;height:64px;border-radius:16px;background:linear-gradient(135deg,#22d3ee,#2563eb);margin:0 auto 20px}
            </style></head><body><main><div class="hero"></div>
            <h1>Live canvas — landing</h1><p>Headline, short description and one clear call to action. Speak or draw to change it.</p>
            <a class="btn" href="#">Get started</a></main></body></html>
        """.trimIndent()
        Kind.PORTFOLIO -> """
            <!doctype html><html lang="en"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1"><title>Portfolio</title>
            <style>
            :root{color-scheme:dark}html,body{margin:0;background:#0b0f14;color:#e6edf3;font-family:system-ui,-apple-system,"Segoe UI",Roboto,sans-serif}
            main{max-width:820px;margin:0 auto;padding:28px}
            header{display:flex;align-items:center;gap:14px;margin-bottom:22px}
            .avatar{width:56px;height:56px;border-radius:50%;background:linear-gradient(135deg,#22d3ee,#2563eb)}
            h1{margin:0;font-size:22px}header p{margin:2px 0 0;opacity:.7}
            .grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(180px,1fr));gap:12px}
            .card{background:#111827;border-radius:14px;padding:14px;min-height:96px}
            .card h3{margin:0 0 6px;font-size:15px}.card p{margin:0;font-size:13px;opacity:.7}
            </style></head><body><main><header><div class="avatar"></div><div><h1>Your name</h1><p>Role · link · city</p></div></header>
            <div class="grid"><div class="card"><h3>Project one</h3><p>What you built</p></div>
            <div class="card"><h3>Project two</h3><p>What you built</p></div>
            <div class="card"><h3>Project three</h3><p>What you built</p></div></div></main></body></html>
        """.trimIndent()
        Kind.APP_SCREEN -> """
            <!doctype html><html lang="en"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1"><title>App screen</title>
            <style>
            :root{color-scheme:dark}html,body{margin:0;height:100%}
            body{background:#0b0f14;color:#e6edf3;font-family:system-ui,-apple-system,"Segoe UI",Roboto,sans-serif}
            .phone{max-width:390px;margin:0 auto;height:100%;display:flex;flex-direction:column;border-left:1px solid #1f2937;border-right:1px solid #1f2937}
            header{padding:14px 16px;border-bottom:1px solid #1f2937;font-weight:600;display:flex;justify-content:space-between;align-items:center}
            section{flex:1;overflow:auto;padding:14px;display:grid;gap:10px}
            .row{background:#111827;border-radius:12px;padding:12px;display:flex;justify-content:space-between;align-items:center}
            .row span{opacity:.7;font-size:13px}
            .fab{position:sticky;bottom:14px;margin:0 16px 14px;align-self:flex-end;background:#2563eb;color:#fff;border:0;border-radius:16px;padding:12px 18px;font-size:15px}
            </style></head><body><div class="phone"><header><span>Screen title</span><span>⋯</span></header>
            <section><div class="row"><div>List item</div><span>value</span></div>
            <div class="row"><div>List item</div><span>value</span></div>
            <div class="row"><div>List item</div><span>value</span></div></section>
            <button class="fab">Primary action</button></div></body></html>
        """.trimIndent()
    }
}

/** Proje dosya ağacı: göreli yollar (sıralı, sınırlı, iç klasörler gizli). */
object CanvasFileTree {
    private val SKIP_DIRS = setOf(".canvas", ".git", "node_modules", ".gradle", ".idea", "__pycache__")
    private val TEXT_EXT = setOf(
        "html", "htm", "css", "js", "mjs", "json", "md", "txt", "svg", "xml", "yml", "yaml", "csv", "ts", "tsx", "jsx"
    )

    fun list(projectDir: File, limit: Int = 200): List<String> {
        val root = runCatching { projectDir.canonicalFile }.getOrNull() ?: return emptyList()
        if (!root.isDirectory) return emptyList()
        val out = ArrayList<String>()
        fun walk(dir: File, prefix: String) {
            if (out.size >= limit) return
            val children = dir.listFiles()?.sortedWith(compareBy({ !it.isDirectory }, { it.name })) ?: return
            for (c in children) {
                if (out.size >= limit) return
                if (c.isDirectory) {
                    if (c.name in SKIP_DIRS) continue
                    walk(c, if (prefix.isEmpty()) c.name else "$prefix/${c.name}")
                } else {
                    out.add(if (prefix.isEmpty()) c.name else "$prefix/${c.name}")
                }
            }
        }
        walk(root, "")
        return out
    }

    fun isTextual(relative: String): Boolean = relative.substringAfterLast('.', "").lowercase() in TEXT_EXT

    /**
     * İçerik tabanlı binary detection: extension metin olsa bile,
     * dosyanın ilk 512 byte'ında null byte (0x00) varsa binary kabul eder.
     * Bu, UTF-16/UTF-32 BOM'suz dosyaları da yakalar.
     */
    fun isTextualContent(file: File): Boolean = runCatching {
        file.inputStream().use { input ->
            val buffer = ByteArray(512)
            val read = input.read(buffer)
            if (read <= 0) return@use true // boş dosya = metin
            buffer.take(read).none { it == 0.toByte() } // null byte yoksa metin
        }
    }.getOrDefault(false)

    /** Önizleme için kısa metin (en fazla [maxChars] karakter). */
    fun previewText(projectDir: File, relative: String, maxChars: Int = 1500): String? {
        val rel = CanvasPathGuard.normalizeRelative(relative) ?: return null
        val f = File(projectDir, rel)
        val canon = runCatching { f.canonicalFile }.getOrNull() ?: return null
        val root = runCatching { projectDir.canonicalFile }.getOrNull() ?: return null
        if (!canon.path.startsWith(root.path + File.separator) || !canon.isFile) return null
        if (!isTextual(rel)) return null
        // İçerik kontrolü: extension metin ama binary ise null dön
        if (!isTextualContent(canon)) return null
        return runCatching { canon.readText().take(maxChars) }.getOrNull()
    }
}

/** Gönderim öncesi alınan geri dönüş noktası (annotation + giriş dosyası). */
object CanvasCheckpoint {
    const val DIR = ".canvas/checkpoint"

    fun checkpointDir(workspaceDir: File): File = File(workspaceDir, DIR)

    fun save(workspaceDir: File, annotationsJson: String, entryFile: File?) {
        runCatching {
            val dir = checkpointDir(workspaceDir)
            dir.mkdirs()
            File(dir, "annotations.json").writeText(annotationsJson)
            entryFile?.takeIf { it.exists() }?.let { src ->
                src.copyTo(File(dir, src.name), overwrite = true)
            }
        }
    }

    fun hasCheckpoint(workspaceDir: File): Boolean = File(checkpointDir(workspaceDir), "annotations.json").isFile

    fun loadAnnotations(workspaceDir: File): String? =
        runCatching { File(checkpointDir(workspaceDir), "annotations.json").readText() }.getOrNull()

    /** Giriş dosyasını checkpoint kopyasından geri yazar; kopya yoksa false. */
    fun restoreEntry(workspaceDir: File, entryFile: File): Boolean {
        val copy = File(checkpointDir(workspaceDir), entryFile.name)
        if (!copy.isFile) return false
        return runCatching { copy.copyTo(entryFile, overwrite = true); true }.getOrDefault(false)
    }
}
