package com.openminis.app.tools

import android.content.Context
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.fleet.AgentFleetStore
import com.openminis.app.fleet.FleetRunner
import com.openminis.app.fleet.GuardianConfig
import com.openminis.app.fleet.RetryPolicy
import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-agent-fleet] `fleet` aracı — Ekip Çalışma Alanı'nın sohbet yüzü.
 *
 * Ajanlar ve görev kuyruğu [AgentFleetStore] içinde (filesDir/minis-global/fleet)
 * kalıcıdır; bu araç yalnızca onları yönetir ve `run` ile [FleetRunner] üzerinden
 * sohbetten bağımsız bir headless oturumda çalıştırır. Görev durumu sohbetten
 * bağımsız yaşar: sohbet kapanırsa görev kuyrukta kalır, `resume`/`tick` ile
 * kaldığı yerden devam eder.
 */
object FleetTool {
    const val NAME = "fleet"

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Manage the Team Workspace (Ekip Çalışma Alanı): chat-independent agents with " +
            "their own model assignment, persistent task queue and guardian retries. " +
            "Actions: list (agents+tasks), add_agent, remove_agent, enqueue (assign a task), " +
            "run (execute the next queued task in a separate headless session), status (one agent), " +
            "list_tasks (all/filtered), resume (continue a failed/paused task), cancel, " +
            "set_model (assign a model entry to an agent), events (recent notifications), tick (guardian pass). " +
            "Tasks survive chat restarts and keep retrying on failure until the guardian gives up.",
        parameters = mapOf(
            "tool_title" to AgentToolParam(
                "string",
                "A concise 5-10 word summary shown to the user (e.g. 'Assign review task to Agent-2'). Use the same language as the user.",
            ),
            "action" to AgentToolParam(
                "string",
                "One of: list, add_agent, remove_agent, enqueue, run, status, list_tasks, resume, cancel, set_model, events, tick.",
                enumValues = listOf(
                    "list", "add_agent", "remove_agent", "enqueue", "run", "status",
                    "list_tasks", "resume", "cancel", "set_model", "events", "tick",
                ),
            ),
            "agent_id" to AgentToolParam("string", "Agent id (or a unique id prefix). Required for enqueue/run/status/set_model/remove_agent."),
            "agent_name" to AgentToolParam("string", "For add_agent: human name (e.g. 'Araştırmacı')."),
            "model_entry_id" to AgentToolParam("string", "For add_agent/set_model: the model entry id to assign."),
            "role" to AgentToolParam("string", "For add_agent: optional role label (e.g. 'reviewer')."),
            "prompt" to AgentToolParam("string", "For enqueue: the task prompt for the agent."),
            "task_id" to AgentToolParam("string", "Task id (or a unique id prefix) for resume/cancel."),
            "wait" to AgentToolParam("boolean", "For run: wait for the agent loop to finish (default true)."),
            "max_retries" to AgentToolParam("integer", "For add_agent: guardian retry limit (default 3)."),
            "backoff_ms" to AgentToolParam("integer", "For add_agent: retry backoff base in ms (default 5000)."),
            "auto_resume" to AgentToolParam("boolean", "For add_agent: auto retry on failure (default true)."),
            "max_runtime_minutes" to AgentToolParam("integer", "For add_agent: stale cutoff in minutes (default 60)."),
            "limit" to AgentToolParam("integer", "For events: number of events (default 20)."),
            "task_status" to AgentToolParam("string", "For list_tasks: optional filter (queued/running/done/failed/cancelled/waiting_input)."),
            "goal" to AgentToolParam("string", "delegate: lidere bolunecek hedef."),
        ),
        required = listOf("tool_title", "action"),
        propertyOrdering = listOf(
            "tool_title", "action", "agent_id", "agent_name", "model_entry_id", "role",
            "prompt", "task_id", "wait", "max_retries", "backoff_ms", "auto_resume",
            "max_runtime_minutes", "limit", "task_status", "goal",
        ),
    )

    suspend fun execute(argsJson: String, sessionId: String, context: Context): ToolExecutionResult {
        val args = try {
            JSONObject(argsJson)
        } catch (_: Exception) {
            return ToolExecutionResult("Error: invalid JSON arguments", false, ToolErrorCode.INVALID_ARGUMENTS)
        }
        val action = args.optString("action").trim().lowercase()
        val store = FleetRunner.store(context)
        val now = System.currentTimeMillis()
        return try {
            when (action) {
                "list" -> list(store)
                "add_agent" -> addAgent(store, args, now)
                "remove_agent" -> removeAgent(store, args, now)
                "enqueue" -> enqueue(context, store, args, sessionId, now)
                "run" -> run(context, store, args)
                "status" -> status(store, args)
                "list_tasks" -> listTasks(store, args)
                "resume" -> resume(store, args, now)
                "cancel" -> cancel(store, args, now)
                "set_model" -> setModel(store, args, now)
                "events" -> events(store, args)
                "tick" -> tick(context, store, now)
                "delegate" -> delegate(context, args, sessionId)
                else -> ToolExecutionResult(
                    "Error: action must be one of list, add_agent, remove_agent, enqueue, run, delegate, status, list_tasks, resume, cancel, set_model, events, tick",
                    false, ToolErrorCode.INVALID_ARGUMENTS,
                )
            }
        } catch (t: Throwable) {
            ToolExecutionResult("Error: ${t.message ?: "fleet failed"}", false, ToolErrorCode.EXECUTION_FAILED)
        }
    }

    // ---------------------------------------------------------------- aksiyonlar

    /**
     * [T-fleet-leader-delegation] Hedefi lider modeline boler, uye gorevlerini
     * kuyruga ekler ve HEMEN doner — sohbet kilitlenmez.
     */
    private fun delegate(context: Context, args: JSONObject, sessionId: String?): ToolExecutionResult {
        val goal = args.optString("goal").ifBlank { args.optString("prompt") }.trim()
        if (goal.isEmpty()) {
            return ToolExecutionResult("Error: delegate requires goal", false, ToolErrorCode.INVALID_ARGUMENTS)
        }
        val started = com.openminis.app.fleet.FleetDelegationService.delegateAsync(context, goal, sessionId)
        return ToolExecutionResult(
            if (started)
                "Delegasyon arka planda basladi; sohbet serbest. Lider plani uyelere bolup kuyruga ekleyince " +
                    "fleet action=list_tasks ile gorebilirsin."
            else "Error: delegasyon baslatilamadi",
            started, toolTitle = args.optString("tool_title", "Ekip delegasyonu"),
        )
    }

    private fun list(store: AgentFleetStore): ToolExecutionResult {
        val st = store.load()
        val agents = JSONArray()
        for (a in st.agents) {
            agents.put(
                JSONObject()
                    .put("id", a.id)
                    .put("name", a.name)
                    .put("status", a.status.name.lowercase())
                    .put("model_entry_id", a.modelEntryId ?: "")
                    .put("role", a.role ?: "")
                    .put("current_task_id", a.currentTaskId ?: "")
                    .put("last_error", a.lastError ?: "")
                    .put("guardian", JSONObject()
                        .put("max_retries", a.guardian.retry.maxRetries)
                        .put("backoff_ms", a.guardian.retry.backoffMs)
                        .put("auto_resume", a.guardian.autoResume)
                        .put("max_runtime_minutes", a.guardian.maxRuntimeMinutes)),
            )
        }
        val tasks = JSONArray()
        for (t in st.tasks.takeLast(50)) tasks.put(taskRow(t))
        val out = JSONObject()
            .put("agents", agents)
            .put("tasks", tasks)
            .put("agent_count", st.agents.size)
            .put("queued", st.tasks.count { it.status == com.openminis.app.fleet.TaskStatus.QUEUED })
            .put("running", st.tasks.count { it.status == com.openminis.app.fleet.TaskStatus.RUNNING })
        return ok(out.toString(2))
    }

    private fun addAgent(store: AgentFleetStore, args: JSONObject, now: Long): ToolExecutionResult {
        val name = args.optString("agent_name").trim().ifEmpty {
            return err("agent_name is required", ToolErrorCode.INVALID_ARGUMENTS)
        }
        val guardian = GuardianConfig(
            retry = RetryPolicy(
                maxRetries = args.optInt("max_retries", 3).coerceAtLeast(0),
                backoffMs = args.optLong("backoff_ms", 5_000L).coerceAtLeast(0),
            ),
            autoResume = args.optBoolean("auto_resume", true),
            maxRuntimeMinutes = args.optInt("max_runtime_minutes", 60).coerceAtLeast(1),
        )
        val a = store.addAgent(
            name = name,
            modelEntryId = args.optString("model_entry_id").takeIf { it.isNotBlank() },
            role = args.optString("role").takeIf { it.isNotBlank() },
            guardian = guardian,
            nowMs = now,
        )
        return ok(JSONObject()
            .put("id", a.id)
            .put("name", a.name)
            .put("model_entry_id", a.modelEntryId ?: "")
            .put("status", a.status.name.lowercase())
            .toString(2))
    }

    private fun removeAgent(store: AgentFleetStore, args: JSONObject, now: Long): ToolExecutionResult {
        val id = resolveAgentId(store, args.optString("agent_id"))
            ?: return err("agent not found: ${args.optString("agent_id")}", ToolErrorCode.NOT_FOUND)
        store.removeAgent(id, now)
        return ok("Removed agent $id and its active tasks.")
    }

    private fun enqueue(context: Context, store: AgentFleetStore, args: JSONObject, sessionId: String, now: Long): ToolExecutionResult {
        val id = resolveAgentId(store, args.optString("agent_id"))
            ?: return err("agent not found: ${args.optString("agent_id")}", ToolErrorCode.NOT_FOUND)
        val prompt = args.optString("prompt").trim()
        if (prompt.isEmpty()) return err("prompt is required", ToolErrorCode.INVALID_ARGUMENTS)
        val task = store.enqueue(id, prompt, originSessionId = sessionId, nowMs = now)
            ?: return err("could not enqueue task", ToolErrorCode.EXECUTION_FAILED)
        // [T-fleet-auto-driver] Kuyruga giren gorev kendiliginden kosar; sohbet kilitlenmez.
        runCatching { com.openminis.app.fleet.FleetAutoDriver.kick(context) }
        return ok(JSONObject()
            .put("task_id", task.id)
            .put("agent_id", task.agentId)
            .put("status", task.status.name.lowercase())
            .put("message", "Task queued; the fleet driver starts it in its own session (no chat lock). " +
                "Use action=status or action=list_tasks to follow it.")
            .toString(2))
    }

    private suspend fun run(context: Context, store: AgentFleetStore, args: JSONObject): ToolExecutionResult {
        val id = resolveAgentId(store, args.optString("agent_id"))
            ?: return err("agent not found: ${args.optString("agent_id")}", ToolErrorCode.NOT_FOUND)
        val wait = args.optBoolean("wait", false)
        val before = store.load().tasks.count { it.agentId == id && it.status == com.openminis.app.fleet.TaskStatus.QUEUED }
        if (before == 0) return ok("No queued task for agent $id.")
        val task = FleetRunner.dispatchNext(context, id, waitForCompletion = wait)
            ?: return err("no runnable task for agent $id", ToolErrorCode.NOT_FOUND)
        val after = store.load().tasks.firstOrNull { it.id == task.id }
        return ok(JSONObject()
            .put("task_id", task.id)
            .put("agent_id", task.agentId)
            .put("status", after?.status?.name?.lowercase() ?: task.status.name.lowercase())
            .put("attempts", after?.attempts ?: task.attempts)
            .put("result", after?.resultSummary ?: "")
            .put("error", after?.lastError ?: "")
            .toString(2))
    }

    private fun status(store: AgentFleetStore, args: JSONObject): ToolExecutionResult {
        val id = resolveAgentId(store, args.optString("agent_id"))
            ?: return err("agent not found: ${args.optString("agent_id")}", ToolErrorCode.NOT_FOUND)
        val st = store.load()
        val a = st.agents.firstOrNull { it.id == id }
            ?: return err("agent not found: $id", ToolErrorCode.NOT_FOUND)
        val tasks = JSONArray()
        for (t in st.tasks.filter { it.agentId == id }.takeLast(20)) tasks.put(taskRow(t))
        return ok(JSONObject()
            .put("id", a.id)
            .put("name", a.name)
            .put("status", a.status.name.lowercase())
            .put("model_entry_id", a.modelEntryId ?: "")
            .put("current_task_id", a.currentTaskId ?: "")
            .put("last_error", a.lastError ?: "")
            .put("tasks", tasks)
            .toString(2))
    }

    private fun listTasks(store: AgentFleetStore, args: JSONObject): ToolExecutionResult {
        val filter = args.optString("task_status").trim().lowercase()
        val agentFilter = args.optString("agent_id").trim()
        val agentId = if (agentFilter.isEmpty()) null else resolveAgentId(store, agentFilter)
        val rows = JSONArray()
        for (t in store.load().tasks) {
            if (agentId != null && t.agentId != agentId) continue
            if (filter.isNotEmpty() && t.status.name.lowercase() != filter) continue
            rows.put(taskRow(t))
        }
        return ok(rows.toString(2))
    }

    private fun resume(store: AgentFleetStore, args: JSONObject, now: Long): ToolExecutionResult {
        val taskId = resolveTaskId(store, args.optString("task_id"))
            ?: return err("task not found: ${args.optString("task_id")}", ToolErrorCode.NOT_FOUND)
        val resumed = store.resume(taskId, now)
            ?: return err("task $taskId is not resumable", ToolErrorCode.EXECUTION_FAILED)
        return ok(JSONObject()
            .put("task_id", resumed.id)
            .put("status", resumed.status.name.lowercase())
            .put("attempts", resumed.attempts)
            .put("message", "Task requeued. Use action=run with its agent_id to execute.")
            .toString(2))
    }

    private fun cancel(store: AgentFleetStore, args: JSONObject, now: Long): ToolExecutionResult {
        val taskId = resolveTaskId(store, args.optString("task_id"))
            ?: return err("task not found: ${args.optString("task_id")}", ToolErrorCode.NOT_FOUND)
        store.cancel(taskId, now)
        return ok("Cancelled task $taskId.")
    }

    private fun setModel(store: AgentFleetStore, args: JSONObject, now: Long): ToolExecutionResult {
        val id = resolveAgentId(store, args.optString("agent_id"))
            ?: return err("agent not found: ${args.optString("agent_id")}", ToolErrorCode.NOT_FOUND)
        val updated = store.setModel(id, args.optString("model_entry_id").takeIf { it.isNotBlank() }, now)
            ?: return err("agent not found: $id", ToolErrorCode.NOT_FOUND)
        return ok(JSONObject()
            .put("id", updated.id)
            .put("name", updated.name)
            .put("model_entry_id", updated.modelEntryId ?: "")
            .toString(2))
    }

    private fun events(store: AgentFleetStore, args: JSONObject): ToolExecutionResult {
        val limit = args.optInt("limit", 20).coerceIn(1, 100)
        val arr = JSONArray()
        for (e in store.events(limit)) {
            arr.put(JSONObject()
                .put("at_ms", e.atMs)
                .put("kind", e.kind)
                .put("agent_id", e.agentId)
                .put("task_id", e.taskId ?: "")
                .put("message", e.message))
        }
        return ok(arr.toString(2))
    }

    private fun tick(context: Context, store: AgentFleetStore, now: Long): ToolExecutionResult {
        val events = FleetRunner.tickOnce(context, now)
        val arr = JSONArray()
        for (e in events) {
            arr.put(JSONObject()
                .put("kind", e.kind)
                .put("agent_id", e.agentId)
                .put("task_id", e.taskId ?: "")
                .put("message", e.message))
        }
        return ok(JSONObject().put("stale_handled", events.size).put("events", arr).toString(2))
    }

    // ---------------------------------------------------------------- yardımcılar

    private fun taskRow(t: com.openminis.app.fleet.FleetTask): JSONObject = JSONObject()
        .put("id", t.id)
        .put("agent_id", t.agentId)
        .put("status", t.status.name.lowercase())
        .put("prompt", t.prompt.take(200))
        .put("attempts", t.attempts)
        .put("origin_session_id", t.originSessionId ?: "")
        .put("next_retry_at_ms", t.nextRetryAtMs ?: 0L)
        .put("last_error", t.lastError ?: "")
        .put("result_summary", t.resultSummary ?: "")
        .put("created_at_ms", t.createdAtMs)

    /** Tam id ya da benzersiz başlangıç eşleşmesi. */
    private fun resolveAgentId(store: AgentFleetStore, raw: String): String? {
        val q = raw.trim()
        if (q.isEmpty()) return null
        val agents = store.load().agents
        agents.firstOrNull { it.id == q }?.let { return it.id }
        val matches = agents.filter { it.id.startsWith(q) || it.name.equals(q, ignoreCase = true) }
        return if (matches.size == 1) matches.single().id else null
    }

    private fun resolveTaskId(store: AgentFleetStore, raw: String): String? {
        val q = raw.trim()
        if (q.isEmpty()) return null
        val tasks = store.load().tasks
        tasks.firstOrNull { it.id == q }?.let { return it.id }
        val matches = tasks.filter { it.id.startsWith(q) }
        return if (matches.size == 1) matches.single().id else null
    }

    private fun ok(output: String): ToolExecutionResult =
        ToolExecutionResult(output, true, toolTitle = "Ekip Çalışma Alanı")

    private fun err(message: String, code: ToolErrorCode): ToolExecutionResult =
        ToolExecutionResult("Error: $message", false, code, toolTitle = "Ekip Çalışma Alanı")
}
