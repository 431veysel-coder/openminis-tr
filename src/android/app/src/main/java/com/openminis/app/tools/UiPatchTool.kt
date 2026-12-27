package com.openminis.app.tools

import android.content.Context
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.uipatch.UiPatch
import com.openminis.app.uipatch.UiPatchStore
import org.json.JSONObject

/**
 * [T-runtime-ui-patch] `ui_patch` aracı — derlemesiz arayüz değişikliği.
 *
 * Kullanıcı "sohbet ekranında şu butonu istiyorum", "git panelinde başlık şöyle
 * olsun", "şuraya bir not koy" dediğinde ajan bu araçla yama yazar; ekran
 * StateFlow üzerinden kendiliğinden güncellenir — APK derlenmez.
 *
 * Eylemler:
 *  - `list`                                    : tüm yamalar + metin geçersiz kılmaları
 *  - `add`  (screen, kind?, label, action_type?, value?, body?, icon?, color?, order?)
 *  - `remove` (id) · `enable` / `disable` (id) · `clear` [screen]
 *  - `set_text` (key, text)                    : mevcut bir dizgeyi değiştir (ör. git_panel_changes)
 *  - `clear_text` [key]                        : geçersiz kılmayı kaldır
 *  - `texts`                                   : tanımlı geçersiz kılmalar
 */
