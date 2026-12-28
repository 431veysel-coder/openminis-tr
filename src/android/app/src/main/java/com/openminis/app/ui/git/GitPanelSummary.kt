package com.openminis.app.ui.git

import org.json.JSONArray
import org.json.JSONObject

/**
 * Exportable snapshot of what the panel is showing: repo identity, sync
 * state, grouped changes and the loaded commit window — as one JSON text.
 * The user copies it to the clipboard (or an agent can hand it to another
 * tool) instead of describing the panel state in prose.
 *
 * Pure function over [GitPanelState] so it is unit-tested off-device.
 */
object GitPanelSummary {
    const val MAX_COMMITS = 50

    fun build(state: GitPanelState): String {
        val repo = state.repo
        val status = state.status
        val groups = partitionChanges(status?.entries.orEmpty())

        val root = JSONObject()
        root.put("generatedAtEpoch", System.currentTimeMillis() / 1000L)
        root.put(
            "repo",
            JSONObject().apply {
                put("isRepo", repo?.isRepo == true)
                val repoName = repoName(repo?.root)
                put("name", if (repoName.isEmpty()) JSONObject.NULL else repoName)
                put("path", repo?.root?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
                put("relativeRoot", repo?.relativeRoot?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
                put("branch", repo?.branch?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
                put("detached", repo?.detached == true)
                put("upstream", status?.upstream ?: JSONObject.NULL)
                put("ahead", status?.ahead ?: 0)
                put("behind", status?.behind ?: 0)
                put("shallow", repo?.shallow == true)
                put("remote", state.remote ?: JSONObject.NULL)
                put("error", repo?.error ?: JSONObject.NULL)
            },
        )
        val totals = changesTotals(status, state.stagedNumstat, state.unstagedNumstat)
        root.put(
            "changes",
            JSONObject().apply {
                put("staged", filesJson(groups.staged, state.stagedNumstat))
                put("changes", filesJson(groups.changes, state.unstagedNumstat))
                put("untracked", filesJson(groups.untracked, emptyMap()))
                put(
                    "stashes",
                    JSONArray().apply {
                        state.stashes.forEach { s ->
                            put(JSONObject().apply { put("index", s.index); put("subject", s.subject) })
                        }
                    },
                )
                put(
                    "totals",
                    JSONObject().apply {
                        put("files", totals.files)
                        put("added", totals.added)
                        put("deleted", totals.deleted)
                    },
                )
            },
        )
        state.lastCommit?.let { c ->
            root.put(
                "lastCommit",
                JSONObject().apply {
                    put("hash", c.hash)
                    put("shortHash", c.shortHash)
                    put("subject", c.subject)
                    put("author", c.author)
                    put("epochSeconds", c.epochSeconds)
                },
            )
        }
        root.put(
            "branches",
            JSONArray().apply {
                state.branches.forEach { b ->
                    put(
                        JSONObject().apply {
                            put("name", b.name)
                            put("current", b.isCurrent)
                            put("remote", b.isRemote)
                        },
                    )
                }
            },
        )
        root.put(
            "commits",
            JSONArray().apply {
                state.log.take(MAX_COMMITS).forEach { c ->
                    put(
                        JSONObject().apply {
                            put("hash", c.hash)
                            put("shortHash", c.shortHash)
                            put("subject", c.subject)
                            put("author", c.author)
                            put("epochSeconds", c.epochSeconds)
                            put("parents", JSONArray(c.parents))
                            put("refs", JSONArray(c.refs))
                        },
                    )
                }
            },
        )
        root.put("commitWindowTruncated", state.log.size > MAX_COMMITS)
        return root.toString(2)
    }

    private fun repoName(root: String?): String =
        root?.trimEnd('/')?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: ""

    private fun filesJson(
        entries: List<com.openminis.app.git.GitCli.GitFileEntry>,
        stats: Map<String, com.openminis.app.git.GitCli.NumStat>,
    ): JSONArray = JSONArray().apply {
        entries.forEach { e ->
            val stat = stats[e.path]
            put(
                JSONObject().apply {
                    put("path", e.path)
                    put("code", e.code.toString())
                    put("staged", e.staged)
                    put("untracked", e.untracked)
                    if (e.origPath != e.path) put("renameFrom", e.origPath)
                    put("added", stat?.added ?: 0)
                    put("deleted", stat?.deleted ?: 0)
                    put("binary", stat?.binary == true)
                },
            )
        }
    }
}
