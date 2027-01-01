package com.openminis.app.tools

import android.content.Context
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.git.GitAudit
import com.openminis.app.git.GitCli
import com.openminis.app.git.GitConflicts
import com.openminis.app.git.GitHostRepo
import com.openminis.app.git.GitHostRepoDiff
import com.openminis.app.git.GitHostRepoGraph
import com.openminis.app.git.GitHostRepoMutate
import com.openminis.app.git.GitHostRepoRefs
import com.openminis.app.git.GitMask
import com.openminis.app.git.GitUndo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * [T-git-panel-tool] `git_panel` aracı — ajanın oturum çalışma alanındaki git
 * deposunu okuması ve (kullanıcı onayıyla) yazması.
 *
 * Okuma (otomatik): status, log, show, diff, branches, stashes, remote, conflicts.
 * Yazma (onay — gate'te ASK): stage, unstage, stage_all, commit, switch_branch,
 * create_branch.
 *
 * Yasa dışı bırakılanlar: `push --force`, `reset --hard`, `clean` — katalogda
 * yok, ajana kapalı (bkz. atolye/git-paneli-atolye/02-sozlesme).
 *
 * Oturum dışı erişim yok: repo yalnız `sessionId` çalışma alanından bulunur
 * ([GitHostRepo.workspaceDir] + [GitHostRepo.locate]); serbest yol parametresi
 * kabul edilmez.
 */
object GitPanelTool {
    const val NAME = "git_panel"

    /** Okuma eylemleri (gate: WorkToolGatePolicy.READ_ACTIONS ile aynı küme). */
    val READ_ACTIONS: Set<String> = setOf(
        "status", "log", "show", "diff", "branches", "stashes", "remote", "conflicts", "conflict_show",
        "tags", "audit",
    )

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Oturum çalışma alanının git deposunu okur ve yönetir. " +
            "action=status (değişen dosyalar + ahead/behind) | log (limit, offset) | " +
            "show (hash: commit detayı + dosya istatistikleri) | diff (path?, staged?, hash?) | " +
            "branches | stashes | remote (maskeli) | conflicts (çakışan dosyalar) | " +
            "stage (path veya all=true) | unstage (path) | commit (message) | " +
            "switch_branch (name) | create_branch (name) | " +
            "discard (path) | reset (mode=soft|mixed, to) | revert (hash) | amend (message) | undo (son işlemi geri al) | " +
            "conflict_show (path) | conflict_resolve (path, choice=ours|theirs|both) | " +
            "tags | tag (name, message?) | remote_set (url) | fetch | audit (limit?) | " +
            "Yazma eylemleri kullanıcı onayı ister; force push / reset --hard / clean yoktur.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "Kısa durum başlığı."),
            "action" to AgentToolParam("string", "status, log, show, diff, branches, stashes, remote, conflicts, conflict_show, conflict_resolve, tags, tag, remote_set, fetch, audit, stage, unstage, commit, switch_branch, create_branch, discard, reset, revert, amend, undo."),
            "path" to AgentToolParam("string", "stage/unstage/diff: göreli dosya yolu."),
            "staged" to AgentToolParam("boolean", "diff: staged değişikliği göster (varsayılan false)."),
            "hash" to AgentToolParam("string", "show/diff: commit hash'i."),
            "message" to AgentToolParam("string", "commit: commit mesajı."),
            "name" to AgentToolParam("string", "switch_branch/create_branch/tag: dal veya etiket adı."),
            "url" to AgentToolParam("string", "remote_set: uzak depo adresi (https://, ssh://, git@host:yol)."),
            "all" to AgentToolParam("boolean", "stage: tüm değişiklikleri ekle."),
            "mode" to AgentToolParam("string", "reset: soft | mixed (hard yok)."),
            "choice" to AgentToolParam("string", "conflict_resolve: ours | theirs | both."),
            "to" to AgentToolParam("string", "reset: hedef (varsayılan HEAD~1)."),
            "limit" to AgentToolParam("integer", "log: en fazla commit (1-50, varsayılan 20)."),
            "offset" to AgentToolParam("integer", "log: atlanacak commit sayısı."),
        ),
        required = listOf("tool_title"),
        propertyOrdering = listOf("tool_title", "action", "path", "staged", "hash", "message", "name", "all", "mode", "to", "choice", "limit", "offset"),
    )

    fun execute(argsJson: String, sessionId: String? = null, context: Context? = null): ToolExecutionResult {
        val obj = runCatching { JSONObject(argsJson) }.getOrNull()
            ?: return ToolExecutionResult("Geçersiz JSON.", false, errorCode = ToolErrorCode.INVALID_ARGUMENTS)
        val title = obj.optString("tool_title", "Git paneli")
        val ctx = context ?: return ToolExecutionResult(
            "Bu araç uygulama bağlamı gerektirir.", false,
            errorCode = ToolErrorCode.EXECUTION_FAILED, toolTitle = title,
        )
        val sid = sessionId?.takeIf { it.isNotBlank() }
            ?: return ToolExecutionResult("Oturum bağlamı yok.", false, toolTitle = title)

        val workspace = GitHostRepo.workspaceDir(ctx.filesDir, sid)
        val located = GitHostRepo.locate(workspace)
            ?: return ToolExecutionResult("Bu oturumun çalışma alanında git deposu yok.", false, toolTitle = title)
        val dir = located.first
        val action = obj.optString("action", "status").lowercase()
        val res = try {
            when (action) {
                "status" -> {
                    val st = GitHostRepo.status(dir)
                    if (st.error != null) return ToolExecutionResult("Git hatası: ${st.error}", false, toolTitle = title)
                    val files = JSONArray()
                    st.entries.forEach { e ->
                        files.put(
                            JSONObject().put("path", e.path).put("code", e.code.toString())
                                .put("staged", e.staged).put("untracked", e.untracked)
                                .also { o -> if (e.origPath != e.path) o.put("origPath", e.origPath) },
                        )
                    }
                    val out = JSONObject()
                        .put("ahead", st.ahead).put("behind", st.behind)
                        .put("upstream", st.upstream ?: JSONObject.NULL)
                        .put("clean", st.clean).put("files", files)
                    ToolExecutionResult(out.toString(2), true, toolTitle = title)
                }
                "log" -> {
                    val limit = obj.optInt("limit", 20).coerceIn(1, 50)
                    val offset = obj.optInt("offset", 0).coerceAtLeast(0)
                    val list = GitHostRepo.logPage(dir, offset, limit)
                    ToolExecutionResult(commitsJson(list), true, toolTitle = title)
                }
                "show" -> {
                    val hash = obj.optString("hash").trim()
                    if (hash.isEmpty()) return ToolExecutionResult("hash gerekli.", false, toolTitle = title)
                    val d = GitHostRepoDiff.commitDetail(dir, hash)
                        ?: return ToolExecutionResult("Commit bulunamadı: $hash", false, toolTitle = title)
                    val files = JSONArray()
                    GitHostRepoDiff.commitNumstat(dir, hash).forEach { f ->
                        files.put(
                            JSONObject().put("path", f.path).put("added", f.added).put("deleted", f.deleted),
                        )
                    }
                    val out = JSONObject()
                        .put("hash", d.hash).put("short", d.hash.take(7))
                        .put("author", d.author).put("subject", d.subject)
                        .put("body", d.body).put("files", files)
                    ToolExecutionResult(out.toString(2), true, toolTitle = title)
                }
                "diff" -> {
                    val path = obj.optString("path").trim()
                    val hash = obj.optString("hash").trim()
                    val staged = obj.optBoolean("staged", false)
                    val text = when {
                        hash.isNotEmpty() && path.isNotEmpty() -> GitHostRepoDiff.commitFileDiff(dir, hash, path)
                        hash.isNotEmpty() -> GitHostRepoDiff.commitDiff(dir, hash)
                        staged -> GitHostRepoDiff.stagedDiff(dir)
                        path.isNotEmpty() -> {
                            validateRepoPath(path)?.let { return ToolExecutionResult(it, false, toolTitle = title) }
                            GitHostRepoDiff.fileDiff(dir, path, staged = false, untracked = false)
                        }
                        else -> GitHostRepoDiff.stagedDiff(dir)
                    }
                    ToolExecutionResult(truncate(text), true, toolTitle = title)
                }
                "branches" -> {
                    val arr = JSONArray()
                    GitHostRepo.branches(dir).forEach { b ->
                        arr.put(
                            JSONObject().put("name", b.name).put("current", b.isCurrent)
                                .put("remote", b.isRemote).put("upstream", b.upstream ?: JSONObject.NULL),
                        )
                    }
                    ToolExecutionResult(arr.toString(2), true, toolTitle = title)
                }
                "stashes" -> {
                    val arr = JSONArray()
                    GitHostRepo.stashes(dir).forEach { s ->
                        arr.put(JSONObject().put("index", s.index).put("subject", s.subject))
                    }
                    ToolExecutionResult(arr.toString(2), true, toolTitle = title)
                }
                "remote" -> {
                    val url = GitHostRepo.remote(dir)
                    // [T-git-panel-hardening] Kimlik bilgisi asla verilmez.
                    ToolExecutionResult(
                        JSONObject().put("remote", GitMask.maskRemoteUrl(url) ?: JSONObject.NULL)
                            .put("hasCredentials", GitMask.hasCredentials(url)).toString(2),
                        true, toolTitle = title,
                    )
                }
                "conflicts" -> {
                    val st = GitHostRepo.status(dir)
                    val arr = JSONArray()
                    st.entries.filter { it.code == 'U' }.map { it.path }.distinct().forEach { p ->
                        val blocks = runCatching { GitConflicts.count(File(dir, p).readText()) }.getOrDefault(0)
                        arr.put(JSONObject().put("path", p).put("blocks", blocks))
                    }
                    ToolExecutionResult(JSONObject().put("count", arr.length()).put("files", arr).toString(2), true, toolTitle = title)
                }
                "conflict_show" -> {
                    val path = obj.optString("path").trim()
                    validateRepoPath(path)?.let { return ToolExecutionResult(it, false, toolTitle = title) }
                    val f = File(dir, path)
                    if (!f.isFile) return ToolExecutionResult("Dosya yok: $path", false, toolTitle = title)
                    val text = f.readText()
                    val blocks = GitConflicts.parse(text)
                    val arr = JSONArray()
                    blocks.forEachIndexed { i, b ->
                        arr.put(
                            // [T-git-04-arayuz] blok kırpması kalktı: metin olduğu gibi
                            // (çıktı zarfı zaten `ToolOutputPolicy` ile sınırlanır).
                            JSONObject().put("index", i).put("line", b.startLine)
                                .put("ours", b.ours).put("theirs", b.theirs),
                        )
                    }
                    ToolExecutionResult(
                        JSONObject().put("path", path).put("hasConflict", blocks.isNotEmpty())
                            .put("count", blocks.size).put("blocks", arr).toString(2),
                        true, toolTitle = title,
                    )
                }
                "conflict_resolve" -> {
                    val path = obj.optString("path").trim()
                    validateRepoPath(path)?.let { return ToolExecutionResult(it, false, toolTitle = title) }
                    val choice = when (obj.optString("choice", "ours").lowercase()) {
                        "ours", "bizim", "benim" -> GitConflicts.Choice.OURS
                        "theirs", "onlarin", "onlarin", "onların" -> GitConflicts.Choice.THEIRS
                        "both", "ikisi" -> GitConflicts.Choice.BOTH
                        else -> return ToolExecutionResult("choice: ours|theirs|both olmalı.", false, toolTitle = title)
                    }
                    val err = GitHostRepoMutate.resolveConflict(dir, path, choice)
                    if (err != null) ToolExecutionResult("Çakışma çözülemedi: $err", false, toolTitle = title)
                    else ToolExecutionResult("Çözüldü ve stage'e eklendi: $path (${choice.name.lowercase()})", true, toolTitle = title)
                }
                "stage" -> {
                    if (obj.optBoolean("all", false)) {
                        GitHostRepo.stageAll(dir)
                        ToolExecutionResult("Tüm değişiklikler stage'e eklendi.", true, toolTitle = title)
                    } else {
                        val path = obj.optString("path").trim()
                        if (path.isEmpty()) return ToolExecutionResult("path (veya all=true) gerekli.", false, toolTitle = title)
                        validateRepoPath(path)?.let { return ToolExecutionResult(it, false, toolTitle = title) }
                        GitHostRepo.setStaged(dir, path, true)
                        ToolExecutionResult("Stage'e eklendi: $path", true, toolTitle = title)
                    }
                }
                "unstage" -> {
                    val path = obj.optString("path").trim()
                    if (path.isEmpty()) return ToolExecutionResult("path gerekli.", false, toolTitle = title)
                    validateRepoPath(path)?.let { return ToolExecutionResult(it, false, toolTitle = title) }
                    GitHostRepo.setStaged(dir, path, false)
                    ToolExecutionResult("Stage'den çıkarıldı: $path", true, toolTitle = title)
                }
                "commit" -> {
                    val message = obj.optString("message").trim()
                    if (message.isEmpty()) return ToolExecutionResult("message gerekli.", false, toolTitle = title)
                    if (message.length > 4000) return ToolExecutionResult("mesaj çok uzun (en fazla 4000).", false, toolTitle = title)
                    val st = GitHostRepo.status(dir)
                    if (st.entries.none { it.staged }) {
                        return ToolExecutionResult("Stage'de değişiklik yok — önce stage.", false, toolTitle = title)
                    }
                    if (st.entries.any { it.code == 'U' }) {
                        return ToolExecutionResult("Çözülmemiş çakışma var — önce conflicts'e bakıp çöz.", false, toolTitle = title)
                    }
                    val id = GitHostRepo.commitIdentity(dir, null, null)
                    val res = GitHostRepo.commit(dir, message, id)
                    if (!res.ok) ToolExecutionResult("Commit başarısız: ${res.message}", false, toolTitle = title)
                    else ToolExecutionResult("Commit oluşturuldu: $message", true, toolTitle = title)
                }
                "switch_branch" -> {
                    val name = obj.optString("name").trim()
                    validateBranchName(name)?.let { return ToolExecutionResult(it, false, toolTitle = title) }
                    val err = GitHostRepoGraph.checkout(dir, name, create = false)
                    if (err != null) ToolExecutionResult("Dal değiştirilemedi: $err", false, toolTitle = title)
                    else ToolExecutionResult("Dal değiştirildi: $name", true, toolTitle = title)
                }
                "create_branch" -> {
                    val name = obj.optString("name").trim()
                    validateBranchName(name)?.let { return ToolExecutionResult(it, false, toolTitle = title) }
                    val err = GitHostRepoGraph.checkout(dir, name, create = true)
                    if (err != null) ToolExecutionResult("Dal oluşturulamadı: $err", false, toolTitle = title)
                    else ToolExecutionResult("Dal oluşturuldu ve geçildi: $name", true, toolTitle = title)
                }
                // ---- yıkıcı (onay + undo token) ----
                "discard" -> {
                    val path = obj.optString("path").trim()
                    validateRepoPath(path)?.let { return ToolExecutionResult(it, false, toolTitle = title) }
                    val err = GitHostRepoMutate.discard(dir, path)
                    if (err != null) ToolExecutionResult("Discard başarısız: $err", false, toolTitle = title)
                    else ToolExecutionResult("Değişiklik geri alındı: $path (undo ile geri getirilebilir)", true, toolTitle = title)
                }
                "reset" -> {
                    val mode = obj.optString("mode", "mixed").lowercase()
                    if (mode !in setOf("soft", "mixed")) {
                        return ToolExecutionResult("Yalnız soft|mixed desteklenir (hard yok).", false, toolTitle = title)
                    }
                    val to = obj.optString("to", "HEAD~1").trim()
                    if (to.isEmpty() || to.contains(' ') || to.startsWith("-")) {
                        return ToolExecutionResult("Hedef geçersiz: $to", false, toolTitle = title)
                    }
                    val err = GitHostRepoMutate.reset(dir, mode, to)
                    if (err != null) ToolExecutionResult("Reset başarısız: $err", false, toolTitle = title)
                    else ToolExecutionResult("reset --$mode $to tamam (undo ile geri alınabilir)", true, toolTitle = title)
                }
                "revert" -> {
                    val hash = obj.optString("hash").trim()
                    if (hash.isEmpty() || hash.length > 64 || !Regex("^[0-9a-fA-F]+$").matches(hash)) {
                        return ToolExecutionResult("Geçersiz commit hash: $hash", false, toolTitle = title)
                    }
                    val id = GitHostRepo.commitIdentity(dir, null, null)
                    val err = GitHostRepoMutate.revert(dir, hash, id)
                    if (err != null) ToolExecutionResult("Revert başarısız: $err", false, toolTitle = title)
                    else ToolExecutionResult("Revert commit'i oluşturuldu: $hash (undo ile geri alınabilir)", true, toolTitle = title)
                }
                "amend" -> {
                    val message = obj.optString("message").trim()
                    if (message.isEmpty()) return ToolExecutionResult("amend için message gerekli.", false, toolTitle = title)
                    if (message.length > 4000) return ToolExecutionResult("mesaj çok uzun (en fazla 4000).", false, toolTitle = title)
                    val id = GitHostRepo.commitIdentity(dir, null, null)
                    val err = GitHostRepoMutate.amend(dir, message, id)
                    if (err != null) ToolExecutionResult("Amend başarısız: $err", false, toolTitle = title)
                    else ToolExecutionResult("Son commit yenilendi (undo ile geri alınabilir)", true, toolTitle = title)
                }
                "undo" -> {
                    val before = GitUndo.last(dir)
                    val err = GitHostRepoMutate.undo(dir)
                    if (err != null) ToolExecutionResult("Geri alınamadı: $err", false, toolTitle = title)
                    else ToolExecutionResult("Geri alındı: ${before?.let { GitUndo.describe(it) } ?: "?"}", true, toolTitle = title)
                }
                "tags" -> {
                    val arr = JSONArray()
                    GitHostRepoRefs.tags(dir).forEach { t ->
                        arr.put(JSONObject().put("name", t.name).put("target", t.target).put("annotated", t.annotated))
                    }
                    ToolExecutionResult(arr.toString(2), true, toolTitle = title)
                }
                "tag" -> {
                    val name = obj.optString("name").trim()
                    validateTagName(name)?.let { return ToolExecutionResult(it, false, toolTitle = title) }
                    val err = GitHostRepoRefs.createTag(dir, name, obj.optString("message"))
                    if (err != null) ToolExecutionResult("Etiket oluşturulamadı: $err", false, toolTitle = title)
                    else ToolExecutionResult("Etiket oluşturuldu: $name", true, toolTitle = title)
                }
                "remote_set" -> {
                    val url = obj.optString("url").trim()
                    validateRemoteUrl(url)?.let { return ToolExecutionResult(it, false, toolTitle = title) }
                    val err = GitHostRepoRefs.setRemote(dir, url)
                    if (err != null) ToolExecutionResult("Uzak adres yazılamadı: $err", false, toolTitle = title)
                    else ToolExecutionResult("Uzak adres güncellendi: ${GitMask.maskRemoteUrl(url)}", true, toolTitle = title)
                }
                "fetch" -> {
                    val err = GitHostRepoRefs.fetch(dir)
                    if (err != null) ToolExecutionResult("Fetch başarısız: $err", false, toolTitle = title)
                    else ToolExecutionResult("Fetch tamam (uzaktan okundu, yerel dal değişmedi)", true, toolTitle = title)
                }
                "audit" -> {
                    val arr = JSONArray()
                    GitAudit.recent(ctx, obj.optInt("limit", 30).coerceIn(1, 200)).forEach { e ->
                        arr.put(JSONObject().put("ts", e.tsMs).put("action", e.action).put("actor", e.actor).put("detail", e.detail).put("ok", e.ok))
                    }
                    ToolExecutionResult(arr.toString(2), true, toolTitle = title)
                }
                else -> ToolExecutionResult(
                    "Bilinmeyen eylem: $action (bilinen: ${(READ_ACTIONS + WRITE_ACTIONS).joinToString(", ")})",
                    false, errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = title,
                )
            }
        } catch (e: Exception) {
            ToolExecutionResult("Git panel hatası: ${e.message}", false, toolTitle = title)
        }
        // [T-git-03-refs] Yazma eylemleri denetim izine düşer (içerik yok, meta var).
        if (action in WRITE_ACTIONS) {
            GitAudit.record(ctx, action, actor = "agent", detail = auditDetail(obj, res), ok = res.success)
        }
        return res
    }

    private fun auditDetail(obj: JSONObject, res: ToolExecutionResult): String {
        val path = obj.optString("path").trim()
        val name = obj.optString("name").trim()
        return when {
            path.isNotEmpty() -> path
            name.isNotEmpty() -> name
            obj.optString("to").isNotBlank() -> obj.optString("to")
            else -> res.output.take(80)
        }
    }

    /** [T-git-03-refs] Etiket adı — dal adıyla aynı sıkı kurallar. */
    internal fun validateTagName(name: String): String? {
        if (name.isEmpty()) return "Etiket adı gerekli."
        if (name.length > 100) return "Etiket adı çok uzun."
        if (name.startsWith("-") || name.startsWith("/") || name.endsWith("/")) return "Etiket adı geçersiz: $name"
        if (name.contains("..") || name.endsWith(".lock") || name.contains(" ")) return "Etiket adı geçersiz: $name"
        if (!Regex("^[A-Za-z0-9._/-]+$").matches(name)) return "Etiket adında geçersiz karakter: $name"
        return null
    }

    /** [T-git-03-refs] Uzak adres: yalnız https / ssh / git@ biçimleri. */
    internal fun validateRemoteUrl(url: String): String? {
        if (url.isEmpty()) return "url gerekli."
        if (url.length > 500) return "url çok uzun."
        if (url.contains(" ") || url.contains("\n")) return "url geçersiz."
        val ok = url.startsWith("https://") || url.startsWith("ssh://") ||
            (url.startsWith("git@") && url.contains(':')) || url.startsWith("file://")
        return if (ok) null else "url biçimi desteklenmiyor (https://, ssh://, git@host:yol)"
    }

    /** Yazma eylemleri (gate: ASK). */
    val WRITE_ACTIONS: Set<String> = setOf(
        "stage", "unstage", "stage_all", "commit", "switch_branch", "create_branch",
        // [T-git-panel-undo] yıkıcı: onay + undo token
        "discard", "reset", "revert", "amend", "undo",
        // [T-git-panel-conflict] çakışma çözümü: onay ister
        "conflict_resolve",
        // [T-git-03-refs] etiket/uzak/fetch: onay ister
        "tag", "remote_set", "fetch",
    )

    /** [T-git-panel-hardening] Branch/tag adı: `shellQuote`'a ek ilk kapı. */
    internal fun validateBranchName(name: String): String? {
        if (name.isEmpty()) return "Dal adı gerekli."
        if (name.length > 100) return "Dal adı çok uzun."
        if (name.startsWith("-")) return "Dal adı '-' ile başlayamaz."
        if (name.contains("..") || name.contains("//") || name.endsWith(".lock")) return "Dal adı geçersiz: $name"
        if (!Regex("^[A-Za-z0-9._/-]+$").matches(name)) return "Dal adında geçersiz karakter: $name"
        return null
    }

    /** Göreli repo yolu: `..` / mutlak / ters bölü reddedilir. */
    internal fun validateRepoPath(path: String): String? {
        if (path.isEmpty()) return "Yol gerekli."
        if (path.startsWith("/") || path.contains('\\')) return "Yol geçersiz: $path"
        if (path.split('/').any { it == ".." }) return "Yol dizin dışına çıkıyor: $path"
        return null
    }

    private fun commitsJson(list: List<GitCli.GitCommit>): String {
        val arr = JSONArray()
        list.forEach { c ->
            arr.put(
                JSONObject().put("hash", c.hash).put("short", c.shortHash)
                    .put("author", c.author).put("subject", c.subject),
            )
        }
        return arr.toString(2)
    }

    private fun truncate(text: String): String {
        val max = 64 * 1024
        if (text.length <= max) return text
        return text.take(max) + "\n… (kısaltıldı: ${text.length} karakterden ilk $max)"
    }
}
