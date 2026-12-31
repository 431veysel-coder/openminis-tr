package com.openminis.app.ui.git

import com.openminis.app.git.GitAudit
import com.openminis.app.git.GitHostRepoMutate
import com.openminis.app.git.GitHostRepoRefs
import com.openminis.app.git.GitMask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [T-git-03-refs] Refs sekmesi + undo şeridi için VM genişletmeleri.
 * Hepsi `mutate` kapısından geçer (tek uçuş, sonuç `notice` olarak görünür).
 */

internal fun GitPanelViewModel.fetchRemote() {
    mutate {
        val dir = hostDir ?: return@mutate "depo bulunamadı"
        val err = withContext(Dispatchers.IO) { GitHostRepoRefs.fetch(dir) }
        GitAudit.record(app, "fetch", actor = "user", detail = err ?: "ok", ok = err == null)
        if (err != null) "Fetch başarısız: $err" else null
    }
}

internal fun GitPanelViewModel.undoLast() {
    mutate {
        val dir = hostDir ?: return@mutate "depo bulunamadı"
        val err = withContext(Dispatchers.IO) { GitHostRepoMutate.undo(dir) }
        GitAudit.record(app, "undo", actor = "user", detail = err ?: "ok", ok = err == null)
        if (err != null) "Geri alınamadı: $err" else null
    }
}

internal fun GitPanelViewModel.createTag(name: String, message: String = "") {
    mutate {
        val dir = hostDir ?: return@mutate "depo bulunamadı"
        val err = withContext(Dispatchers.IO) { GitHostRepoRefs.createTag(dir, name, message) }
        GitAudit.record(app, "tag", actor = "user", detail = name, ok = err == null)
        if (err != null) "Etiket oluşturulamadı: $err" else null
    }
}

internal fun GitPanelViewModel.setRemoteUrl(url: String) {
    mutate {
        val dir = hostDir ?: return@mutate "depo bulunamadı"
        val err = withContext(Dispatchers.IO) { GitHostRepoRefs.setRemote(dir, url) }
        GitAudit.record(app, "remote_set", actor = "user", detail = GitMask.maskRemoteUrl(url) ?: "", ok = err == null)
        if (err != null) "Uzak adres yazılamadı: $err" else null
    }
}
