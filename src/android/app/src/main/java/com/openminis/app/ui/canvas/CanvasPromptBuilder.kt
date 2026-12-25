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
        selected: CanvasAnnotation? = null,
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
            val MAX_ANNOTATIONS = 20
            val displayed = annotations.take(MAX_ANNOTATIONS)
            sb.append("\nannotations (").append(displayed.size).append(" of ").append(annotations.size).append(", % of the visible canvas):\n")
            for (line in CanvasAnnotationCodec.toAgentLines(displayed)) {
                sb.append("  ").append(line).append('\n')
            }
            if (annotations.size > MAX_ANNOTATIONS) {
                sb.append("  ... and ").append(annotations.size - MAX_ANNOTATIONS).append(" more annotations\n")
            }
            sb.append("Edit the project files for what the marks point at. Leave unrelated parts untouched.")
        }
        if (selected != null) {
            val line = CanvasAnnotationCodec.toAgentLines(listOf(selected)).firstOrNull()
            if (line != null) sb.append("\nselected (user picked this item): ").append(line)
        }
        sb.append(
            "\nYou can also edit the canvas layer itself with the canvas_edit tool " +
                "(actions: note, highlight, update_region, delete) using annotation ids or the % region of a drawn " +
                "shape — e.g. put a note on a drawn rectangle, highlight the item a request refers to, or update " +
                "a drawn region. Canvas edits are undoable by the user."
        )
        return sb.toString().trim()
    }

    /**
     * Yeni proje için boş tasarım şablonu. `designer/` yoksa yazılır; var olan
     * dosyanın üzerine `CanvasScreen` yazmaz (exists() kontrolü oradadır).
     */
    fun templateHtml(title: String): String {
        val safe = title.replace("<", "&lt;").replace(">", "&gt;")
        val sb = StringBuilder()
        sb.append("<!doctype html>\n<html lang=\"en\">\n<head>\n<meta charset=\"utf-8\">\n")
        sb.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
        sb.append("<title>").append(safe).append("</title>\n")
        sb.append("<style>\n:root { color-scheme: dark; }\n")
        sb.append("html, body { margin: 0; height: 100%; background: #0b0f14; color: #e6edf3; ")
        sb.append("font-family: system-ui, -apple-system, 'Segoe UI', Roboto, sans-serif; }\n")
        sb.append("main { height: 100%; display: grid; place-items: center; gap: 8px; text-align: center; }\n")
        sb.append("h1 { font-size: 22px; font-weight: 600; margin: 0; }\n")
        sb.append("p { margin: 0; opacity: .7; font-size: 14px; }\n</style>\n</head>\n<body>\n")
        sb.append("<main>\n<h1>Live canvas</h1>\n<p>Draw on the screen or speak to change this page.</p>\n")
        sb.append("</main>\n</body>\n</html>\n")
        return sb.toString()
    }
}
