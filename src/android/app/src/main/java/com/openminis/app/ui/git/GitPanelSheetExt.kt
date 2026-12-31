package com.openminis.app.ui.git

import androidx.lifecycle.viewModelScope
import com.openminis.app.git.GitCli
import com.openminis.app.git.GitHostRepoDiff
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * [T-git-04-arayuz] GitPanelViewModel bölme — sekme seçimi, geçmiş arama
 * kutusu ve commit-sheet / commit-dosya-diff açıcıları kendi dosyasında.
 *
 * Gövdeler GitPanelViewModel.kt'den **birebir** taşındı (davranış değişmedi);
 * erişilen alanlar (`_state`, `searchJob`, `hostDir`, `guestRoot`, `sessionId`)
 * zaten `internal` olduğu için çağrı yerleri (`viewModel.selectTab(...)` vb.)
 * değişmedi.
 */

internal fun GitPanelViewModel.selectTab(tab: GitPanelTab) {
    _state.update { it.copy(tab = tab) }
}

internal fun GitPanelViewModel.setSearchQuery(query: String) {
    _state.update { it.copy(searchQuery = query) }
    searchJob?.cancel()
    val q = query.trim()
    if (q.isEmpty()) {
        _state.update {
            it.copy(searchResults = emptyList(), searching = false, searchHasMore = false, searchLoadingMore = false)
        }
        return
    }
    searchJob = viewModelScope.launch { runHistorySearch(q) }
}

/** Branch switcher filter (ZCode's "搜索分支" box). */
internal fun GitPanelViewModel.setBranchSearch(query: String) {
    _state.update { it.copy(branchSearch = query) }
}

/** Open the commit-detail sheet and fill it from the native/sandbox path. */
internal fun GitPanelViewModel.openCommitSheet(hash: String) {
    if (_state.value.busy) return
    val dir = hostDir
    viewModelScope.launch {
        _state.update { it.copy(commitSheet = GitCommitSheet(hash)) }
        val detail = withContext(Dispatchers.IO) {
            runCatching {
                if (dir != null) GitHostRepoDiff.commitDetail(dir, hash)
                else GitCli.commitDetail(sessionId, hash, guestRoot)
            }.getOrNull()
        }
        val files = withContext(Dispatchers.IO) {
            runCatching {
                if (dir != null) GitHostRepoDiff.commitNumstat(dir, hash)
                else GitCli.commitNumstat(sessionId, hash, guestRoot)
            }.getOrDefault(emptyList())
        }
        _state.update {
            it.copy(
                commitSheet = GitCommitSheet(
                    hash = hash,
                    detail = detail,
                    files = files,
                    error = if (detail == null) "commit detail unavailable" else null,
                ),
            )
        }
    }
}

internal fun GitPanelViewModel.closeCommitSheet() {
    _state.update { it.copy(commitSheet = null) }
}

/** Diff of one file inside a commit — replaces the sheet (overlay z-order). */
internal fun GitPanelViewModel.openCommitFileDiff(hash: String, path: String) {
    val dir = hostDir
    viewModelScope.launch {
        _state.update {
            it.copy(
                commitSheet = null,
                diff = GitDiffView(path, loading = true, content = ""),
            )
        }
        val content = withContext(Dispatchers.IO) {
            runCatching {
                if (dir != null) GitHostRepoDiff.commitFileDiff(dir, hash, path)
                else GitCli.commitFileDiff(sessionId, hash, path, guestRoot)
            }.getOrDefault("(diff unavailable)")
        }
        _state.update {
            it.copy(diff = GitDiffView(path, loading = false, content = content))
        }
    }
}
