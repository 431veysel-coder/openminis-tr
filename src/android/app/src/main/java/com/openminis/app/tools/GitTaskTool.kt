package com.openminis.app.tools

import android.content.Context
import com.openminis.app.ciseat.GitTask
import com.openminis.app.ciseat.GitTaskDesk
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-git-task-desk] `git_task` araci — sohbet ajaninin git paneli modeline
 * gorev devretmesi. Gonderilen gorev kuyruga girer; git paneli modeli
 * (BuildSeatStore.modelEntryUuid) kendi coroutine'inde calistirir, hata
 * gorurse tekrar dener. Sohbetten bagimsizdir.
 */
object GitTaskTool {
    const val NAME = "git_task"

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Git panelindeki modele gorev devreder (takipli kuyruk). " +
            "action=submit (title, brief, files[], branch, max_attempts) -> gorevi kuyruga ekler ve git paneli modeli islemeye baslar; " +
            "action=list -> gorevler ve durumlari; action=status id=... -> tek gorev; " +
            "action=cancel id=... -> iptal; action=retry id=... -> bastan dener.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "Kisa durum basligi, or. 'Gorevi git paneline gonder'."),
            "action" to AgentToolParam("string", "submit, list, status, cancel veya retry. Varsayilan: list."),
            "id" to AgentToolParam("string", "Gorev kimligi (status/cancel/retry)."),
            "title" to AgentToolParam("string", "submit: kisa baslik."),
            "brief" to AgentToolParam("string", "submit: yapilacaklarin aciklamasi."),
            "files" to AgentToolParam("array", "submit: hazirlanan dosya yollari."),
            "branch" to AgentToolParam("string", "submit: hedef dal."),
            "max_attempts" to AgentToolParam("integer", "submit: en fazla deneme (1-5, varsayilan 3)."),
        ),
        required = listOf("tool_title"),
        propertyOrdering = listOf("tool_title", "action", "id", "title", "brief", "files", "branch", "max_attempts"),
    )

    fun execute(argsJson: String, sessionId: String? = null, context: Context? = null): ToolExecutionResult {
        val obj = runCatching { JSONObject(argsJson) }.getOrNull()
            ?: return ToolExecutionResult("Gecersiz JSON.", false, errorCode = ToolErrorCode.INVALID_ARGUMENTS)
        val toolTitle = obj.optString("tool_title", "Git gorevi")
        val ctx = context ?: return ToolExecutionResult(
            "Bu arac uygulama baglami gerektirir.", false,
            errorCode = ToolErrorCode.EXECUTION_FAILED, toolTitle = toolTitle,
        )
        GitTaskDesk.ensureLoaded(ctx)
        val action = obj.optString("action", "list").lowercase()
        return when (action) {
            "submit" -> {
                val files = obj.optJSONArray("files")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
                val t = GitTaskDesk.submit(
                    ctx = ctx,
                    title = obj.optString("title", ""),
                    brief = obj.optString("brief", ""),
                    files = files,
                    branch = obj.optString("branch", ""),
                    maxAttempts = obj.optInt("max_attempts", 3),
                )
                if (t == null) fail(
                    "submit reddedildi: title/brief bos ya da dosyalar hazir degil " +
                        "(once git_prep action=set status=READY).",
                    toolTitle,
                )
                else ToolExecutionResult(
                    "Gorev git paneline gonderildi: [${t.id}] ${t.title} (deneme hakki ${t.maxAttempts}). " +
                        "Git paneli modeli kendi basina calisacak; action=list ile takip et.",
                    true, toolTitle = toolTitle,
                )
            }
            "list" -> ToolExecutionResult(describe(GitTaskDesk.tasks.value), true, toolTitle = toolTitle)
            "status" -> {
                val id = obj.optString("id", "")
                val t = GitTaskDesk.tasks.value.firstOrNull { it.id == id } ?: return fail("Gorev bulunamadi: $id", toolTitle)
                ToolExecutionResult(describe(listOf(t)), true, toolTitle = toolTitle)
            }
            "cancel" -> if (GitTaskDesk.cancel(ctx, obj.optString("id", "")))
                ToolExecutionResult("Gorev iptal edildi.", true, toolTitle = toolTitle)
            else fail("Gorev bulunamadi.", toolTitle)
            "retry" -> if (GitTaskDesk.retry(ctx, obj.optString("id", "")))
                ToolExecutionResult("Gorev yeniden kuyruga alindi.", true, toolTitle = toolTitle)
            else fail("Gorev bulunamadi.", toolTitle)
            else -> fail("Bilinmeyen action: $action", toolTitle)
        }
    }

    private fun describe(list: List<GitTask>): String {
        if (list.isEmpty()) return "Git gorevi yok."
        return list.joinToString("\n") { t ->
            "[${t.id}] ${t.status} ${t.attempt}/${t.maxAttempts} · ${t.title}" +
                (t.lastError?.let { " · hata: ${it.take(80)}" } ?: "") +
                (if (t.result.isNotBlank()) " · sonuc: ${t.result.take(80)}" else "")
        }
    }

    private fun fail(msg: String, toolTitle: String) =
        ToolExecutionResult(msg, false, errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle)
}
