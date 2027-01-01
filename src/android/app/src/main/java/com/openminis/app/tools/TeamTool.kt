package com.openminis.app.tools

import android.content.Context
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.service.SubAgentActivityTracker
import com.openminis.app.service.TeamHandoffStore
import com.openminis.app.service.TeamRosterStore
import com.openminis.app.service.TeamWorkspaceStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-ekip-00-guvenlik] `team` aracı — oturumun ekip çalışma alanını okur ve
 * (kullanıcı onayıyla) yönetir.
 *
 * - **Oturum kapsamlı:** `session` parametresi YOK; aktif oturum sunucu
 *   tarafından enjekte edilir. Başka oturumun üyeleri görünmez.
 * - Okuma (otomatik): status, members, tasks, activity, playbook, roles,
 *   triage, handoffs, stats.
 * - Yazma (ASK): assign, dispatch, stop, handoff_create, role_add.
 * - Rol tavanı: `TeamPolicy.canDispatch` — kendi rolünden geniş araçlı rol
 *   başlatılamaz; ayrıcalıklı araçlar kullanıcı onayı ister.
 */
object TeamTool {
    const val NAME = "team"

    val READ_ACTIONS: Set<String> = setOf(
        "status", "members", "tasks", "activity", "playbook", "roles", "triage", "handoffs", "stats",
    )
    val WRITE_ACTIONS: Set<String> = setOf(
        "assign", "dispatch", "stop", "handoff_create", "role_add",
    )

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Ekip çalışma alanı: oturumun alt ajanlarını, görev panosunu ve rolleri görür/yönetir. " +
            "action=status | members | tasks | activity (limit?) | playbook (task) | roles (query?) | " +
            "triage (task) | handoffs | stats | assign (role, task) | dispatch (team, task) | " +
            "stop (id veya all=true) | handoff_create (to?) | role_add (name, prompt, tools). " +
            "Okuma otomatik; yazma kullanıcı onayı ister. Oturum kapsamlıdır (session parametresi yoktur).",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "Kısa durum başlığı."),
            "action" to AgentToolParam("string", "status, members, tasks, activity, playbook, roles, triage, handoffs, stats, assign, dispatch, stop, handoff_create, role_add."),
            "task" to AgentToolParam("string", "playbook/triage/dispatch/assign: görev metni."),
            "query" to AgentToolParam("string", "roles: rol arama metni."),
            "limit" to AgentToolParam("integer", "activity: son kaç olay (1-50, varsayılan 20)."),
            "id" to AgentToolParam("string", "stop: üye kimliği."),
            "all" to AgentToolParam("boolean", "stop: tüm üyeleri durdur."),
            "role" to AgentToolParam("string", "assign/role_add: rol adı."),
            "team" to AgentToolParam("string", "dispatch: ekip adı (CollabRoles.TEAMS) veya rol listesi (virgülle)."),
            "to" to AgentToolParam("string", "handoff_create: hedef oturum (boşsa 'yeni oturum')."),
            "name" to AgentToolParam("string", "role_add: yeni rol adı."),
            "prompt" to AgentToolParam("string", "role_add: rol istemi."),
            "tools" to AgentToolParam("string", "role_add: virgülle araç adları (bilinen adlarla sınırlı)."),
        ),
        required = listOf("tool_title"),
        propertyOrdering = listOf("tool_title", "action", "task", "query", "limit", "id", "all", "role", "team", "to", "name", "prompt", "tools"),
    )

    fun execute(argsJson: String, sessionId: String? = null, context: Context? = null): ToolExecutionResult {
        val obj = runCatching { JSONObject(argsJson) }.getOrNull()
            ?: return ToolExecutionResult("Geçersiz JSON.", false, errorCode = ToolErrorCode.INVALID_ARGUMENTS)
        val title = obj.optString("tool_title", "Ekip")
        val ctx = context ?: return ToolExecutionResult(
            "Bu araç uygulama bağlamı gerektirir.", false,
            errorCode = ToolErrorCode.EXECUTION_FAILED, toolTitle = title,
        )
        val sid = sessionId?.takeIf { it.isNotBlank() }
            ?: return ToolExecutionResult("Oturum bağlamı yok.", false, toolTitle = title)
        val action = obj.optString("action", "status").lowercase()
        return try {
            when (action) {
                "status" -> status(ctx, sid, title)
                "members" -> members(ctx, sid, title)
                "tasks" -> tasks(ctx, sid, title)
                "activity" -> activity(ctx, sid, obj.optInt("limit", 20), title)
                "playbook" -> playbook(obj.optString("task"), title)
                "roles" -> roles(ctx, obj.optString("query"), title)
                "triage" -> triage(obj.optString("task"), title)
                "handoffs" -> handoffs(ctx, sid, title)
                "stats" -> stats(ctx, sid, title)
                "assign" -> assign(ctx, sid, obj, title)
                "dispatch" -> dispatch(ctx, sid, obj, title)
                "stop" -> stop(ctx, sid, obj, title)
                "handoff_create" -> handoffCreate(ctx, sid, obj, title)
                "role_add" -> roleAdd(ctx, obj, title)
                else -> ToolExecutionResult(
                    "Bilinmeyen eylem: $action (bilinen: ${(READ_ACTIONS + WRITE_ACTIONS).joinToString(", ")})",
                    false, errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = title,
                )
            }
        } catch (e: Exception) {
            ToolExecutionResult("Ekip hatası: ${e.message}", false, toolTitle = title)
        }
    }

    // ---- okuma ----

    private fun roster(ctx: Context, sid: String): List<TeamRosterStore.Entry> {
        runCatching { TeamRosterStore.ensureLoaded(sid) }
        return TeamRosterStore.entries(sid)
    }

    private fun live(ctx: Context, sid: String): List<SubAgentActivityTracker.Member> =
        SubAgentActivityTracker.membersFor(sid)

    private fun status(ctx: Context, sid: String, title: String): ToolExecutionResult {
        // [T-ekip-01-depo] Tek depo: canlı + kâhya + pano + handoff ([TeamWorkspaceStore]).
        val snap = TeamWorkspaceStore.snapshot(ctx, sid)
        return ToolExecutionResult(snap.toJson().toString(2), true, toolTitle = title)
    }

    private fun members(ctx: Context, sid: String, title: String): ToolExecutionResult {
        val arr = JSONArray()
        roster(ctx, sid).sortedBy { it.startedAt }.take(60).forEach { e ->
            arr.put(
                JSONObject().put("id", e.id).put("title", e.title).put("role", e.role ?: JSONObject.NULL)
                    .put("model", e.model ?: JSONObject.NULL).put("status", e.status)
                    .put("durationMs", e.durationMs).put("steps", e.steps.size)
                    // [T-ekip-01-depo] transcriptPreview boşsa transcript'ten türet.
                    .put("preview", TeamWorkspaceStore.previewOf(e)),
            )
        }
        return ToolExecutionResult(JSONObject().put("count", arr.length()).put("members", arr).toString(2), true, toolTitle = title)
    }

    private fun tasks(ctx: Context, sid: String, title: String): ToolExecutionResult {
        val arr = JSONArray()
        AgentPlanStore.list(sid, ctx).take(50).forEach { p ->
            arr.put(JSONObject().put("id", p.id).put("title", p.title).put("status", p.status).put("description", p.description.take(200)))
        }
        return ToolExecutionResult(JSONObject().put("count", arr.length()).put("tasks", arr).toString(2), true, toolTitle = title)
    }

    private fun activity(ctx: Context, sid: String, limit: Int, title: String): ToolExecutionResult {
        val arr = JSONArray()
        roster(ctx, sid).sortedByDescending { it.startedAt }.take(limit.coerceIn(1, 50)).forEach { e ->
            arr.put(
                JSONObject().put("at", e.startedAt).put("id", e.id).put("title", e.title)
                    .put("status", e.status).put("lastStep", e.lastStep.take(120)),
            )
        }
        return ToolExecutionResult(arr.toString(2), true, toolTitle = title)
    }

    private fun playbook(task: String, title: String): ToolExecutionResult {
        if (task.isBlank()) return ToolExecutionResult("task gerekli.", false, toolTitle = title)
        val r = SupervisorTriage.route(task)
        val out = JSONObject()
            .put("playbook", r.playbookId).put("title", r.title)
            .put("team", r.team).put("difficulty", r.difficulty).put("tier", r.tier)
            .put("roles", JSONArray(r.roles))
            .put("hint", r.hint())
        return ToolExecutionResult(out.toString(2), true, toolTitle = title)
    }

    private fun roles(ctx: Context, query: String, title: String): ToolExecutionResult {
        val q = query.trim().lowercase()
        val all = CollabRoles.allWithCustom(ctx)
        val matched = if (q.isEmpty()) all else all.filter {
            it.name.lowercase().contains(q) || it.description.lowercase().contains(q)
        }
        val arr = JSONArray()
        matched.take(40).forEach { r ->
            arr.put(JSONObject().put("name", r.name).put("description", r.description.take(120))
                .put("builtin", r.builtin).put("tools", JSONArray(r.tools.toList())))
        }
        return ToolExecutionResult(JSONObject().put("count", matched.size).put("roles", arr).toString(2), true, toolTitle = title)
    }

    private fun triage(task: String, title: String): ToolExecutionResult {
        if (task.isBlank()) return ToolExecutionResult("task gerekli.", false, toolTitle = title)
        val r = SupervisorTriage.route(task)
        val out = JSONObject()
            .put("playbook", r.playbookId)
            .put("roles", JSONArray(r.roles))
            .put("tier", r.tier)
        return ToolExecutionResult(out.toString(2), true, toolTitle = title)
    }

    private fun handoffs(ctx: Context, sid: String, title: String): ToolExecutionResult {
        val arr = JSONArray()
        // [T-ekip-01-depo] Yeni + eski (teamwork/handoffs) yolu birleşik.
        TeamWorkspaceStore.handoffs(ctx, sid).forEach { h ->
            arr.put(JSONObject().put("id", h.id).put("to", h.to ?: JSONObject.NULL)
                .put("task", h.task).put("summary", h.summary.take(300)).put("createdAt", h.createdAt))
        }
        return ToolExecutionResult(arr.toString(2), true, toolTitle = title)
    }

    private fun stats(ctx: Context, sid: String, title: String): ToolExecutionResult {
        val r = roster(ctx, sid)
        val totalMs = r.sumOf { it.durationMs }
        val steps = r.sumOf { it.steps.size }
        return ToolExecutionResult(
            JSONObject().put("members", r.size).put("totalDurationMs", totalMs)
                .put("totalSteps", steps).put("failed", r.count { it.status == "failed" }).toString(2),
            true, toolTitle = title,
        )
    }

    // ---- yazma (ASK) ----

    private fun assign(ctx: Context, sid: String, obj: JSONObject, title: String): ToolExecutionResult {
        val task = obj.optString("task").trim()
        if (task.isEmpty()) return ToolExecutionResult("task gerekli.", false, toolTitle = title)
        val role = obj.optString("role").trim()
        val desc = if (role.isEmpty()) task else "[$role] $task"
        val p = AgentPlanStore.add(sid, ctx, task.take(120), desc)
        return ToolExecutionResult("Görev panoya eklendi: ${p.id} — ${p.title}", true, toolTitle = title)
    }

    private fun dispatch(ctx: Context, sid: String, obj: JSONObject, title: String): ToolExecutionResult {
        val task = obj.optString("task").trim()
        if (task.isEmpty()) return ToolExecutionResult("task gerekli.", false, toolTitle = title)
        val teamName = obj.optString("team").trim()
        val rut = SupervisorTriage.route(task)
        val roles = if (teamName.isEmpty()) {
            rut.roles.mapNotNull { n -> TeamPolicy.findRole(n, CollabRoles.loadCustom(ctx)) }
        } else {
            val team = CollabRoles.TEAMS.firstOrNull { it.roomName.equals(teamName, true) }
            team?.roles ?: teamName.split(',').mapNotNull { n -> TeamPolicy.findRole(n, CollabRoles.loadCustom(ctx)) }
        }
        if (roles.isEmpty()) return ToolExecutionResult("Ekip/rol bulunamadı: $teamName", false, toolTitle = title)
        val blocked = roles.filterNot { TeamPolicy.canDispatch(null, it, userApproved = false) }
        if (blocked.isNotEmpty()) {
            return ToolExecutionResult(
                "Rol tavanı: ${blocked.joinToString(", ") { it.name }} başlatılamaz (kullanıcı onayı gereken araç içeriyor).",
                false, toolTitle = title,
            )
        }
        val arr = JSONArray()
        roles.forEach { r ->
            arr.put(JSONObject().put("role", r.name).put("tools", JSONArray(r.tools.toList())))
        }
        val p = AgentPlanStore.add(sid, ctx, "Ekip: ${roles.joinToString(", ") { it.name }}".take(120), task.take(500))
        return ToolExecutionResult(
            JSONObject().put("dispatched", roles.size).put("roles", arr).put("taskId", p.id)
                .put("note", "Ekip planı panoya eklendi; roller alt ajan olarak başlatılmalı.").toString(2),
            true, toolTitle = title,
        )
    }

    private fun stop(ctx: Context, sid: String, obj: JSONObject, title: String): ToolExecutionResult {
        if (obj.optBoolean("all", false)) {
            val live = live(ctx, sid)
            val stopped = live.count { runCatching { SubAgentActivityTracker.stop(it.id) }.getOrDefault(false) }
            TeamRosterStore.entries(sid).filter { it.status == "running" }.forEach { e ->
                runCatching { TeamRosterStore.end(e.id, "stopped") }
            }
            return ToolExecutionResult("Durduruldu: $stopped canlı üye", true, toolTitle = title)
        }
        val id = obj.optString("id").trim()
        if (id.isEmpty()) return ToolExecutionResult("id (veya all=true) gerekli.", false, toolTitle = title)
        val ok = runCatching { SubAgentActivityTracker.stop(id) }.getOrDefault(false)
        if (ok) runCatching { TeamRosterStore.end(id, "stopped") }
        return ToolExecutionResult(if (ok) "Üye durduruldu: $id" else "Üye bulunamadı/durdurulamadı: $id", ok, toolTitle = title)
    }

    private fun handoffCreate(ctx: Context, sid: String, obj: JSONObject, title: String): ToolExecutionResult {
        val r = roster(ctx, sid)
        val to = obj.optString("to").trim().ifEmpty { null }
        val h = TeamHandoffStore.create(ctx, sid, to, r)
        return ToolExecutionResult(
            "Handoff oluşturuldu: ${h.id} (${r.size} üye özetlendi)", true, toolTitle = title,
        )
    }

    private fun roleAdd(ctx: Context, obj: JSONObject, title: String): ToolExecutionResult {
        val name = obj.optString("name").trim()
        if (name.isEmpty()) return ToolExecutionResult("name gerekli.", false, toolTitle = title)
        if (TeamPolicy.findRole(name, CollabRoles.loadCustom(ctx)) != null) {
            return ToolExecutionResult("Rol adı zaten kullanımda: $name", false, toolTitle = title)
        }
        val tools = obj.optString("tools").split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }
        val (accepted, rejected) = TeamPolicy.whitelistCustom(tools)
        if (rejected.isNotEmpty()) {
            return ToolExecutionResult("Bilinmeyen araç adları reddedildi: ${rejected.joinToString(", ")}", false, toolTitle = title)
        }
        val role = CollabRoles.Role(
            name = name, description = obj.optString("prompt").take(120),
            prompt = obj.optString("prompt"), tools = accepted, builtin = false,
        )
        CollabRoles.saveCustom(ctx, CollabRoles.loadCustom(ctx) + role)
        return ToolExecutionResult("Özel rol eklendi: $name (${accepted.size} araç)", true, toolTitle = title)
    }
}
