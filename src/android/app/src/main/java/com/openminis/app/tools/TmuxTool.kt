package com.openminis.app.tools

import android.content.Context
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.sandbox.TerminalLanes
import org.json.JSONObject

/**
 * [T-tmux-lanes] `tmux` aracı — tmux benzeri çoklu terminal ekranı/oturumu.
 *
 * Neden: `ExecutionCoordinator` aynı oturumda komutları sıraya sokar (tek
 * PersistentShell). "Aynı anda üç terminalde üç iş" için her lane kendi
 * oturum kimliğiyle (`subagent:<owner>:tmux-<id>`) çalışır; farklı lane'ler
 * **paralel**, aynı lane içindeki komutlar sırayla gider (tmux penceresi).
 *
 * Eylemler:
 *   create  [label]          → yeni lane
 *   list                     → lane'ler + son komut durumu
 *   run     id + command     → bekleyerek çalıştır (çıktı döner)
 *   send    id + command     → arka planda başlat (beklemeden)
 *   output  id              → son çalışmanın çıktısı/durumu
 *   interrupt id             → çalışan komutu kes
 *   rename  id + label       → etiket
 *   close   id               → lane'i kapat
 *   parallel lanes[] + command → birden çok lane'de aynı komutu aynı anda çalıştır
 */
