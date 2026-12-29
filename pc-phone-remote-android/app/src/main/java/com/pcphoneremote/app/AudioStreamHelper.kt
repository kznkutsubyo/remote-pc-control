package com.pcphoneremote.app

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Base64
import org.json.JSONObject
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Handles bidirectional low-latency PCM16LE audio streaming:
 * - PC -> Phone (`/api/audio/stream` streaming WAV -> `AudioTrack`)
 * - Phone Mic -> PC (`AudioRecord` 16kHz mono -> `audio.mic_chunk` / `audio.mic_stop`)
 */
class AudioStreamHelper {
    private val playRunning = AtomicBoolean(false)
    private val playConn = AtomicReference<HttpURLConnection?>(null)
    private val micRunning = AtomicBoolean(false)

    val isPlayingPcAudio: Boolean get() = playRunning.get()
    val isStreamingMic: Boolean get() = micRunning.get()

    fun startPcAudioPlayback(client: RemoteClient, onStateChange: (Boolean, String?) -> Unit) {
        if (!playRunning.compareAndSet(false, true)) return
        onStateChange(true, null)
        Thread({
            var track: AudioTrack? = null
            var conn: HttpURLConnection? = null
            try {
                val sr = 24000
                conn = client.openAuthenticatedGetStream("/api/audio/stream?rate=$sr&channels=1")
                playConn.set(conn)
                val minBuf = AudioTrack.getMinBufferSize(
                    sr,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(4096)
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sr)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                track.play()

                val input = BufferedInputStream(conn.inputStream, 16384)
                val header = ByteArray(44)
                var hRead = 0
                while (hRead < 44 && playRunning.get()) {
                    val n = input.read(header, hRead, 44 - hRead)
                    if (n <= 0) break
                    hRead += n
                }
                val buf = ByteArray(4096)
                while (playRunning.get()) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    val even = n - (n % 2)
                    if (even > 0) {
                        track.write(buf, 0, even)
                    }
                }
                if (playRunning.get()) {
                    playRunning.set(false)
                    onStateChange(false, null)
                }
            } catch (e: Exception) {
                val wasRunning = playRunning.getAndSet(false)
                if (wasRunning) {
                    onStateChange(false, e.message ?: "Audio stream error")
                }
            } finally {
                playConn.compareAndSet(conn, null)
                try { conn?.disconnect() } catch (_: Exception) {}
                try { track?.stop(); track?.release() } catch (_: Exception) {}
            }
        }, "pcpr-audio-play").apply {
            isDaemon = true
            start()
        }
    }

    fun stopPcAudioPlayback(onStateChange: (Boolean, String?) -> Unit = { _, _ -> }) {
        playRunning.set(false)
        val c = playConn.getAndSet(null)
        if (c != null) {
            Thread { try { c.disconnect() } catch (_: Exception) {} }.start()
        }
        onStateChange(false, null)
    }

    @SuppressLint("MissingPermission")
    fun startMicToPc(client: RemoteClient, onStateChange: (Boolean, String?) -> Unit) {
        if (!micRunning.compareAndSet(false, true)) return
        onStateChange(true, null)
        Thread({
            var recorder: AudioRecord? = null
            try {
                val sr = 16000
                val minBuf = AudioRecord.getMinBufferSize(
                    sr,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(3200)
                recorder = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sr,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    throw IllegalStateException("Microphone unavailable")
                }
                recorder.startRecording()
                val buf = ByteArray(3840) // ~120ms @ 16kHz mono s16le
                while (micRunning.get()) {
                    val n = recorder.read(buf, 0, buf.size)
                    if (n > 0) {
                        val even = n - (n % 2)
                        if (even > 0) {
                            val b64 = Base64.encodeToString(buf, 0, even, Base64.NO_WRAP)
                            client.call(
                                JSONObject()
                                    .put("action", "audio.mic_chunk")
                                    .put("rate", sr)
                                    .put("channels", 1)
                                    .put("pcm_b64", b64)
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                val wasRunning = micRunning.getAndSet(false)
                if (wasRunning) {
                    onStateChange(false, e.message ?: "Mic stream error")
                }
            } finally {
                try { recorder?.stop(); recorder?.release() } catch (_: Exception) {}
                try { client.call(JSONObject().put("action", "audio.mic_stop")) } catch (_: Exception) {}
            }
        }, "pcpr-audio-mic").apply {
            isDaemon = true
            start()
        }
    }

    fun stopMicToPc(onStateChange: (Boolean, String?) -> Unit = { _, _ -> }) {
        micRunning.set(false)
        onStateChange(false, null)
    }

    fun stopAll() {
        stopPcAudioPlayback()
        stopMicToPc()
    }
}
