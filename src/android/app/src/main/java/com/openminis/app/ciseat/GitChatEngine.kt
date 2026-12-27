package com.openminis.app.ciseat

import com.openminis.app.git.GitHostRepoDiff
import android.content.Context
import com.openminis.app.MinisApp
import com.openminis.app.data.model.LLMMessage
import com.openminis.app.data.model.ThinkingLevel
import com.openminis.app.data.repository.ProviderRepository
import com.openminis.app.data.repository.requestCredential
import com.openminis.app.git.GitHostRepo
import com.openminis.app.provider.ProviderFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * [T-git-chat-panel] Git panelinin AYRI sohbet motoru.
 *
 * Ana sohbetten bağımsız, git panelinin kendi modeliyle
 * ([BuildSeatStore.config].modelEntryUuid) çalışır. Model, git deposu
 * üzerinde **araç döngüsüyle** konuşur: yanıtın içine `TOOL: <ad> <argüman>`
 * satırı yazarsa bu motor ilgili git işlemini çalıştırır, sonucu modele geri
 * besler ve model son cevabı verene kadar (en fazla 4 tur) devam eder.
 *
 * Desteklenen araçlar (hepsi git panelinin kendi deposuna, tam erişim):
 *   status                → durum + dosyalar
 *   diff [staged]         → çalışma ağacı / sahne farkı (kısaltılmış)
 *   log [n]               → son n commit
 *   branches              → dallar
 *   stage <dosya>         → sahneye al
 *   unstage <dosya>       → sahneden çıkar
 *   commit <mesaj>        → commit (kullanıcı isteğiyle)
 *   stage_all             → tüm değişiklikleri sahneye al
 */
object GitChatEngine {

    private const val MAX_ROUNDS = 4
    private const val MAX_TOKENS = 1200
    private const val CALL_TIMEOUT_MS = 90_000L
    private const val TOOL_PREFIX = "TOOL:"

    internal val SYSTEM_PROMPT = """
        Sen Minis X Ultra'nın Git paneli asistanısın. Kullanıcının oturum çalışma alanındaki git
        deposuna tam erişimin var. Yalnızca sana verilen gerçek git çıktısına dayan; uydurma.
        Bir git bilgisi gerekiyorsa yanıtına ayrı bir satır olarak `TOOL: <komut> <argüman>` yaz,
        sonucu sana geri vereceğim. Kullanabileceğin komutlar:
        status | diff [staged] | log [n] | branches | stage <dosya> | unstage <dosya> | stage_all | commit <mesaj>
        Örnek: TOOL: diff staged
        Son cevabında Türkçe, kısa ve uygulanabilir yaz. Riskli işlem (commit) için önce kullanıcının
        açık isteğini bekle.
    """.trimIndent()

    /** Sohbete kullanıcı mesajı gönderir; araç döngüsünü çalıştırır ve son yanıtı döner. */
    suspend fun ask(context: Context, sessionId: String, userText: String): Result<String> {
        val app = context.applicationContext as? MinisApp
        val repo = app?.providerRepositoryOrNull
            ?: return Result.failure(IllegalStateException("Sağlayıcı yapılandırması yüklenmedi."))
        val providerConfig = resolveModel(context, repo)
            ?: return Result.failure(IllegalStateException("Git paneli için model seçili değil."))
        if (userText.isBlank()) return Result.failure(IllegalArgumentException("Boş mesaj."))

        val dir = GitHostRepo.workspaceDir(context.applicationContext.filesDir, sessionId)
        var prompt = buildString {
            append("Kullanıcı: ").append(userText.trim()).append("\n\n")
            append("Depo: ").append(dir.absolutePath).append("\n")
            append("Mevcut durum (ilk bakış):\n").append(safeStatus(dir)).append("\n")
        }
        val history = GitChatStore.messages.value.takeLast(6)
            .joinToString("\n") { "${it.role}: ${it.text.take(400)}" }
        val systemPrompt = SYSTEM_PROMPT + "\n\nSon konuşma özeti:\n" + history

        var rounds = 0
        var finalText = ""
        while (rounds < MAX_ROUNDS) {
            rounds++
            val reply = runCatching { callModel(context, providerConfig, systemPrompt, prompt) }
                .getOrElse { return Result.failure(it) }
            val toolLines = reply.lines().filter { it.trimStart().startsWith(TOOL_PREFIX) }
            if (toolLines.isEmpty()) {
                finalText = reply.trim()
                break
            }
            val results = StringBuilder()
            for (line in toolLines) {
                val cmd = line.trimStart().removePrefix(TOOL_PREFIX).trim()
                val out = runTool(dir, cmd)
                results.append("TOOL: ").append(cmd).append("\nSONUÇ:\n").append(out).append("\n\n")
            }
            prompt = prompt + "\n\nÖnceki yanıtında istediğin araçların sonuçları:\n" + results +
                "\nBu sonuçlara göre son cevabını ver (gerekiyorsa yeni TOOL satırı yaz)."
            if (rounds == MAX_ROUNDS) finalText = reply.trim()
        }
        return Result.success(finalText.ifBlank { "(yanıt yok)" })
    }

    // ---- Araçlar ----