object UiPatchTool {
    const val NAME = "ui_patch"

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Uygulama ekranına DERLEMESİZ bileşen ekler/değiştirir/siler; ekranda anında görünür (APK derlenmez). " +
            "kind=chip → düğme (simge+etiket+eylem), banner → metin şeridi, note → başlık+gövde kartı, section → bölüm başlığı. " +
            "screen: chat | git | settings | team | *. action_type: prompt (sohbete istem gönder) | route (uygulama içi rota) | url | copy | none. " +
            "Ayrıca mevcut bir yazıyı değiştirmek için action=set_text key=<dizge adı> text=<yeni yazı> (ör. key=git_panel_changes). " +
            "Eylemler: list · add · remove(id) · enable(id) · disable(id) · clear(screen) · set_text · clear_text · texts. " +
            "Kullanıcı bileşene uzun basarak kaldırabilir.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "Kısa durum başlığı, ör. 'Sohbete düğme ekle'."),
            "action" to AgentToolParam("string", "list, add, remove, enable, disable, clear, set_text, clear_text veya texts. Varsayılan: list."),
            "screen" to AgentToolParam("string", "chat, git, settings, team veya * (her ekran)."),
            "kind" to AgentToolParam("string", "chip (düğme, varsayılan), banner, note veya section."),
            "label" to AgentToolParam("string", "Ekranda görünecek yazı (en çok 120 karakter)."),
            "action_type" to AgentToolParam("string", "prompt, route, url, copy veya none."),
            "value" to AgentToolParam("string", "prompt ise istem metni; route ise rota; url ise adres; copy ise kopyalanacak metin."),
            "body" to AgentToolParam("string", "note/section için açıklama satırı."),
            "icon" to AgentToolParam("string", "Simge: spark|bolt|star|code|bug|play|flag|light|book|chat|check."),
            "color" to AgentToolParam("string", "default, accent, success, warn veya danger."),
            "order" to AgentToolParam("integer", "Sıralama (küçük önce, varsayılan 100)."),
            "id" to AgentToolParam("string", "remove/enable/disable için yama kimliği."),
            "key" to AgentToolParam("string", "set_text/clear_text: dizge kaynağı adı (ör. git_panel_changes)."),
            "text" to AgentToolParam("string", "set_text: yeni yazı."),
        ),
        required = listOf("tool_title"),
        propertyOrdering = listOf(
            "tool_title", "action", "screen", "kind", "label", "action_type", "value", "body",
            "icon", "color", "order", "id", "key", "text",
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
        UiPatchStore.refreshIfChanged(ctx)
        return when (action) {
            "list" -> ToolExecutionResult(describe(UiPatchStore.patches.value, UiPatchStore.texts.value), true, toolTitle = toolTitle)
            "add" -> {
                val screen = obj.optString("screen", "chat").lowercase()
                val kind = obj.optString("kind", "chip").let { if (it in UiPatch.KINDS) it else "chip" }
                val label = obj.optString("label", "").trim()
                val actionType = obj.optString("action_type", "prompt").lowercase()
                val value = obj.optString("value", "")
                if (label.isEmpty() || (actionType != "none" && value.isEmpty() && kind == "chip")) {
                    return ToolExecutionResult(
                        "add için label ve value gerekli (action_type=none ise value boş olabilir).", false,
                        errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle,
                    )
                }
                if (screen !in UiPatch.SCREENS) return fail("screen chat|git|settings|team|* olmalı.", toolTitle)
                if (actionType !in UiPatch.ACTIONS) return fail("action_type prompt|route|url|copy|none olmalı.", toolTitle)
                val patch = UiPatch(
                    id = obj.optString("id", "").trim(),
                    screen = screen,
                    kind = kind,
                    label = label.take(120),
                    icon = obj.optString("icon", "spark").let { if (it in UiPatch.ICONS) it else "spark" },
                    action = actionType,
                    value = value.take(4000),
                    body = obj.optString("body", "").take(400),
                    color = obj.optString("color", "default").let { if (it in UiPatch.COLORS) it else "default" },
                    order = obj.optInt("order", 100),
                )
                UiPatchStore.add(ctx, patch).fold(
                    onSuccess = {
                        ToolExecutionResult(
                            "Yama eklendi: [${it.id}] ${it.screen} · ${it.kind} · '${it.label}' (${it.action}). Ekranda anında görünür.",
                            true, toolTitle = toolTitle,
                        )
                    },
                    onFailure = { fail(it.message ?: "Yama eklenemedi.", toolTitle) },
                )
            }
            "remove" -> {
                val id = obj.optString("id", "")
                if (UiPatchStore.remove(ctx, id)) ToolExecutionResult("Yama silindi: $id", true, toolTitle = toolTitle)
                else fail("Yama bulunamadı: $id", toolTitle)
            }
            "enable" -> toggle(ctx, obj.optString("id", ""), true, toolTitle)
            "disable" -> toggle(ctx, obj.optString("id", ""), false, toolTitle)
            "clear" -> {
                UiPatchStore.clear(ctx, obj.optString("screen", "").ifBlank { null })
                ToolExecutionResult("Yamalar temizlendi.", true, toolTitle = toolTitle)
            }
            "set_text" -> {
                val key = obj.optString("key", "").trim()
                val text = obj.optString("text", "").trim()
                if (key.isEmpty() || text.isEmpty()) return fail("set_text için key ve text gerekli.", toolTitle)
                UiPatchStore.setText(ctx, key, text)
                ToolExecutionResult("Yazı değiştirildi: $key → '$text'", true, toolTitle = toolTitle)
            }
            "clear_text" -> {
                UiPatchStore.clearText(ctx, obj.optString("key", "").ifBlank { null })
                ToolExecutionResult("Metin geçersiz kılma kaldırıldı.", true, toolTitle = toolTitle)
            }
            "texts" -> {
                val t = UiPatchStore.texts.value
                ToolExecutionResult(
                    if (t.isEmpty()) "Metin geçersiz kılma yok."
                    else t.entries.joinToString("\n") { "${it.key} → ${it.value}" },
                    true, toolTitle = toolTitle,
                )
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

    private fun describe(list: List<UiPatch>, texts: Map<String, String>): String {
        val sb = StringBuilder()
        if (list.isEmpty()) sb.append("Kayıtlı arayüz yaması yok.")
        else sb.append(list.joinToString("\n") { p ->
            "[${p.id}] ${p.screen} · ${p.kind} · '${p.label}' · ${p.action} · ${p.color} · ${if (p.enabled) "açık" else "kapalı"}" +
                if (p.value.isNotBlank()) " · value='${p.value.take(60)}'" else ""
        })
        if (texts.isNotEmpty()) {
            sb.append("\nMetin geçersiz kılma: ")
            sb.append(texts.entries.joinToString(", ") { "${it.key}='${it.value.take(30)}'" })
        }
        return sb.toString()
    }
}