object TmuxTool {
    const val NAME = "tmux"

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "tmux-like terminal lanes: run commands in parallel across named lanes " +
            "(each lane is its own shell/session; same lane stays serialized). " +
            "action=create [label] | list | run (id, command) | send (id, command, detached) | " +
            "output (id) | interrupt (id) | rename (id, label) | close (id) | " +
            "parallel (lanes[], command) — same command in several lanes at once. " +
            "Use this to fan out: build + tests + logs in three lanes, or call the same tool concurrently.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "Kısa durum başlığı, ör. 'Terminal lane'."),
            "action" to AgentToolParam("string", "create, list, run, send, output, interrupt, rename, close, parallel."),
            "id" to AgentToolParam("string", "Lane kimliği (ör. l01)."),
            "label" to AgentToolParam("string", "create/rename: lane etiketi."),
            "command" to AgentToolParam("string", "run/send/parallel: çalıştırılacak komut."),
            "lanes" to AgentToolParam("array", "parallel: lane kimlikleri dizisi."),
            "timeout" to AgentToolParam("integer", "run: saniye (varsayılan 600)."),
        ),
        required = listOf("tool_title"),
        propertyOrdering = listOf("tool_title", "action", "id", "label", "command", "lanes", "timeout"),
    )

    fun execute(argsJson: String, sessionId: String? = null, context: Context? = null): ToolExecutionResult {
        val obj = runCatching { JSONObject(argsJson) }.getOrNull()
            ?: return ToolExecutionResult("Geçersiz JSON.", false, errorCode = ToolErrorCode.INVALID_ARGUMENTS)
        val toolTitle = obj.optString("tool_title", "Terminal lane")
        val ctx = context ?: return ToolExecutionResult(
            "Bu araç uygulama bağlamı gerektirir.", false,
            errorCode = ToolErrorCode.EXECUTION_FAILED, toolTitle = toolTitle,
        )
        val owner = sessionId ?: return ToolExecutionResult(
            "Bu araç açık bir oturum gerektirir.", false,
            errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle,
        )
        TerminalLanes.attach(ctx) // [T-tmux-lanes-persist]
        val action = obj.optString("action", "list").lowercase()
        return when (action) {
            "create" -> {
                val lane = TerminalLanes.create(owner, obj.optString("label", ""))
                if (lane == null) ToolExecutionResult("En fazla 12 lane açılabilir.", false, toolTitle = toolTitle)
                else ToolExecutionResult("Lane açıldı: ${lane.id} · ${lane.label}", true, toolTitle = toolTitle)
            }
            "list" -> {
                val lanes = TerminalLanes.list(owner)
                if (lanes.isEmpty()) ToolExecutionResult(
                    "Lane yok. action=create ile aç.", true, toolTitle = toolTitle,
                ) else ToolExecutionResult(
                    lanes.joinToString("\n") { l ->
                        "• ${l.id} [${l.label}] " + (if (l.running) "RUNNING" else "idle") +
                            (l.lastExit?.let { " · son çıkış=$it" } ?: "") +
                            (l.runs.lastOrNull()?.command?.let { " · son: ${it.take(60)}" } ?: "")
                    }, true, toolTitle = toolTitle,
                )
            }
            "run", "send" -> {
                val id = obj.optString("id", "").trim()
                val cmd = obj.optString("command", "").trim()
                if (id.isEmpty() || cmd.isEmpty()) {
                    return ToolExecutionResult("run/send için id ve command gerekli.", false,
                        errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle)
                }
                if (TerminalLanes.list(owner).none { it.id == id }) TerminalLanes.create(owner, id)
                if (action == "send") {
                    val run = TerminalLanes.runDetached(ctx, owner, id, cmd)
                    ToolExecutionResult("Lane $id arka planda başlatıldı (run #${run.id}). action=output ile izle.", true, toolTitle = toolTitle)
                } else {
                    val timeoutMs = obj.optInt("timeout", 600).coerceIn(5, 1800) * 1000L
                    val run = kotlinx.coroutines.runBlocking {
                        TerminalLanes.run(ctx, owner, id, cmd, timeoutMs = timeoutMs, wait = true)
                    }
                    ToolExecutionResult(
                        "Lane $id çıkış=${run.exitCode ?: "?"}\n${run.outputTail.takeLast(4000)}",
                        true, toolTitle = toolTitle,
                    )
                }
            }
            "output" -> {
                val id = obj.optString("id", "").trim()
                val lane = TerminalLanes.list(owner).firstOrNull { it.id == id }
                if (lane == null) ToolExecutionResult("Lane yok: $id", false, toolTitle = toolTitle)
                else {
                    val last = lane.runs.lastOrNull { !it.running } ?: lane.runs.lastOrNull()
                    ToolExecutionResult(
                        if (last == null) "Lane $id boş." else
                            "Lane $id · ${if (last.running) "RUNNING" else "bitti"} · çıkış=${last.exitCode ?: "?"}\n${last.outputTail.takeLast(4000)}",
                        true, toolTitle = toolTitle,
                    )
                }
            }
            "interrupt" -> {
                TerminalLanes.interrupt(owner, obj.optString("id", "").trim())
                ToolExecutionResult("Lane ${obj.optString("id")} kesildi.", true, toolTitle = toolTitle)
            }
            "rename" -> {
                val ok = TerminalLanes.rename(owner, obj.optString("id", "").trim(), obj.optString("label", ""))
                ToolExecutionResult(if (ok) "Yeniden adlandırıldı." else "Lane bulunamadı.", ok, toolTitle = toolTitle)
            }
            "close" -> {
                val ok = TerminalLanes.close(owner, obj.optString("id", "").trim())
                ToolExecutionResult(if (ok) "Lane kapatıldı." else "Lane bulunamadı.", ok, toolTitle = toolTitle)
            }
            "parallel" -> {
                val arr = obj.optJSONArray("lanes")
                val cmd = obj.optString("command", "").trim()
                val ids = buildList {
                    if (arr != null) for (i in 0 until arr.length()) add(arr.optString(i))
                }
                if (ids.isEmpty() || cmd.isEmpty()) {
                    return ToolExecutionResult("parallel için lanes[] ve command gerekli.", false,
                        errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle)
                }
                for (id in ids) if (TerminalLanes.list(owner).none { it.id == id }) TerminalLanes.create(owner, id)
                // Her lane'de arka planda aynı komut; hepsi paralel koşar.
                ids.forEach { TerminalLanes.runDetached(ctx, owner, it, cmd) }
                ToolExecutionResult(
                    "Paralel başlatıldı: " + ids.joinToString(", ") + " — action=output id=<lane> ile izle.",
                    true, toolTitle = toolTitle,
                )
            }
            else -> ToolExecutionResult(
                "Bilinmeyen action: $action (create/list/run/send/output/interrupt/rename/close/parallel).",
                false, errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle,
            )
        }
    }
}
