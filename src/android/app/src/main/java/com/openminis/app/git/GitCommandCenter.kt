package com.openminis.app.git

/**
 * [T-git-command-center] Git paneli komuta merkezinin saf modeli.
 *
 * Yıkıcılık sınıflandırması, işlem günlüğü kırpma (son 50), reset modları,
 * cherry-pick/revert/rebase akışları ve dal/uzak ad doğrulaması burada.
 * Panel (ui/git) yalnız bu çıktılara göre onay diyaloğu açar.
 */
enum class GitResetMode(val flag: String, val danger: Boolean) {
    SOFT("--soft", false),
    MIXED("--mixed", false),
    HARD("--hard", true),
}

/** Bir git paneli eyleminin onay gerektirip gerektirmediği. */
data class GitActionSpec(
    val id: String,
    val title: String,
    val destructive: Boolean = false,
    /** Yıkıcıysa onay metnini netleştiren uyarı satırı. */
    val warning: String = "",
)

object GitCommandCenter {
    /** Panelin komut kataloğu — her satır UI'da bir eylem. */
    val ACTIONS: List<GitActionSpec> = listOf(
        GitActionSpec("fetch", "Uzakları getir"),
        GitActionSpec("pull", "Çek (fast-forward)"),
        GitActionSpec("pull_rebase", "Çek (rebase)", destructive = true,
            warning = "Yerel commit'ler yeniden yazılır"),
        GitActionSpec("push", "Gönder"),
        GitActionSpec("push_lease", "Zorla gönder (force-with-lease)", destructive = true,
            warning = "Uzak dal geçmişi değişir"),
        GitActionSpec("merge", "Birleştir"),
        GitActionSpec("rebase", "Rebase", destructive = true,
            warning = "Commit geçmişi yeniden yazılır"),
        GitActionSpec("cherry_pick", "Cherry-pick"),
        GitActionSpec("revert", "Geri al (yeni commit)"),
        GitActionSpec("reset_soft", "Reset: dosyaları koru", destructive = true,
            warning = "HEAD geri alınır, değişiklikler sahnelenir"),
        GitActionSpec("reset_mixed", "Reset: sahneyi boşalt", destructive = true,
            warning = "HEAD geri alınır, değişiklikler korunur"),
        GitActionSpec("reset_hard", "Reset: her şeyi sil", destructive = true,
            warning = "Kaydedilmemiş değişiklikler GERİ GELMEZ"),
        GitActionSpec("tag_create", "Etiket oluştur"),
        GitActionSpec("tag_delete", "Etiketi sil", destructive = true,
            warning = "Etiket uzakta silinmez"),
        GitActionSpec("remote_add", "Uzak ekle"),
        GitActionSpec("remote_edit", "Uzaktan düzenle"),
        GitActionSpec("remote_remove", "Uzak sil", destructive = true,
            warning = "Uzak bağlantısı kimlik bilgileriyle birlikte kalkar"),
        GitActionSpec("discard_file", "Dosyadaki değişiklikleri at", destructive = true,
            warning = "Dosya değişiklikleri kurtarılamaz"),
        GitActionSpec("stash_drop", "Stash kaydını sil", destructive = true,
            warning = "Stash kaydı geri getirilemez"),
        GitActionSpec("amend", "Son commit'i düzelt", destructive = true,
            warning = "Commit geçmişi yeniden yazılır"),
        GitActionSpec("fixup", "Fixup commit'i oluştur"),
        GitActionSpec("revert_commit", "Son commit'i geri al", destructive = true,
            warning = "Yeni bir geri alma commit'i eklenir"),
    )

    fun action(id: String): GitActionSpec? = ACTIONS.firstOrNull { it.id == id }

    /** Onay gerektiren eylem mi? Katalogda olmayan eylem muhafazakâr: onay ister. */
    fun requiresConfirmation(id: String): Boolean = action(id)?.destructive ?: true

    /** Yarıda kalan işlemi başlıkta etiketlemek için (rebase / merge / cherry-pick / revert). */
    fun inProgressLabel(gitDir: java.io.File?): String? {
        if (gitDir == null || !gitDir.isDirectory) return null
        val names = mapOf(
            "rebase-merge" to "Rebase sürüyor",
            "rebase-apply" to "Rebase sürüyor",
            "MERGE_HEAD" to "Birleştirme sürüyor",
            "CHERRY_PICK_HEAD" to "Cherry-pick sürüyor",
            "REVERT_HEAD" to "Revert sürüyor",
            "BISECT_LOG" to "Bisect sürüyor",
        )
        return names.entries.firstOrNull { (n, _) -> java.io.File(gitDir, n).exists() }?.value
    }

    /** Yarıda kalan işlem varsa devam/iptal komutları. */
    fun continueCommands(label: String?): Pair<String, String>? = when (label) {
        "Rebase sürüyor" -> "git rebase --continue" to "git rebase --abort"
        "Birleştirme sürüyor" -> "git commit" to "git merge --abort"
        "Cherry-pick sürüyor" -> "git cherry-pick --continue" to "git cherry-pick --abort"
        "Revert sürüyor" -> "git revert --continue" to "git revert --abort"
        "Bisect sürüyor" -> "git bisect good" to "git bisect reset"
        else -> null
    }

    /** Reset komutunu moda göre üretir; mode null ise yalnız mod bayrağı. */
    fun resetArgs(mode: GitResetMode, target: String = "HEAD~1"): List<String> =
        listOf("reset", mode.flag, target)