    internal fun runTool(dir: java.io.File, cmd: String): String {
        val parts = cmd.trim().split(" ", limit = 2)
        val name = parts.getOrElse(0) { "" }.lowercase()
        val arg = parts.getOrElse(1) { "" }.trim()
        return runCatching {
            when (name) {
                "status" -> safeStatus(dir)
                "diff" -> safeDiff(dir, staged = arg.contains("staged", ignoreCase = true))
                "log" -> {
                    val n = arg.toIntOrNull()?.coerceIn(1, 30) ?: 8
                    GitHostRepo.logPage(dir, 0, n).joinToString("\n") { "${it.shortHash} ${it.subject}" }
                        .ifBlank { "(commit yok)" }
                }
                "branches" -> GitHostRepo.branches(dir).joinToString("\n") { b ->
                    (if (b.isCurrent) "* " else "  ") + b.name
                }.ifBlank { "(dal yok)" }
                "stage" -> {
                    if (arg.isBlank()) "hata: dosya yolu gerekli" else {
                        GitHostRepo.setStaged(dir, arg, true); "staged: $arg"
                    }
                }
                "unstage" -> {
                    if (arg.isBlank()) "hata: dosya yolu gerekli" else {
                        GitHostRepo.setStaged(dir, arg, false); "unstaged: $arg"
                    }
                }
                "stage_all" -> { GitHostRepo.stageAll(dir); "tüm değişiklikler sahneye alındı" }
                "commit" -> {
                    if (arg.isBlank()) "hata: commit mesajı gerekli" else {
                        val id = GitHostRepo.commitIdentity(dir, "Minis", "minis@local")
                        val out = GitHostRepo.commit(dir, arg, id)
                        "commit: ok=${out.ok} ${out.message}".trim()
                    }
                }
                else -> "bilinmeyen araç: $name"
            }
        }.getOrElse { "hata: ${it.message}" }.take(4000)
    }

    private fun safeStatus(dir: java.io.File): String = runCatching {
        val st = GitHostRepo.status(dir)
        buildString {
            append("clean=").append(st.clean).append(" ahead=").append(st.ahead)
            append(" behind=").append(st.behind).append("\n")
            st.entries.take(40).forEach { e ->
                append(e.code).append(if (e.staged) " [S] " else " [ ] ").append(e.path).append("\n")
            }
            st.error?.let { append("hata: ").append(it) }
        }.trim()
    }.getOrElse { "durum okunamadı: ${it.message}" }

    private fun safeDiff(dir: java.io.File, staged: Boolean): String = runCatching {
        if (staged) GitHostRepoDiff.stagedDiff(dir) else worktreeDiff(dir)
    }.getOrElse { "diff okunamadı: ${it.message}" }.take(4000).ifBlank { "(fark yok)" }

    /** Çalışma ağacı farkı: durumdaki ilk 6 dosya için birleştirilmiş `fileDiff`. */
    private fun worktreeDiff(dir: java.io.File): String {
        val st = GitHostRepo.status(dir)
        val sb = StringBuilder()
        for (e in st.entries.filter { !it.staged }.take(6)) {
            sb.append("--- ").append(e.path).append(" (")
                .append(e.code).append(") ---\n")
            sb.append(GitHostRepoDiff.fileDiff(dir, e.path, staged = false, untracked = e.untracked, renameFrom = e.origPath))
            sb.append("\n")
            if (sb.length > 3800) break
        }
        return sb.toString()
    }

    // ---- Model ----

    private data class ModelCfg(
        val instanceId: String,
        val apiKey: String,
        val entry: com.openminis.app.data.model.ModelEntry,
    )

    private fun resolveModel(context: Context, repo: ProviderRepository): ModelCfg? {
        val cfg = repo.config.value
        val enabled = cfg.instances.filter { it.isEnabled }.associateBy { it.id }
        val wanted = BuildSeatStore.config.value.modelEntryUuid
        val entry = wanted?.let { id -> cfg.modelEntries.firstOrNull { it.uuid == id } }
            ?: cfg.modelEntries.firstOrNull { e -> !e.isHidden && enabled.containsKey(e.providerInstanceId) }
            ?: return null
        val inst = enabled[entry.providerInstanceId] ?: return null
        val key = runCatching { repo.requestCredential(inst)?.first }.getOrNull().orEmpty()
        return ModelCfg(inst.id, key, entry)
    }

    private suspend fun callModel(
        context: Context,
        cfg: ModelCfg,
        systemPrompt: String,
        prompt: String,
    ): String {
        val app = context.applicationContext as? MinisApp ?: error("bağlam yok")
        val repo = app.providerRepositoryOrNull ?: error("sağlayıcı yapılandırması yok")
        val inst = repo.config.value.instances.firstOrNull { it.id == cfg.instanceId }
            ?: error("sağlayıcı örneği yok")
        val provider = ProviderFactory.create(inst, cfg.apiKey, cfg.entry.baseModel, context)
        val resp = withTimeout(CALL_TIMEOUT_MS) {
            withContext(Dispatchers.IO) {
                provider.sendMessage(
                    messages = listOf(LLMMessage(role = LLMMessage.Role.USER, content = prompt)),
                    systemPrompt = systemPrompt,
                    maxTokens = MAX_TOKENS,
                    temperature = cfg.entry.overrides.temperature ?: 0.2,
                    thinkingLevel = ThinkingLevel.OFF,
                )
            }
        }
        return resp.text.trim().ifBlank { throw IllegalStateException("Model boş yanıt döndü.") }
    }
}
