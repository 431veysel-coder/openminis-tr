package com.openminis.app.tools

import android.content.Context
import com.openminis.app.canvas.CanvasAgentEdit
import com.openminis.app.canvas.CanvasAgentQueue
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.sandbox.ExecutionCoordinator
import com.openminis.app.sandbox.SessionWorkspace
import org.json.JSONObject

/**
 * [T-canvas-deepening] Ajan → tuval geri besleme döngüsünün ajan tarafı.
 *
 * Kullanıcı tuvalde bir dikdörtgen çizip "buraya buton koy" dediğinde istem
 * çizimlerin yüzde koordinatlarını ve kimliklerini taşır. Ajan yalnızca HTML
 * düzenlemekle kalmaz; bu araçla tuvalin çizim katmanına da dokunabilir:
 *
 * - `note`: bölgeye/öğeye ajan notu ekler (AGENT katmanı)
 * - `highlight`: öğeyi veya bölgeyi vurgular
 * - `update_region`: bölgedeki öğeyi günceller ya da ajana not ekler
 * - `delete`: öğeyi/bölgedeki öğeleri siler
 *
 * Araç yalnızca kuyruğa yazar ([CanvasAgentQueue]); açık tuval bunu tüketip
 * [com.openminis.app.ui.canvas.CanvasController.applyAgentEdit] üzerinden
 * uygular. Böylece ajanın yaptığı her değişiklik kullanıcının geri alma
 * yığınına girer.
 */
object CanvasEditTool {
    const val NAME = "canvas_edit"

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Edit the live canvas layer (not only HTML): add a note, highlight an item or region, " +
            "update a region, or delete canvas items. Coordinates are 0..1 relative to the visible canvas. " +
            "Every edit is undoable by the user.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "A concise 5-10 word summary shown to the user."),
            "action" to AgentToolParam("string", "note | highlight | update_region | delete"),
            "x" to AgentToolParam("number", "Left edge (0..1) of the target region."),
            "y" to AgentToolParam("number", "Top edge (0..1) of the target region."),
            "w" to AgentToolParam("number", "Width (0..1) of the target region."),
            "h" to AgentToolParam("number", "Height (0..1) of the target region."),
            "text" to AgentToolParam("string", "Note or updated text (for note / update_region)."),
            "target_id" to AgentToolParam("string", "Annotation id from the live canvas annotations (#id=...)."),
            "color" to AgentToolParam("number", "Optional ARGB color for the added item."),
        ),
        required = listOf("tool_title", "action"),
        propertyOrdering = listOf("tool_title", "action", "x", "y", "w", "h", "text", "target_id", "color"),
    )

    fun execute(argsJson: String, sessionId: String? = null, context: Context? = null): ToolExecutionResult {
        val obj = try { JSONObject(argsJson) } catch (_: Exception) { null }
        val toolTitle = obj?.optString("tool_title")?.ifBlank { NAME } ?: NAME
        if (obj == null || context == null || sessionId.isNullOrBlank()) {
            return ToolExecutionResult(
                "canvas_edit failed: missing arguments or session context",
                false, errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle,
            )
        }
        fun optFloat(key: String): Float? =
            if (obj.has(key) && !obj.isNull(key)) obj.optDouble(key).takeIf { !it.isNaN() }?.toFloat() else null

        val edit = CanvasAgentEdit(
            action = obj.optString("action"),
            x = optFloat("x"),
            y = optFloat("y"),
            w = optFloat("w"),
            h = optFloat("h"),
            text = obj.optString("text"),
            targetId = obj.optString("target_id").ifBlank { null },
            color = optFloat("color")?.let { (it.toDouble().toLong() and 0xFFFFFFFFL) },
        )
        val sanitized = CanvasAgentEdit.sanitize(edit)
            ?: return ToolExecutionResult(
                "canvas_edit failed: invalid action or missing coordinates/text. Valid actions: " +
                    CanvasAgentEdit.SUPPORTED_ACTIONS.joinToString(", "),
                false, errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle,
            )
        return try {
            val owner = ExecutionCoordinator.ownerSessionId(sessionId)
            val workspaceDir = SessionWorkspace.hostDir(context.filesDir, owner, "workspace")
            val file = CanvasAgentQueue.enqueue(workspaceDir, sanitized)
                ?: return ToolExecutionResult(
                    "canvas_edit failed: could not queue the edit",
                    false, errorCode = ToolErrorCode.EXECUTION_FAILED, toolTitle = toolTitle,
                )
            ToolExecutionResult(
                "Queued canvas edit (${sanitized.action}) for the live canvas; it will appear as an undoable step " +
                    "on the canvas layer. queue_file=${file.name}",
                true, toolTitle = toolTitle,
            )
        } catch (e: Exception) {
            ToolExecutionResult(
                "canvas_edit failed: ${e.message}",
                false, errorCode = ToolErrorCode.EXECUTION_FAILED, toolTitle = toolTitle,
            )
        }
    }
}
