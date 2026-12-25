package com.openminis.app.ui.git

import androidx.lifecycle.viewModelScope
import com.openminis.app.git.GitCli
import com.openminis.app.git.GitCli.GitCommit
import com.openminis.app.git.GitCli.GitFileEntry
import com.openminis.app.git.GitHostRepoDiff
import com.openminis.app.git.GitHostRepoGraph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ViewModel extensions extracted to keep [GitPanelViewModel] under the
 * architecture-policy line cap: full-history search and the diff loaders.
 * Same package, so Compose call sites resolve them without imports; all VM
 * fields they touch (`_state`, `hostDir`, `guestRoot`, `sessionId`,
 * `searchJob`) are internal.
 */

/** Debounced full-history search runner — called by `setSearchQuery`. */
internal suspend fun GitPanelViewModel.runHistorySearch(q: String) {
    _state.update { it.copy(searching = true) }
    delay(GitPanelViewModel.SEARCH_DEBOUNCE_MS)
    val dir = hostDir
    val results = withContext(Dispatchers.IO) {
        try {
            if (dir != null) {
                GitHostRepoGraph.search(dir, q, 0, GitPanelViewModel.SEARCH_RESULT_LIMIT)
            } else {
                GitCli.searchLog(sessionId, q, 0, GitPanelViewModel.SEARCH_RESULT_LIMIT, guestRoot)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            emptyList()
        }
    }
    // A newer keystroke owns the box — never paint an older result.
    if (_state.value.searchQuery.trim() != q) return
    _state.update { it.copy(searchResults = results, searching = false) }
}

/**
 * Working-tree file diff. [GitFileEntry.origPath] is passed as the rename
 * source so a staged rename diffs the old path from HEAD against the new
 * path in the index instead of painting the file as fully added.
 */
internal fun GitPanelViewModel.openFileDiff(entry: GitFileEntry) {
    val dir = hostDir
    val renameFrom = entry.origPath.takeIf { it != entry.path }
    viewModelScope.launch {
        _state.update {
            it.copy(diff = GitDiffView(entry.path, loading = true, content = ""))
        }
        val content = withContext(Dispatchers.IO) {
            try {
                if (dir != null) {
                    GitHostRepoDiff.fileDiff(dir, entry.path, entry.staged, entry.untracked, renameFrom)
                } else {
                    GitCli.fileDiff(sessionId, entry, guestRoot)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                "(diff unavailable)"
            }
        }
        // Stale-result guard: a second tap (or close) happened while this
        // read was in flight — never overwrite the newer selection.
        _state.update {
            if (it.diff?.title != entry.path) it
            else it.copy(diff = GitDiffView(entry.path, loading = false, content = content))
        }
    }
}

/** Whole-commit diff vs its first parent (same stale-result guard). */
internal fun GitPanelViewModel.openCommitDiff(commit: GitCommit) {
    val dir = hostDir
    val title = "${commit.shortHash} ${commit.subject}"
    viewModelScope.launch {
        _state.update {
            it.copy(diff = GitDiffView(title, loading = true, content = ""))
        }
        val content = withContext(Dispatchers.IO) {
            try {
                if (dir != null) GitHostRepoDiff.commitDiff(dir, commit.hash)
                else GitCli.commitDiff(sessionId, commit.hash, guestRoot)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                "(diff unavailable)"
            }
        }
        _state.update {
            if (it.diff?.title != title) it
            else it.copy(diff = GitDiffView(title, loading = false, content = content))
        }
    }
}

internal fun GitPanelViewModel.closeDiff() {
    _state.update { it.copy(diff = null) }
}
