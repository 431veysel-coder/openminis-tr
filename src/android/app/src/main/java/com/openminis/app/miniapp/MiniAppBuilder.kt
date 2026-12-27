package com.openminis.app.miniapp

import android.content.Context
import com.openminis.app.MinisApp
import com.openminis.app.data.model.LLMMessage
import com.openminis.app.data.repository.requestCredential
import com.openminis.app.data.model.ThinkingLevel
import com.openminis.app.provider.ProviderFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File

/**
 * [T-miniapp-library] AI ile mini uygulama üretimi.
 *
 * Kullanıcı "bir hesap makinesi mini uygulaması yap" der → bu nesne modeli
 * çağırır, dönen tek dosyalık HTML/JS/CSS'i `files/miniapps/web/<appId>/index.html`
 * olarak yazar, `MiniApp(kind="web")` kaydını çekmeceye ekler ve görüntüleyiciyi
 * açar. Kod derlenmez; uygulama içi WebView'da anında çalışır.
 *
 * Model, git panelindeki gibi kendi model listesinden çözülür (BuildSeat ile
 * aynı tercih): önce seçili model, yoksa ilk kullanılabilir model.
 */
object MiniAppBuilder {

    private const val MAX_TOKENS = 5000
    private const val TIMEOUT_MS = 120_000L

    private val SYSTEM_PROMPT = """
        Sen Minis X Ultra içinde çalışan mini uygulamalar üreten bir kıdemli web geliştiricisin.
        Çıktın TEK bir HTML dosyası olacak: CSS ve JS aynı dosyanın içinde (<style> ve <script>).
        Dış bağımlılık (CDN, uzak font, harici script) KULLANMA — çevrimdışı çalışsın.
        Mobil ekrana uyumlu (viewport meta, responsive) yaz. Erişilebilir ve sade bir arayüz kur.
        Çıktıyı YALNIZCA `<!doctype html>` ile başlayıp  </html> ile biten HTML olarak ver;
        açıklama, markdown kod bloğu ya da ekstra metin yazma.
    """.trimIndent()

    /** Prompt'tan mini uygulama üretir, kaydeder ve kayıt döner. */
    suspend fun generate(
        context: Context,
        prompt: String,
        name: String = "",
        icon: String = "widgets",
    ): MiniApp {
        val app = context.applicationContext as? MinisApp
            ?: error("Uygulama bağlamı yok.")
        val repo = app.providerRepositoryOrNull ?: error("Sağlayıcı yapılandırması yok.")
        val cfg = repo.config.value
        val enabled = cfg.instances.filter { it.isEnabled }.associateBy { it.id }
        val entry = cfg.modelEntries.firstOrNull { e ->
            !e.isHidden && enabled.containsKey(e.providerInstanceId)
        } ?: error("Kullanılabilir model yok. Ayarlar → Sağlayıcılar'dan model ekleyin.")
        val inst = enabled[entry.providerInstanceId] ?: error("Model sağlayıcısı etkin değil.")
        val key = runCatching { repo.requestCredential(inst)?.first }.getOrNull().orEmpty()
        val provider = ProviderFactory.create(inst, key, entry.baseModel, context)

        val fullPrompt = buildString {
            append(prompt.trim())
            if (name.isNotBlank()) append("\n\nUygulama adı: ").append(name.trim())
            append("\n\nTek dosyalık HTML uygulamasını yaz.")
        }
        val reply = withTimeout(TIMEOUT_MS) {
            withContext(Dispatchers.IO) {
                provider.sendMessage(
                    messages = listOf(LLMMessage(role = LLMMessage.Role.USER, content = fullPrompt)),
                    systemPrompt = SYSTEM_PROMPT,
                    maxTokens = MAX_TOKENS,
                    temperature = entry.overrides.temperature ?: 0.4,
                    thinkingLevel = ThinkingLevel.OFF,
                )
            }
        }
        val html = extractHtml(reply.text)
            ?: error("Model geçerli HTML döndürmedi.")
        return save(context, name.ifBlank { suggestName(prompt) }, html, icon, prompt)
            .getOrThrow()
    }

    /** HTML'i diske yazar ve çekmeceye ekler. */
    fun save(
        context: Context,
        name: String,
        html: String,
        icon: String = "widgets",
        sourcePrompt: String = "",
    ): kotlin.Result<MiniApp> {
        val safe = name.trim().ifBlank { "Mini uygulama" }.take(40)
        val appId = "web" + System.currentTimeMillis().toString(36)
        val dir = File(context.applicationContext.filesDir, "miniapps/web/$appId")
        dir.mkdirs()
        val file = File(dir, "index.html")
        file.writeText(html)
        val app = MiniApp(
            id = appId,
            name = safe,
            desc = sourcePrompt.take(120),
            icon = if (icon in com.openminis.app.uipatch.UiPatchIcons.MAP) icon else "widgets",
            kind = "web",
            value = file.absolutePath,
            category = "Uygulamalar",
            createdAtMs = System.currentTimeMillis(),
        )
        return MiniAppStore.add(context, app)
    }

    /** Model yanıtından HTML'i çıkarır (kod bloğu / fazladan metin temizlenir). */
    internal fun extractHtml(raw: String): String? {
        var s = raw.trim()
        val fence = Regex("```(?:html)?\\s*([\\s\\S]*?)```").find(s)
        if (fence != null) s = fence.groupValues[1].trim()
        val start = s.indexOf("<!doctype", ignoreCase = true).let { if (it >= 0) it else s.indexOf("<html", ignoreCase = true) }
        if (start < 0) return null
        val endIdx = s.lastIndexOf("</html>", ignoreCase = true)
        if (endIdx < 0) return null
        return s.substring(start, endIdx + "</html>".length).trim().ifBlank { null }
    }

    private fun suggestName(prompt: String): String =
        prompt.trim().split(Regex("\\s+")).take(3).joinToString(" ").ifBlank { "Mini uygulama" }.take(32)
}
