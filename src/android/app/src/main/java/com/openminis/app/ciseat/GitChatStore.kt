package com.openminis.app.ciseat

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-git-chat-panel] Git paneli için AYRI sohbet penceresi deposu.
 *
 * Ana sohbetten bağımsızdır: kendi mesaj listesi, kendi modeli
 * ([BuildSeatStore.config].modelEntryUuid) vardır. Her oturum (sessionId)
 * için ayrı bir konuşma tutulur ve `files/gitchat/<sessionId>.json` olarak
 * kalıcıdır — uygulama yeniden açıldığında geçmiş kaybolmaz.
 */
object GitChatStore {

    data class Msg(
        val role: String,      // "user" | "assistant" | "tool"
        val text: String,
        val ts: Long = System.currentTimeMillis(),
    )

    private const val MAX_MSGS = 80
    private val _messages = MutableStateFlow<List<Msg>>(emptyList())
    val messages: StateFlow<List<Msg>> = _messages.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    @Volatile private var currentSession: String? = null

    private fun file(context: Context, sessionId: String) =
        java.io.File(context.applicationContext.filesDir, "gitchat/${sessionId.replace('/', '_')}.json")

    fun load(context: Context, sessionId: String) {
        if (currentSession == sessionId && _messages.value.isNotEmpty()) return
        currentSession = sessionId
        _messages.value = runCatching {
            val f = file(context, sessionId)
            if (!f.exists()) return@runCatching emptyList()
            val arr = JSONArray(f.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(Msg(o.optString("role"), o.optString("text"), o.optLong("ts")))
                }
            }
        }.getOrDefault(emptyList())
    }

    fun append(context: Context, sessionId: String, msg: Msg) {
        val next = (_messages.value + msg).takeLast(MAX_MSGS)
        _messages.value = next
        persist(context, sessionId, next)
    }

    fun appendAll(context: Context, sessionId: String, msgs: List<Msg>) {
        val next = (_messages.value + msgs).takeLast(MAX_MSGS)
        _messages.value = next
        persist(context, sessionId, next)
    }

    fun clear(context: Context, sessionId: String) {
        _messages.value = emptyList()
        runCatching { file(context, sessionId).delete() }
    }

    fun setBusy(v: Boolean) { _busy.value = v }

    fun currentSessionId(): String? = currentSession

    private fun persist(context: Context, sessionId: String, list: List<Msg>) {
        runCatching {
            val f = file(context, sessionId)
            f.parentFile?.mkdirs()
            val arr = JSONArray()
            list.forEach { m ->
                arr.put(JSONObject().put("role", m.role).put("text", m.text).put("ts", m.ts))
            }
            f.writeText(arr.toString())
        }
    }
}
