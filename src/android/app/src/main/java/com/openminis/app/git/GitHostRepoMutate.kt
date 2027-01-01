package com.openminis.app.git

import org.eclipse.jgit.api.ResetCommand
import org.eclipse.jgit.lib.PersonIdent
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.treewalk.TreeWalk
import java.io.File
import java.util.UUID

/**
 * [T-git-panel-undo] JGit üzerinde yıkıcı işlemler + tek adımlık geri alma.
 *
 * Tasarım (atölye `02-sozlesme/01-arac-v2.md`):
 *  - Her yıkıcı işlem öncesi [GitUndo] kaydı yazılır (`discard` dosyaları
 *    `.git/minis-undo/files/<id>/` altına yedekler; `reset`/`revert`/`amend`
 *    önceki HEAD'i saklar).
 *  - [undo] son kaydı geri alır.
 *  - `reset --hard` ve `clean` burada **yoktur** (atölye kararı: terminal).
 *
 * Tüm fonksiyonlar senkron; çağıran coroutine içinde sarar.
 * Dönüş: `null` = başarı, aksi halde kullanıcıya gösterilecek hata metni.
 */
object GitHostRepoMutate {

    private fun headHash(dir: File): String? = runCatching {
        GitHostRepo.open(dir)?.use { g -> g.repository.resolve("HEAD")?.name }
    }.getOrNull()

    private fun isTrackedInHead(dir: File, rel: String): Boolean = runCatching {
        GitHostRepo.open(dir)?.use { g ->
            val repo = g.repository
            val head = repo.resolve("HEAD") ?: return@use false
            RevWalk(repo).use { walk ->
                val tree = walk.parseCommit(head).tree
                TreeWalk.forPath(repo, rel, tree) != null
            }
        } ?: false
    }.getOrDefault(false)

    private fun backupFile(dir: File, id: String, rel: String) {
        val src = File(dir, rel)
        if (!src.isFile) return
        val dst = File(GitUndo.fileBackupDir(dir, id), rel)
        dst.parentFile?.mkdirs()
        runCatching { src.copyTo(dst, overwrite = true) }
    }

    /**
     * Çalışma ağacındaki bir dosyanın değişikliklerini geri alır.
     *  - izlenen dosya → HEAD'den geri yüklenir (index + çalışma ağacı);
     *  - untracked/stage'lenmiş-yeni dosya → silinir.
     * Öncesinde dosya yedeklenir; [undo] yedekten geri koyar.
     */
    fun discard(dir: File, path: String): String? {
        val rel = path.replace('\\', '/').trimStart('/')
        if (rel.isEmpty() || rel.split('/').any { it == ".." }) return "yol geçersiz: $path"
        val git = GitHostRepo.open(dir) ?: return "not a git repository"
        val id = "u" + System.currentTimeMillis().toString(36) + "-" + UUID.randomUUID().toString().take(6)
        git.use { g ->
            val target = File(dir, rel)
            backupFile(dir, id, rel)
            val tracked = isTrackedInHead(dir, rel)
            try {
                if (tracked) {
                    g.checkout().setStartPoint("HEAD").addPath(rel).call()
                } else {
                    // stage'lenmiş yeni dosya: index'ten çıkar + sil
                    runCatching { g.reset().setRef("HEAD").addPath(rel).call() }
                    if (target.isFile) target.delete()
                }
            } catch (e: Exception) {
                return e.message ?: "discard başarısız"
            }
        }
        GitUndo.save(dir, GitUndo.Entry(id = id, kind = "discard", paths = listOf(rel), atMs = System.currentTimeMillis()))
        return null
    }

    /** `reset --soft|mixed <to>`; `hard` kabul edilmez. */
    fun reset(dir: File, mode: String, to: String): String? {
        val m = mode.lowercase()
        val type = when (m) {
            "soft" -> ResetCommand.ResetType.SOFT
            "mixed" -> ResetCommand.ResetType.MIXED
            else -> return "geçersiz mod: $mode (yalnız soft|mixed)"
        }
        val git = GitHostRepo.open(dir) ?: return "not a git repository"
        val oldHead = headHash(dir)
        git.use { g ->
            val repo = g.repository
            val target = repo.resolve(to) ?: return "hedef bulunamadı: $to"
            try {
                g.reset().setMode(type).setRef(target.name).call()
            } catch (e: Exception) {
                return e.message ?: "reset başarısız"
            }
        }
        GitUndo.save(
            dir,
            GitUndo.Entry(
                id = "u" + System.currentTimeMillis().toString(36),
                kind = "reset", oldHead = oldHead, mode = m, atMs = System.currentTimeMillis(),
            ),
        )
        return null
    }

