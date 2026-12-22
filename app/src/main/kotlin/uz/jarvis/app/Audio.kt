package uz.jarvis.app

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import uz.jarvis.core.Pcm
import java.io.ByteArrayOutputStream
import kotlin.concurrent.thread

/** Mikrofon faqat [start] va [stop] orasida ishlaydi. Yozuv faylga tushmaydi. */
class Recorder {
    @Volatile private var running = false
    @Volatile private var cancelled = false

    /** Ruxsat borligini chaqiruvchi tekshiradi. [done] yozish oqimida chaqiriladi; null: yozib bo'lmadi. */
    @SuppressLint("MissingPermission")
    fun start(done: (ByteArray?) -> Unit) {
        running = true
        thread(name = "mikrofon") {
            val out = ByteArrayOutputStream()
            var rec: AudioRecord? = null
            val ok = try {
                val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val r = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE),
                )
                rec = r
                if (r.state != AudioRecord.STATE_INITIALIZED) false else {
                    r.startRecording()
                    val b = ByteArray(3200)
                    var good = true
                    while (running && out.size() < MAX_BYTES) {
                        val n = r.read(b, 0, b.size)
                        if (n < 0) {
                            good = false
                            break
                        }
                        out.write(b, 0, n)
                    }
                    good
                }
            } catch (e: RuntimeException) {
                false
            } finally {
                running = false
                runCatching { rec?.stop() }
                rec?.release()
            }
            if (!cancelled) done(if (ok) out.toByteArray() else null)
        }
    }

    fun stop() {
        running = false
    }

    fun cancel() {
        cancelled = true
        running = false
    }

    companion object {
        const val RATE = 16_000
        const val MAX_SECONDS = 60
        private const val MAX_BYTES = RATE * 2 * MAX_SECONDS
    }
}

/** Bitta javobni o'qiydi. */
class Player(context: Context) {
    private val manager = context.getSystemService(AudioManager::class.java)
    @Volatile private var stopped = false

    fun stop() {
        stopped = true
    }

    /** Tugaguncha yoki to'xtatilguncha kutadi; asosiy oqimda chaqirilmaydi. */
    fun play(p: Pcm) {
        if (stopped || p.data.isEmpty()) return
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener { if (it < 0) stopped = true }
            .build()
        // Qo'ng'iroq paytida ovoz chiqarilmaydi.
        if (manager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        var track: AudioTrack? = null
        try {
            val mask = if (p.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
            val min = AudioTrack.getMinBufferSize(p.rate, mask, AudioFormat.ENCODING_PCM_16BIT)
            val t = AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(
                    AudioFormat.Builder().setSampleRate(p.rate).setChannelMask(mask)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build(),
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(min, p.rate / 2))
                .build()
            track = t
            t.play()
            var at = 0
            while (!stopped && at < p.data.size) {
                val n = t.write(p.data, at, minOf(4800, p.data.size - at))
                if (n <= 0) break
                at += n
            }
            if (!stopped) {
                t.stop()
                // stop() dan keyin buferdagi oxirgi so'z aytib bo'linadi.
                val frames = at / (2 * p.channels)
                var waited = 0
                while (!stopped && t.playbackHeadPosition < frames && waited < 3000) {
                    Thread.sleep(50)
                    waited += 50
                }
            }
        } finally {
            track?.release()
            manager.abandonAudioFocusRequest(focus)
        }
    }
}
