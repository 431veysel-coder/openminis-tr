package com.openminis.app.miniapp.platform

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.provider.MediaStore
import com.openminis.app.miniapp.MiniAppStorage
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * [T-miniapp-platform] Medya köprüleri: ses kaydı, ses oynatma, galeri listesi.
 *
 * - `device.call("record.start", {name?})` → kayıt başlar (`RECORD_AUDIO` sistem
 *   izni gerekir; yoksa anlamlı hata). `record.stop` dosyayı uygulamanın
 *   `data/recordings/<ad>.m4a` yoluna yazar ve süre/boyut döner.
 * - `audio.play {path}` → uygulamanın kendi klasöründeki sesi çalar; `audio.stop`.
 * - `photos {limit?, albumQuery?}` → MediaStore'dan son fotoğrafların listesi
 *   (okuma izni `READ_MEDIA_IMAGES` / `READ_EXTERNAL_STORAGE`).
 */
object MiniAppMediaOps {

    private var recorder: MediaRecorder? = null
    private var recordFile: File? = null
    private var recordStartedAt = 0L
    private var player: MediaPlayer? = null

    @Synchronized
    fun recordStart(context: Context, appId: String, args: JSONObject): JSONObject {
        if (recorder != null) throw IllegalStateException("zaten kayıt sürüyor")
        if (Build.VERSION.SDK_INT >= 23 &&
            context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) throw SecurityException("RECORD_AUDIO izni yok — sistem izni gerekli")
        val name = sanitizeName(args.optString("name", "rec-" + System.currentTimeMillis()))
        val dir = File(MiniAppStorage.dataDir(context, appId), "recordings").apply { mkdirs() }
        val f = File(dir, "$name.m4a")
        val rec = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
        rec.setAudioSource(MediaRecorder.AudioSource.MIC)
        rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        rec.setAudioEncodingBitRate(64_000)
        rec.setAudioSamplingRate(44_100)
        rec.setOutputFile(f.absolutePath)
        rec.prepare()
        rec.start()
        recorder = rec
        recordFile = f
        recordStartedAt = System.currentTimeMillis()
        MiniAppAudit.record(context, appId, "device.record", "kayıt başladı")
        return JSONObject().put("recording", true).put("path", "data/recordings/$name.m4a")
    }

    @Synchronized
    fun recordStop(context: Context, appId: String): JSONObject {
        val rec = recorder ?: throw IllegalStateException("kayıt yok")
        val f = recordFile
        val ms = System.currentTimeMillis() - recordStartedAt
        recorder = null
        recordFile = null
        runCatching { rec.stop() }
        runCatching { rec.release() }
        val size = f?.length() ?: 0L
        MiniAppAudit.record(context, appId, "device.record", "kayıt durdu (${ms}ms, ${size}B)")
        return JSONObject()
            .put("stopped", true)
            .put("path", f?.let { "data/recordings/" + it.name } ?: "")
            .put("ms", ms)
            .put("bytes", size)
    }

    @Synchronized
    fun audioPlay(context: Context, appId: String, args: JSONObject): JSONObject {
        val rel = args.optString("path").trim()
        if (rel.isEmpty() || rel.contains("..") || rel.startsWith("/")) throw IllegalArgumentException("path geçersiz")
        val f = File(MiniAppStorage.ensure(context, appId), rel)
        if (!f.isFile) throw IllegalArgumentException("ses dosyası yok: $rel")
        runCatching { player?.stop() }
        runCatching { player?.release() }
        val mp = MediaPlayer()
        mp.setDataSource(f.absolutePath)
        mp.prepare()
        mp.start()
        player = mp
        MiniAppAudit.record(context, appId, "device.audio", "çalınıyor: $rel")
        return JSONObject().put("playing", true).put("path", rel).put("durationMs", mp.duration)
    }

    @Synchronized
    fun audioStop(): JSONObject {
        val mp = player
        player = null
        if (mp != null) {
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
        return JSONObject().put("stopped", mp != null)
    }

    fun photos(context: Context, args: JSONObject): JSONObject {
        val limit = args.optInt("limit", 20).coerceIn(1, 100)
        val out = JSONArray()
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
        )
        val query = if (args.optString("after").isNotBlank())
            "${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?" else null
        val selectionArgs = if (query != null) arrayOf("%" + args.optString("after") + "%") else null
        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection, query, selectionArgs,
            "${MediaStore.Images.Media.DATE_ADDED} DESC",
        )?.use { c ->
            var n = 0
            while (c.moveToNext() && n < limit) {
                out.put(JSONObject()
                    .put("id", c.getLong(0))
                    .put("name", c.getString(1) ?: "")
                    .put("addedAt", c.getLong(2) * 1000L)
                    .put("width", c.getInt(3))
                    .put("height", c.getInt(4)))
                n++
            }
        }
        return JSONObject().put("photos", out).put("count", out.length())
    }

    private fun sanitizeName(raw: String): String =
        raw.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(48).ifBlank { "rec" }

    internal fun resetForTest() {
        runCatching { recorder?.release() }
        recorder = null; recordFile = null
        runCatching { player?.release() }
        player = null
    }
}
