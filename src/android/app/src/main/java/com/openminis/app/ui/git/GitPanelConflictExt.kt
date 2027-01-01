package com.openminis.app.ui.git

import com.openminis.app.git.GitConflicts
import com.openminis.app.git.GitHostRepoMutate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [T-git-panel-conflict] Çakışma çözümü için ViewModel genişletmesi —
 * `GitPanelBranchExt` deseniyle aynı: mutate kapısından geçer, hata olursa
 * panel notu olarak görünür.
 */
internal fun GitPanelViewModel.resolveConflict(path: String, choice: GitConflicts.Choice) {
    mutate {
        val dir = hostDir ?: return@mutate "depo bulunamadı"
        withContext(Dispatchers.IO) { GitHostRepoMutate.resolveConflict(dir, path, choice) }
    }
}

/**
 * [T-git-04-arayuz] Çakışan dosyanın metnini oku (yan yana görünüm için).
 * Dosya yoksa/okunamazsa boş dize — diyalog "blok bulunamadı" der.
 */
internal fun GitPanelViewModel.readConflictText(path: String): String {
    val dir = hostDir ?: return ""
    return runCatching { java.io.File(dir, path).readText() }.getOrDefault("")
}

/** Aynı çakışmayı tüm dosyalar için uygular (ör. "hepsini bizimki yap"). */
internal fun GitPanelViewModel.resolveAllConflicts(paths: List<String>, choice: GitConflicts.Choice) {
    mutate {
        val dir = hostDir ?: return@mutate "depo bulunamadı"
        var firstError: String? = null
        for (p in paths) {
            val err = withContext(Dispatchers.IO) { GitHostRepoMutate.resolveConflict(dir, p, choice) }
            if (err != null && firstError == null) firstError = "$p: $err"
        }
        firstError
    }
}
