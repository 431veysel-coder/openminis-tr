package com.openminis.app.miniapp.platform

/**
 * [T-miniapp-v2-mask] Sır maskeleme — özet, günlük, transcript önizlemesi ve
 * denetim ayrıntısı gibi diske/başka oturuma yazılan metinlerden geçer.
 *
 * Desenler bilinçli olarak muhafazakâr (yanlış pozitif fazla değil):
 *  - OpenAI/Anthropic tarzı `sk-…` anahtarları
 *  - GitHub `ghp_…` / `gho_…` / `github_pat_…`
 *  - AWS `AKIA…`
 *  - `password=…`, `token: …`, `api_key=…` gibi atamalar
 *  - PEM özel anahtar blokları
 *
 * Maske `••••` ile değiştirilir; uzunluk bilgisi sızdırılmaz.
 */
object MiniAppSecretMask {
    private const val MASK = "••••"

    private val patterns: List<Regex> = listOf(
        Regex("""-----BEGIN [A-Z ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z ]*PRIVATE KEY-----"""),
        Regex("""sk-[A-Za-z0-9_-]{16,}"""),
        Regex("""sk-ant-[A-Za-z0-9_-]{16,}"""),
        Regex("""ghp_[A-Za-z0-9]{20,}"""),
        Regex("""gho_[A-Za-z0-9]{20,}"""),
        Regex("""github_pat_[A-Za-z0-9_]{20,}"""),
        Regex("""AKIA[0-9A-Z]{16}"""),
        Regex("""(?i)(password|passwd|pwd|secret|token|api[_-]?key|authorization|bearer)\s*[=:]\s*\S+"""),
    )

    fun mask(text: String): String {
        if (text.isEmpty()) return text
        var out = text
        for (p in patterns) {
            out = p.replace(out) { m ->
                val raw = m.value
                // Keep the key name in an assignment ("password = …" → "password = ••••") so
                // the reader still sees WHAT was redacted; redact the whole token otherwise.
                val eq = raw.indexOfFirst { it == '=' || it == ':' }
                if (eq > 0 && !raw.startsWith("-----")) raw.substring(0, eq + 1) + " " + MASK
                else MASK
            }
        }
        return out
    }

    fun containsSecret(text: String): Boolean = patterns.any { it.containsMatchIn(text) }
}
