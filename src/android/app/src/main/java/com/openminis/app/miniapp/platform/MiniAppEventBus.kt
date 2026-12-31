package com.openminis.app.miniapp.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * [T-miniapp-platform] Olay veri yolu.
 *
 * Tek süreç içi pub/sub: her MiniApp kendi kuyruğundan (`events.poll`) olay
 * çeker. Sistem olayları (pil, ekran, saat, ağ) [install] ile kaydedilen bir
 * BroadcastReceiver'dan gelir; MiniApp'ler arası mesajlar [publish] ile
 * hedeflenir (`topic="bus"`, `to="appId"` veya yayın).
 *
 * Kuyruk tavanı [MAX_QUEUE] — yavaş tüketici belleği şişirmez.
 */
object MiniAppEventBus {
    private const val MAX_QUEUE = 100
    private const val SYSTEM_TOPIC = "system"

    /** appId → kuyruk (JSON olay nesneleri). */
    private val queues = ConcurrentHashMap<String, ConcurrentLinkedQueue<String>>()
    /** Dinlenen konular: appId → set (yoksa tümü). */
    private val topics = ConcurrentHashMap<String, MutableSet<String>>()
    /** [T-miniapp-v2-events] Tek seferlik dinlenen konular (ilk olayda düşer). */
    private val onceTopics = ConcurrentHashMap<String, MutableSet<String>>()

    @Volatile private var receiverInstalled = false

    fun subscribe(appId: String, topic: String) {
        topics.computeIfAbsent(appId) { ConcurrentHashMap.newKeySet() }.add(topic)
    }

    /** [T-miniapp-v2-events] `events.once`: ilk olay teslim edilince abonelik kalkar. */
    fun subscribeOnce(appId: String, topic: String) {
        subscribe(appId, topic)
        onceTopics.computeIfAbsent(appId) { ConcurrentHashMap.newKeySet() }.add(topic)
    }

    fun unsubscribe(appId: String, topic: String? = null) {
        if (topic == null) topics.remove(appId) else topics[appId]?.remove(topic)
    }

    fun subscriptions(appId: String): Set<String> = topics[appId]?.toSet() ?: emptySet()

    fun forget(appId: String) {
        queues.remove(appId)
        topics.remove(appId)
        onceTopics.remove(appId)
    }

    fun publish(context: Context, from: String, topic: String, payload: String, to: String? = null) {
        val ev = JSONObject()
            .put("seq", System.nanoTime())
            .put("topic", topic)
            .put("from", from)
            .put("payload", payload)
            .put("ts", System.currentTimeMillis())
        val raw = ev.toString()
        if (to != null) {
            if (to == "*" || to == from) return
            offer(to, raw)
        } else {
            // yayın: abone olan tüm uygulamalar (+ ajan kutusu)
            for (id in topics.keys) if (id != from) offer(id, raw)
        }
        if (topic.startsWith("agent.") || to == "agent") offer("agent", raw)
    }

    private fun offer(appId: String, raw: String) {
        val q = queues.computeIfAbsent(appId) { ConcurrentLinkedQueue() }
        q.offer(raw)
        while (q.size > MAX_QUEUE) q.poll()
    }

    /** Uygulamanın kuyruğundan olayları boşaltır (abone olunan konular). */
    fun poll(appId: String): List<JSONObject> {
        val q = queues[appId] ?: return emptyList()
        val subs = topics[appId]
        val out = ArrayList<JSONObject>()
        while (true) {
            val raw = q.poll() ?: break
            val o = runCatching { JSONObject(raw) }.getOrNull() ?: continue
            val topic = o.optString("topic")
            if (subs != null && subs.isNotEmpty() && topic !in subs && topic != SYSTEM_TOPIC) continue
            out += o
            // [T-miniapp-v2-events] Tek seferlik abonelik teslimden sonra düşer.
            val once = onceTopics[appId]
            if (once != null && topic in once) {
                once.remove(topic)
                topics[appId]?.remove(topic)
            }
            if (out.size >= 32) break
        }
        return out
    }

    /** Ajan kutusu: MiniApp'lerden ajana gelen mesajlar. */
    fun pollAgent(): List<JSONObject> {
        val q = queues["agent"] ?: return emptyList()
        val out = ArrayList<JSONObject>()
        while (true) {
            val raw = q.poll() ?: break
            val o = runCatching { JSONObject(raw) }.getOrNull() ?: continue
            out += o
        }
        return out
    }

    // ---- sistem olayları ----

    fun install(context: Context) {
        if (receiverInstalled) return
        receiverInstalled = true
        val app = context.applicationContext
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                val i = intent ?: return
                val payload = when (i.action) {
                    Intent.ACTION_BATTERY_CHANGED -> {
                        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                            status == BatteryManager.BATTERY_STATUS_FULL
                        JSONObject().put("level", level).put("scale", scale).put("charging", charging)
                    }
                    Intent.ACTION_SCREEN_ON -> JSONObject().put("screen", "on")
                    Intent.ACTION_SCREEN_OFF -> JSONObject().put("screen", "off")
                    Intent.ACTION_TIME_TICK -> JSONObject().put("tick", System.currentTimeMillis())
                    "android.net.conn.CONNECTIVITY_CHANGE" -> JSONObject().put("network", "changed")
                    else -> return
                }
                val topic = when (i.action) {
                    Intent.ACTION_BATTERY_CHANGED -> "system.battery"
                    Intent.ACTION_SCREEN_ON, Intent.ACTION_SCREEN_OFF -> "system.screen"
                    Intent.ACTION_TIME_TICK -> "system.time"
                    else -> "system.network"
                }
                val ev = JSONObject().put("topic", topic).put("from", "system")
                    .put("payload", payload.toString()).put("ts", System.currentTimeMillis()).toString()
                for (id in topics.keys) offer(id, ev)
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_TIME_TICK)
            addAction("android.net.conn.CONNECTIVITY_CHANGE")
        }
        runCatching { app.registerReceiver(r, filter) }
    }

    fun systemEventsFor(appId: String): JSONArray {
        val q = queues[appId] ?: return JSONArray()
        val a = JSONArray()
        q.forEach { a.put(it) }
        return a
    }

    internal fun resetForTest() {
        queues.clear(); topics.clear(); onceTopics.clear(); receiverInstalled = false
    }

    @Suppress("unused")
    private fun sdkNote() = Build.VERSION.SDK_INT
}
