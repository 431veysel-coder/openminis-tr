package com.openminis.app.ui.canvas

/**
 * [T-live-canvas] Tuvaldeki sesli komut + çizimleri, sohbetin normal kullanıcı
 * mesajına dönüştürür. YENİ bir LLM çağrı yolu açmaz: metin `ChatViewModel`
 * gönderim yoluna gider.
 *
 * İstem, ajanın dosyayı bulması için proje kökünü, giriş dosyasını ve
 * işaretlerin yüzde koordinatlarını tek bir blokta taşır.
 */
object CanvasPromptBuilder {

    /** Yerel komutlara dönüşmeyen talepler için ajan istemi. */
    fun build(
        transcript: String,
        annotations: List<CanvasAnnotation>,
        projectRelative: String,
        entryRelative: String,
        mode: CanvasMode,
    ): String {
        val sb = StringBuilder()
        val text = transcript.trim()
        if (text.isNotEmpty()) sb.append(text)
        sb.append("\n\n")
        sb.append("[live canvas] mode=").append(mode.name.lowercase())
        sb.append(" project=/var/minis/workspace/").append(projectRelative)
        sb.append(" entry=/var/minis/workspace/").append(entryRelative)
        if (annotations.isEmpty()) {
            sb.append("\n(no annotations)")
        } else {
            sb.append("\nannotations (").append(annotations.size).append(", % of the visible canvas):\n")
            for (line in CanvasAnnotationCodec.toAgentLines(annotations)) {
                sb.append("  ").append(line).append('\n')
            }
            sb.append("Edit the project files for what the marks point at. Leave unrelated parts untouched.")
        }
        return sb.toString().trim()
    }

    /**
     * Yeni proje için boş tasarım şablonu. `designer/` yoksa yazılır; var olan
     * dosyanın üzerine YAZILMAZ (dosya varsa [existing] true döner).
     */
    fun templateHtml(title: String): String = """
        <!doctype html>
        <html lang="en">
        <head>
          <meta charset="utf-8">
          <meta name="viewport" content="width=device-width, initial-scale=1">
          <title>${title.replace("<", "&lt;").replace(">", "&gt;")}</title>
          <style>
            :root { color-scheme: dark; }
            html, body { margin: 0; height: 100%; background: #0b0f14; color: #e6edf3;
              font-family: system-ui, -apple-system, "Segoe UI", Roboto, sans-serif; }
            main { height: 100%; display: grid; place-items: center; gap: 8px; text-align: center; }
            h1 { font-size: 22px; font-weight: 600; margin: 0; }
            p { margin: 0; opacity: .7; font-size: 14px; }
          </style>
        </head>
        <body>
          <main>
            <h1>Live canvas</h1>
            <p>Draw on the screen or speak to change this page.</p>
          </main>
        </body>
        </html>
    """.trimIndent()