    /** `git revert <hash>` — yeni bir geri-alma commit'i üretir. */
    fun revert(dir: File, hash: String, identity: PersonIdent): String? {
        val git = GitHostRepo.open(dir) ?: return "not a git repository"
        val oldHead = headHash(dir)
        git.use { g ->
            val repo = g.repository
            val target = repo.resolve(hash) ?: return "commit bulunamadı: $hash"
            try {
                g.revert().include(target).setOurCommitName(identity.name).call()
            } catch (e: Exception) {
                return e.message ?: "revert başarısız"
            }
        }
        GitUndo.save(
            dir,
            GitUndo.Entry(
                id = "u" + System.currentTimeMillis().toString(36),
                kind = "revert", oldHead = oldHead, atMs = System.currentTimeMillis(),
            ),
        )
        return null
    }

    /** `git commit --amend` — son commit'in mesajını değiştirir (ağaç aynı). */
    fun amend(dir: File, message: String, identity: PersonIdent): String? {
        val git = GitHostRepo.open(dir) ?: return "not a git repository"
        val oldHead = headHash(dir)
        git.use { g ->
            try {
                g.commit().setAmend(true).setMessage(message)
                    .setAuthor(identity).setCommitter(identity).call()
            } catch (e: Exception) {
                return e.message ?: "amend başarısız"
            }
        }
        GitUndo.save(
            dir,
            GitUndo.Entry(
                id = "u" + System.currentTimeMillis().toString(36),
                kind = "amend", oldHead = oldHead, atMs = System.currentTimeMillis(),
            ),
        )
        return null
    }

    /**
     * [T-git-panel-conflict] Çakışan dosyayı seçime göre çözer (ours/theirs/both)
     * ve stage'e ekler. Dosya ikili/değiştir-sil ise ya da çakışma işareti
     * taşımıyorsa anlamlı hata döner.
     */
    fun resolveConflict(dir: File, path: String, choice: GitConflicts.Choice): String? {
        val rel = path.replace('\\', '/').trimStart('/')
        if (rel.isEmpty() || rel.split('/').any { it == ".." }) return "yol geçersiz: $path"
        val f = File(dir, rel)
        if (!f.isFile) return "dosya yok: $rel (silinmiş taraflı çakışma olabilir)"
        val text = runCatching { f.readText() }.getOrNull() ?: return "dosya okunamadı: $rel"
        if (!GitConflicts.hasConflict(text)) return "çakışma işareti yok: $rel (ikili dosya ya da değiştir/sil)"
        val resolved = GitConflicts.resolve(text, choice)
        runCatching { f.writeText(resolved) }.onFailure { return it.message ?: "yazılamadı" }
        return runCatching {
            GitHostRepo.setStaged(dir, rel, true)
            null
        }.getOrElse { it.message ?: "stage başarısız" }
    }

    /** Son yıkıcı işlemi geri alır. Kayıt yoksa hata metni döner. */
    fun undo(dir: File): String? {
        val e = GitUndo.last(dir) ?: return "geri alınacak işlem yok"
        return when (e.kind) {
            "discard" -> {
                var missing = false
                for (rel in e.paths) {
                    val src = File(GitUndo.fileBackupDir(dir, e.id), rel)
                    val dst = File(dir, rel)
                    if (src.isFile) {
                        dst.parentFile?.mkdirs()
                        runCatching { src.copyTo(dst, overwrite = true) }
                    } else missing = true
                }
                GitUndo.clear(dir)
                if (missing) "yedek dosya bulunamadı" else null
            }
            "reset", "revert", "amend" -> {
                val old = e.oldHead ?: return "kayıtta önceki HEAD yok"
                val git = GitHostRepo.open(dir) ?: return "not a git repository"
                var err: String? = null
                git.use { g ->
                    try {
                        // revert/amend undo → soft (değişiklikler index'te kalır)
                        val type = if (e.kind == "reset" && e.mode == "mixed") ResetCommand.ResetType.MIXED
                        else ResetCommand.ResetType.SOFT
                        g.reset().setMode(type).setRef(old).call()
                    } catch (ex: Exception) {
                        err = ex.message ?: "undo başarısız"
                    }
                }
                if (err == null) GitUndo.clear(dir)
                err
            }
            else -> "bilinmeyen kayıt türü: ${e.kind}"
        }
    }
}
