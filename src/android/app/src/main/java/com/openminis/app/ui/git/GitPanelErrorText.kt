package com.openminis.app.ui.git

import android.content.Context
import com.openminis.app.R

/**
 * Turns raw git CLI stderr / JGit exception text into one of a small set of
 * user-actionable error kinds. The panel used to paint the raw message into
 * the notice bar — `fatal: could not read Username for 'https://github.com'`
 * or a stack-trace `TransportException: ...` — which tells a phone user
 * nothing about what to do next.
 *
 * Pure on purpose (no Android types) so the classifier is unit-tested
 * without a device; [userMessage] is the only Android-aware entry point.
 */
enum class GitErrorKind {
    AUTH,
    NETWORK,
    NON_FAST_FORWARD,
    NO_UPSTREAM,
    CONFLICT,
    NOTHING_TO_COMMIT,
    EMPTY_MESSAGE,
    DISK_FULL,
    PERMISSION,
    NOT_REPO,
    LOCKED,
}

object GitErrorText {
    /**
     * Ordered matchers: the first kind whose any-needle matches (lower-cased
     * raw text) wins. Order matters — "Authentication failed" must be AUTH
     * before NETWORK sees "failed", and "non-fast-forward" before CONFLICT
     * sees "rejected".
     */
    private val matchers: List<Pair<GitErrorKind, List<String>>> = listOf(
        GitErrorKind.DISK_FULL to listOf("no space left on device", "insufficient storage", "enospc"),
        GitErrorKind.LOCKED to listOf(
            "index.lock",
            "another git process seems to be running",
            "unable to create '",
            "file exists",
        ),
        GitErrorKind.NOT_REPO to listOf("not a git repository"),
        GitErrorKind.NO_UPSTREAM to listOf(
            "no upstream",
            "has no upstream branch",
            "no configured push destination",
            "no tracking information",
            "does not have any tracking",
            "not currently on a branch",
            "refusing to update checked out branch",
        ),
        GitErrorKind.AUTH to listOf(
            "authentication failed",
            "could not read username",
            "could not read password",
            "permission denied (publickey)",
            "invalid username or password",
            "not authorized",
            "authorization failed",
            "401",
            "403 forbidden",
        ),
        GitErrorKind.NON_FAST_FORWARD to listOf(
            "non-fast-forward",
            "non fast forward",
            "fetch first",
            "updates were rejected",
            "rejected because the remote contains work",
            "cannot fast-forward",
            "diverging branches",
        ),
        GitErrorKind.CONFLICT to listOf(
            "conflict",
            "would be overwritten",
            "your local changes",
            "uncommitted changes",
            "please commit your changes or stash them",
            "merge is not possible",
            "cannot merge",
            "cannot rebase",
        ),
        GitErrorKind.NETWORK to listOf(
            "could not resolve host",
            "network is unreachable",
            "connection timed out",
            "operation timed out",
            "failed to connect",
            "unable to access",
            "connection refused",
            "unknownhost",
            "timed out",
            "no internet",
        ),
        GitErrorKind.EMPTY_MESSAGE to listOf("empty commit message", "aborting commit due to empty"),
        GitErrorKind.NOTHING_TO_COMMIT to listOf(
            "nothing to commit",
            "no changes added to commit",
            "nothing added to commit",
            "no local changes to save",
        ),
        GitErrorKind.PERMISSION to listOf(
            "permission denied",
            "read-only file system",
            "operation not permitted",
            "eacces",
            "access is denied",
        ),
    )

    /** Classifies [raw]; null when nothing matches (caller shows cleaned text). */
    fun classify(raw: String?): GitErrorKind? {
        val text = raw?.lowercase()?.trim().orEmpty()
        if (text.isEmpty()) return null
        for ((kind, needles) in matchers) {
            if (needles.any { it in text }) return kind
        }
        return null
    }

    /** Android string resource for a classified kind (never null). */
    fun resFor(kind: GitErrorKind): Int = when (kind) {
        GitErrorKind.AUTH -> R.string.git_panel_err_auth
        GitErrorKind.NETWORK -> R.string.git_panel_err_network
        GitErrorKind.NON_FAST_FORWARD -> R.string.git_panel_err_non_fast_forward
        GitErrorKind.NO_UPSTREAM -> R.string.git_panel_err_no_upstream
        GitErrorKind.CONFLICT -> R.string.git_panel_err_conflict
        GitErrorKind.NOTHING_TO_COMMIT -> R.string.git_panel_err_nothing_to_commit
        GitErrorKind.EMPTY_MESSAGE -> R.string.git_panel_err_empty_message
        GitErrorKind.DISK_FULL -> R.string.git_panel_err_disk_full
        GitErrorKind.PERMISSION -> R.string.git_panel_err_permission
        GitErrorKind.NOT_REPO -> R.string.git_panel_err_not_repo
        GitErrorKind.LOCKED -> R.string.git_panel_err_locked
    }

    /**
     * Drops shell-wrapper noise and caps the text, so a raw fallback can
     * never flood the notice bar with watchdog lines.
     */
    fun clean(raw: String?): String? {
        val text = raw?.lines()
            ?.filterNot { RAW_NOISE.containsMatchIn(it) }
            ?.joinToString("\n")
            ?.trim()
            .orEmpty()
        if (text.isEmpty()) return null
        return if (text.length <= RAW_CAP) text else text.take(RAW_CAP) + "…"
    }

    /** Human-readable notice for [raw]: mapped message, or cleaned raw. */
    fun userMessage(raw: String?, context: Context?): String? {
        if (raw.isNullOrBlank()) return null
        val kind = classify(raw)
        if (kind != null && context != null) return context.getString(resFor(kind))
        return clean(raw)
    }

    private val RAW_NOISE = Regex(
        "(?i)\\bkilled\\b|/bin/bash: line \\d+|^\\(\\s*sleep|sleep \\d+; kill|^cfg\\t|^\\s*at [\\w.$]+\\([\\w.:]+\\)\\s*$",
    )
    private const val RAW_CAP = 240
}
