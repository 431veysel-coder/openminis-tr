package com.openminis.app.tools

import android.content.Context
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.uipatch.UiPatch
import com.openminis.app.uipatch.UiPatchStore
import org.json.JSONObject

/**
 * [T-runtime-ui-patch] `ui_patch` aracı — derlemesiz arayüz yaması.
 *
 * Kullanıcı "sohbet ekranında şu butonu istiyorum" / "git paneline şu kısayolu
 * ekle" dediğinde ajan bu araçla yama yazar; ekran StateFlow üzerinden
 * kendiliğinden güncellenir. APK yeniden derlenmez.
 *
 * Eylemler:
 *  - `list`                       : tüm yamaları listeler
 *  - `add`  (screen,label,action,value[,icon,kind,order]) : yama ekler
 *  - `remove` (id)                : siler
 *  - `enable` / `disable` (id)    : açar/kapatır
 *  - `clear`  [screen]            : tümünü ya da bir ekranın yamalarını siler
 */
object UiPatchTool {
    const val NAME = "ui_patch"

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Uygulama ekranına DERLEMESİZ düğme/şerit ekler, siler, açar/kapatır. " +
            "Kullanıcı 'sohbet ekranında şu butonu istiyorum' veya 'git paneline şunu ekle' derse bu aracı çağır; " +
            "yama anında ekranda görünür (uygulama yeniden derlenmez). " +
            "action=add: screen (chat|git|*), label (düğme yazısı, ≤40), action_type (prompt: sohbete istem gönder | route: uygulama içi rota | url: tarayıcı), value (istem metni/rota/URL), " +
            "icon (spark|bolt|star|code|bug|play|flag|light|book|chat|check), kind (chip|banner), order (küçük önce). " +
            "action=list / remove(id) / enable(id) / disable(id) / clear(screen).",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "Kısa durum başlığı, ör. 'Sohbete düğme ekle'."),
            "action" to AgentToolParam("string", "list, add, remove, enable, disable veya clear. Varsayılan: list."),
            "screen" to AgentToolParam("string", "chat, git veya * (her ekran)."),
            "label" to AgentToolParam("string", "Ekranda görünecek yazı (add, en çok 40 karakter)."),
            "action_type" to AgentToolParam("string", "prompt, route veya url."),
            "value" to AgentToolParam("string", "prompt ise gönderilecek istem; route ise rota; url ise adres."),
            "icon" to AgentToolParam("string", "Simge anahtarı: spark|bolt|star|code|bug|play|flag|light|book|chat|check."),
            "kind" to AgentToolParam("string", "chip (düğme, varsayılan) veya banner (metin şeridi)."),
            "order" to AgentToolParam("integer", "Sıralama (küçük önce, varsayılan 100)."),
            "id" to AgentToolParam("string", "remove/enable/disable için yama kimliği."),
        ),
        required = listOf("tool_title"),
        propertyOrdering = listOf(
            "tool_title", "action", "screen", "label", "action_type", "value", "icon", "kind", "order", "id",
        ),
    )

    fun execute(argsJson: String, sessionId: String? = null, context: Context? = null): ToolExecutionResult {
        val obj = runCatching { JSONObject(argsJson) }.getOrNull()
            ?: return ToolExecutionResult("Geçersiz JSON.", false, errorCode = ToolErrorCode.INVALID_ARGUMENTS)
        val toolTitle = obj.optString("tool_title", "Arayüz yaması")
        val ctx = context ?: return ToolExecutionResult(
            "Bu araç uygulama bağlamı gerektirir.", false,
            errorCode = ToolErrorCode.EXECUTION_FAILED, toolTitle = toolTitle,
        )
        val action = obj.optString("action", "list").lowercase()
        UiPatchStore.ensureLoaded(ctx)
        return when (action) {
            "list" -> ToolExecutionResult(describe(UiPatchStore.patches.value), true, toolTitle = toolTitle)
            "add" -> {
                val screen = obj.optString("screen", "chat").lowercase()
                val label = obj.optString("label", "").trim()
                val actionType = obj.optString("action_type", "prompt").lowercase()
                val value = obj.optString("value", "")
                if (label.isEmpty() || value.isEmpty()) {
                    return ToolExecutionResult(
                        "add için label ve value gerekli.", false,
                        errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle,
                    )
                }
                if (screen !in UiPatch.SCREENS) return fail("screen chat|git|* olmalı.", toolTitle)
                if (actionType !in UiPatch.ACTIONS) return fail("action_type prompt|route|url olmalı.", toolTitle)
                val icon = obj.optString("icon", "spark").let { if (it in UiPatch.ICONS) it else "spark" }
                val kind = obj.optString("kind", "chip").let { if (it in UiPatch.KINDS) it else "chip" }
                val patch = UiPatch(
                    id = "",
                    screen = screen,
                    kind = kind,
                    label = label.take(40),
                    icon = icon,
                    action = actionType,
                    value = value.take(4000),
                    order = obj.optInt("order", 100),
                )
                val res = UiPatchStore.add(ctx, patch)
                res.fold(
                    onSuccess = {
                        ToolExecutionResult(
                            "Yama eklendi: [${it.id}] ${it.screen} · '${it.label}' (${it.action}). Ekranda anında görünür.",
                            true, toolTitle = toolTitle,
                        )
                    },
                    onFailure = { fail(it.message ?: "Yama eklenemedi.", toolTitle) },
                )
            }
            "remove" -> {
                val id = obj.optString("id", "")
                if (UiPatchStore.remove(ctx, id)) {
                    ToolExecutionResult("Yama silindi: $id", true, toolTitle = toolTitle)
                } else fail("Yama bulunamadı: $id", toolTitle)
            }
            "enable" -> toggle(ctx, obj.optString("id", ""), true, toolTitle)
            "disable" -> toggle(ctx, obj.optString("id", ""), false, toolTitle)
            "clear" -> {
                UiPatchStore.clear(ctx, obj.optString("screen", "").ifBlank { null })
                ToolExecutionResult("Yamalar temizlendi.", true, toolTitle = toolTitle)
            }
            else -> fail("Bilinmeyen action: $action", toolTitle)
        }
    }

    private fun toggle(ctx: Context, id: String, on: Boolean, toolTitle: String): ToolExecutionResult =
        if (UiPatchStore.setEnabled(ctx, id, on)) {
            ToolExecutionResult("Yama ${if (on) "açıldı" else "kapatıldı"}: $id", true, toolTitle = toolTitle)
        } else fail("Yama bulunamadı: $id", toolTitle)

    private fun fail(msg: String, toolTitle: String) =
        ToolExecutionResult(msg, false, errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle)

    private fun describe(list: List<UiPatch>): String {
        if (list.isEmpty()) return "Kayıtlı arayüz yaması yok."
        return list.joinToString("\n") { p ->
            "[${p.id}] ${p.screen} · ${p.kind} · '${p.label}' · ${p.action} · ${if (p.enabled) "açık" else "kapalı"} · " +
                "value='${p.value.take(60)}'"
        }
    }
}