    /** Dal/etiket adı doğrulaması (git check-ref-format'ın daraltılmış hâli). */
    fun isValidRefName(name: String): Boolean {
        val n = name.trim()
        if (n.isEmpty() || n.length > 200) return false
        if (n.startsWith("-") || n.startsWith(".") || n.endsWith(".") || n.endsWith("/") || n.startsWith("/")) return false
        if (n.contains("..") || n.contains(" ") || n.contains("~") || n.contains("^") ||
            n.contains(":") || n.contains("?") || n.contains("*") || n.contains("[") || n.contains("\\")
        ) return false
        if (n.contains("@{") || n == "@" || n.contains("//")) return false
        if (n.split('/').any { it.isEmpty() || it.startsWith(".") || it.endsWith(".lock") }) return false
        return Regex("^[A-Za-z0-9._/-]+$").matches(n)
    }

    /** Uzak URL doğrulaması: ssh, https, git, file veya yerel yol. */
    fun validRemoteUrl(url: String): Boolean {
        val u = url.trim()
        if (u.isEmpty()) return false
        if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://.*").matches(u)) return true
        if (Regex("^git@[\\w.-]+:.+").matches(u)) return true
        if (Regex("^[\\w.-]+@[\\w.-]+:.+").matches(u)) return true
        if (u.startsWith("/") || u.startsWith("./") || u.startsWith("../") || u.startsWith("~")) return true
        return Regex("^[A-Za-z]:[\\\\/].*").matches(u)
    }

    /**
     * İşlem günlüğünü kırpar: son [limit] komut, en yenisi sonda. Boş/blank
     * satırlar düşer; günlük asla gizli bilgi (token) içermeli — çağıran
     * maskelemeyi yapar.
     */
    fun trimJournal(lines: List<String>, limit: Int = 50): List<String> {
        if (limit <= 0) return emptyList()
        return lines.filter { it.isNotBlank() }.takeLast(limit)
    }

    /** Commit başlığından kısa tek satır özet. */
    fun shortTitle(message: String, max: Int = 60): String {
        val first = message.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return if (first.length <= max) first else first.take(max - 1) + "…"
    }

    /** Kirli çalışma ağacında geçiş engeli: (dirtyCount, blocked). */
    fun checkoutBlocked(dirtyCount: Int, force: Boolean): Boolean = dirtyCount > 0 && !force

    /** [T-git-mask] URL/komut satırındaki kimlik bilgisini gizler: https://user:token@host → https://***@host. */
    fun maskCredentials(text: String): String =
        Regex("https?://[^/@\\s]+@").replace(text) { m -> m.value.substringBefore("://") + "://***@" }

    /** [T-git-argv] Panel eylemi → git argv listesi (onay geçidinden sonra çalıştırılır). */
    fun actionArgs(id: String, arg: String? = null, message: String? = null): List<String>? = when (id) {
        "fetch" -> listOf("fetch", "--prune")
        "pull" -> listOf("pull", "--ff-only")
        "pull_rebase" -> listOf("pull", "--rebase")
        "push" -> listOf("push")
        "push_lease" -> listOf("push", "--force-with-lease")
        "merge" -> listOfNotNull("merge", arg?.takeIf { it.isNotBlank() })
        "rebase" -> listOfNotNull("rebase", arg?.takeIf { it.isNotBlank() })
        "cherry_pick" -> listOfNotNull("cherry-pick", arg?.takeIf { it.isNotBlank() })
        "revert" -> listOfNotNull("revert", "--no-edit", arg?.takeIf { it.isNotBlank() })
        "reset_soft" -> resetArgs(GitResetMode.SOFT, arg?.takeIf { it.isNotBlank() } ?: "HEAD~1")
        "reset_mixed" -> resetArgs(GitResetMode.MIXED, arg?.takeIf { it.isNotBlank() } ?: "HEAD~1")
        "reset_hard" -> resetArgs(GitResetMode.HARD, arg?.takeIf { it.isNotBlank() } ?: "HEAD~1")
        "tag_create" -> listOfNotNull("tag", arg?.takeIf { it.isNotBlank() })
        "tag_delete" -> listOfNotNull("tag", "-d", arg?.takeIf { it.isNotBlank() })
        "remote_add" -> arg?.split("=", limit = 2)?.takeIf { it.size == 2 }?.let { listOf("remote", "add", it[0], it[1]) }
        "remote_edit" -> arg?.split("=", limit = 3)?.takeIf { it.size == 3 }?.let { listOf("remote", "set-url", it[0], it[2].ifBlank { it[1] }) }
        "remote_remove" -> listOfNotNull("remote", "remove", arg?.takeIf { it.isNotBlank() })
        "discard_file" -> listOfNotNull("checkout", "--", arg?.takeIf { it.isNotBlank() })
        "stash_drop" -> listOf("stash", "drop", arg?.takeIf { it.isNotBlank() } ?: "stash@{0}")
        "amend" -> listOf("commit", "--amend", "--no-edit")
        "fixup" -> listOf("commit", "--fixup", arg?.takeIf { it.isNotBlank() } ?: "HEAD~1")
        "revert_commit" -> listOf("revert", "--no-edit", arg?.takeIf { it.isNotBlank() } ?: "HEAD")
        else -> null
    }

    /** [T-git-filetype] Dosya türü filtresi: "M" değişen, "A" eklenen, "D" silinen. */
    fun matchesFileType(status: String?, wanted: String?): Boolean {
        if (wanted.isNullOrBlank() || wanted.equals("ALL", true)) return true
        val st = status?.trim().orEmpty()
        return when (wanted.uppercase()) {
            "M" -> st.contains("M") || st.contains("R")
            "A" -> st.contains("A") || st.contains("?")
            "D" -> st.contains("D")
            else -> true
        }
    }
}
