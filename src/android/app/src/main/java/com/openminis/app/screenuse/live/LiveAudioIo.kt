package com.openminis.app.screenuse.live

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder

/**
 * [T-live-intervention-v2] Canlı oturum ses giriş/çıkışı.
 *
 * Giriş: 16 kHz, 16-bit, mono PCM (Gemini Live `audio/pcm;rate=16000`).
 * Çıkış: 24 kHz, 16-bit, mono PCM (Gemini Live `audio/pcm;rate=24000`).
 * İkisi de kendi iş parçacığında çalışır; [MicStream.stop] / [SpeakerStream.stop]
 * kaynağı serbest bırakır.
 */
class MicStream(
    private val sampleRate: Int = 16_000,
    private val onChunk: (ByteArray) -> Unit,
) {
    @Volatile private var running = false
    private var record: AudioRecord? = null
    private var thread: Thread? = null

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (running) return true
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) return false
        val bufSize = maxOf(minBuf * 2, 3200)
        val r = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufSize,
            )
        }.getOrNull() ?: return false
        if (r.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { r.release() }
            return false
        }
        record = r
        running = true
        thread = Thread({
            val chunk = ByteArray(3200) // ~100 ms @16k mono 16-bit
            runCatching { r.startRecording() }
            while (running) {
                val n = runCatching { r.read(chunk, 0, chunk.size) }.getOrDefault(-1)
                if (n > 0) {
                    onChunk(chunk.copyOf(n))
                } else if (n < 0) {
                    break
                }
            }
            runCatching { if (r.recordingState == AudioRecord.RECORDSTATE_RECORDING) r.stop() }
            runCatching { r.release() }
        }, "live-mic").apply { isDaemon = true; start() }
        return true
    }

    fun stop() {
        running = false
        runCatching { thread?.join(500) }
        thread = null
        record = null
    }
}

class SpeakerStream(private val sampleRate: Int = 24_000) {
    @Volatile private var track: AudioTrack? = null
    @Volatile private var started = false

    private fun ensure(): AudioTrack? {
        track?.let { return it }
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) return null
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val t = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(minBuf * 2, 9600))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return null
        track = t
        return t
    }

    fun write(pcm16: ByteArray) {
        val t = ensure() ?: return
        if (!started) {
            runCatching { t.play() }
            started = true
        }
        runCatching { t.write(pcm16, 0, pcm16.size) }
    }

    /** Kullanıcı araya girdiğinde çalan sesi kes (barge-in). */
    fun flush() {
        val t = track ?: return
        runCatching { t.pause() }
        runCatching { t.flush() }
        started = false
    }

    fun stop() {
        val t = track
        track = null
        started = false
        if (t != null) {
            runCatching { t.stop() }
            runCatching { t.release() }
        }
    }
}
