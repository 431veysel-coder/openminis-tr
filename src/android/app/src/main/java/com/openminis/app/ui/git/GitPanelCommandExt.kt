package com.openminis.app.ui.git

import com.openminis.app.git.GitActionSpec
import com.openminis.app.git.GitCli
import com.openminis.app.git.GitCommandCenter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * [T-git-command-center] Git paneli komuta merkezi durumu — ViewModel'den ayrı
 * dosyada, böylece panel dosyası 800 satır sınırında kalır.
 *
 * Durum: son 50 komutluk maskeli günlük, onay bekleyen yıkıcı eylem, yarıda
 * kalan işlem etiketi. Yan etki tek kanaldan geçer: [mutate] (ViewModel'in
 * kendi kapısı).
 */
internal class GitPanelCommandController(
    private val sessionId: String,
    private val guestRoot: () -> String?,
    private val hostDir: () -> File?,
    private val mutate: (suspend () -> String?) -> Unit,
    private val notice: (String) -> Unit,
) {
    private val _journal = MutableStateFlow<List<String>>(emptyList())
    val journal: StateFlow<List<String>> = _journal.asStateFlow()

    private val _pendingConfirmation = MutableStateFlow<GitActionSpec?>(null)
    val pendingConfirmation: StateFlow<GitActionSpec?> = _pendingConfirmation.asStateFlow()

    private val _inProgress = MutableStateFlow<String?>(null)
    val inProgress: StateFlow<String?> = _inProgress.asStateFlow()

    private var pending: Triple<String, String?, String?>? = null

    /** Eylem kataloğundan komut; yıkıcıysa onay yayınlar, çalıştırmaz. */
    fun runAction(id: String, arg: String? = null, message: String? = null) {
        val spec = GitCommandCenter.action(id) ?: run { notice("Bilinmeyen eylem: $id"); return }
        if (GitCommandCenter.requiresConfirmation(id)) {
            pending = Triple(id, arg, message)
            _pendingConfirmation.value = spec
            return
        }
        execute(id, arg, message)
    }

    fun confirmPending() {
        val p = pending ?: return
        pending = null
        _pendingConfirmation.value = null
        execute(p.first, p.second, p.third)
    }

    fun cancelPending() {
        pending = null
        _pendingConfirmation.value = null
    }

    fun dismissJournal() { _journal.value = emptyList() }

    fun record(args: List<String>) {
        val line = GitCommandCenter.maskCredentials("git " + args.joinToString(" ") { it.take(200) })
        _journal.value = GitCommandCenter.trimJournal(_journal.value + line, 50)
    }

    private fun execute(id: String, arg: String?, message: String?) {
        val args = GitCommandCenter.actionArgs(id, arg, message) ?: run { notice("Argüman eksik: $id"); return }
        record(args)
        val root = guestRoot()
        mutate {
            val err = GitCli.execSimple(sessionId, *args.toTypedArray(), root = root)
            if (err == null) null else "git ${args.joinToString(" ")}: $err"
        }
    }

    /** Repo .git dizininden yarıda kalan işlem etiketini tazeler. */
    fun refreshInProgress() {
        val dir = listOfNotNull(hostDir()?.let { File(it, ".git") }, guestRoot()?.let { File(it, ".git") })
            .firstOrNull { it.exists() }
        _inProgress.value = GitCommandCenter.inProgressLabel(dir)
    }

    /** [T-git-continue] Yarıda işlem devam/iptal komutunu doğrudan çalıştırır. */
    fun runRaw(command: String) {
        val argv = command.trim().removePrefix("git ").split(" ").filter { it.isNotBlank() }
        if (argv.isEmpty()) return
        record(argv)
        val root = guestRoot()
        mutate {
            val err = GitCli.execSimple(sessionId, *argv.toTypedArray(), root = root)
            if (err == null) null else "git ${argv.joinToString(" ")}: $err"
        }
    }
}
