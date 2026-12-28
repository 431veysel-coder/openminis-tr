package com.openminis.app.miniapp.platform

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.os.Build
import android.provider.ContactsContract
import android.speech.tts.TextToSpeech
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * [T-miniapp-platform] Genişletilmiş cihaz araçları köprüsü.
 *
 * `device.call(op, ...)` buradan geçer; her iş gerçek sistem iznini de
 * kontrol eder (izin yoksa `SecurityException` yakalanır ve anlamlı hata
 * döner). Yeni işler: wifi, bluetooth, nfc, sound (beep), speak (TTS),
 * camera (bilgi + fener), contacts (ilk N kişi), calendar (yaklaşan etkinlikler).
 */
object MiniAppDeviceOps {

    fun call(context: Context, appId: String, op: String, args: JSONObject): JSONObject = when (op) {
        "wifi", "network" -> wifi(context)
        "bluetooth" -> bluetooth()
        "nfc" -> nfc(context)
        "sound" -> sound(args)
        "speak" -> speak(context, args)
        "camera" -> camera(context, args)
        "camera.torch" -> torch(context, args.optBoolean("on", true))
        "contacts" -> contacts(context, args.optInt("limit", 20).coerceIn(1, 100))
        "calendar" -> calendar(context, args.optInt("limit", 10).coerceIn(1, 50))
        "record.start" -> MiniAppMediaOps.recordStart(context, appId, args)
        "record.stop" -> MiniAppMediaOps.recordStop(context, appId)
        "audio.play" -> MiniAppMediaOps.audioPlay(context, appId, args)
        "audio.stop" -> MiniAppMediaOps.audioStop()
        "photos" -> MiniAppMediaOps.photos(context, args)
        else -> throw IllegalArgumentException("bilinmeyen cihaz işlemi: $op")
    }

    private fun wifi(context: Context): JSONObject {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = if (Build.VERSION.SDK_INT >= 23) cm?.getNetworkCapabilities(cm.activeNetwork) else null
        val connected = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val wifiOn = runCatching {
            @Suppress("DEPRECATION")
            (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.isWifiEnabled
        }.getOrNull()
        return JSONObject().put("connected", connected).put("wifi", wifi).put("wifiEnabled", wifiOn ?: false)
    }

    private fun bluetooth(): JSONObject {
        val adapter = runCatching { BluetoothAdapter.getDefaultAdapter() }.getOrNull()
        if (adapter == null) return JSONObject().put("supported", false).put("enabled", false)
        val enabled = runCatching { adapter.isEnabled }.getOrElse { false }
        return JSONObject().put("supported", true).put("enabled", enabled)
    }

    private fun nfc(context: Context): JSONObject {
        val adapter = runCatching { NfcAdapter.getDefaultAdapter(context) }.getOrNull()
        val enabled = runCatching { adapter?.isEnabled == true }.getOrElse { false }
        return JSONObject().put("supported", adapter != null).put("enabled", enabled)
    }

    private fun sound(args: JSONObject): JSONObject {
        val ms = args.optInt("ms", 200).coerceIn(20, 3000)
        val tone = args.optInt("tone", ToneGenerator.TONE_PROP_BEEP).coerceIn(1, 90)
        val gen = ToneGenerator(AudioManager.STREAM_MUSIC, args.optInt("volume", 80).coerceIn(1, 100))
        return try {
            gen.startTone(tone, ms)
            Thread.sleep(ms.toLong().coerceAtMost(50))
            JSONObject().put("played", true).put("ms", ms)
        } catch (e: Exception) {
            JSONObject().put("played", false).put("error", e.message ?: "ses çalınamadı")
        } finally {
            runCatching { gen.release() }
        }
    }

    @Volatile private var tts: TextToSpeech? = null

    private fun speak(context: Context, args: JSONObject): JSONObject {
        val text = args.optString("text").take(500)
        if (text.isBlank()) throw IllegalArgumentException("text gerekli")
        val app = context.applicationContext
        val engine = tts ?: TextToSpeech(app) { status ->
            // hazır olduğunda seslendirilecek metin yoksa sadece durum
            if (status != TextToSpeech.SUCCESS) MiniAppAudit.record(app, "device", "speak", "TTS başlatılamadı")
        }.also { tts = it }
        runCatching { engine.language = runCatching { Locale.forLanguageTag(args.optString("lang", "tr-TR")) }.getOrDefault(Locale.getDefault()) }
        val rate = args.optDouble("rate", 1.0).toFloat().coerceIn(0.5f, 2.0f)
        runCatching { engine.setSpeechRate(rate) }
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "miniapp")
        return JSONObject().put("speaking", true)
    }

    private fun camera(context: Context, args: JSONObject): JSONObject {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        val ids = runCatching { cm?.cameraIdList?.toList() ?: emptyList() }.getOrDefault(emptyList())
        val hasTorch = ids.any { id ->
            runCatching { cm?.getCameraCharacteristics(id)?.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }.getOrDefault(false)
        }
        return JSONObject().put("available", ids.isNotEmpty()).put("count", ids.size).put("hasFlash", hasTorch)
    }

    private fun torch(context: Context, on: Boolean): JSONObject {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: throw IllegalStateException("kamera servisi yok")
        val id = cm.cameraIdList.firstOrNull { cam ->
            runCatching { cm.getCameraCharacteristics(cam).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }.getOrDefault(false)
        } ?: throw IllegalStateException("flaş yok")
        cm.setTorchMode(id, on)
        return JSONObject().put("torch", on)
    }

    private fun contacts(context: Context, limit: Int): JSONObject {
        val out = JSONArray()
        val projection = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI, projection, null, null, null,
        )?.use { c ->
            var n = 0
            while (c.moveToNext() && n < limit) {
                out.put(JSONObject().put("name", c.getString(0) ?: "").put("phone", c.getString(1) ?: ""))
                n++
            }
        }
        return JSONObject().put("contacts", out).put("count", out.length())
    }

    private fun calendar(context: Context, limit: Int): JSONObject {
        val out = JSONArray()
        val projection = arrayOf(
            android.provider.CalendarContract.Events.TITLE,
            android.provider.CalendarContract.Events.DTSTART,
            android.provider.CalendarContract.Events.DTEND,
        )
        val now = System.currentTimeMillis()
        context.contentResolver.query(
            android.provider.CalendarContract.Events.CONTENT_URI, projection,
            "${android.provider.CalendarContract.Events.DTEND} >= ?", arrayOf(now.toString()),
            "${android.provider.CalendarContract.Events.DTSTART} ASC",
        )?.use { c ->
            var n = 0
            while (c.moveToNext() && n < limit) {
                out.put(JSONObject()
                    .put("title", c.getString(0) ?: "")
                    .put("start", c.getLong(1))
                    .put("end", c.getLong(2)))
                n++
            }
        }
        return JSONObject().put("events", out).put("count", out.length())
    }
}
