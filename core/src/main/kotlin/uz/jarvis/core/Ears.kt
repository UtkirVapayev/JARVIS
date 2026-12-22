package uz.jarvis.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Bitta kirish va bitta chiqishli neyron tarmoq. Android'da ONNX Runtime, testda soxtasi. */
fun interface Net {
    fun run(input: FloatArray, shape: LongArray): FloatArray
}

/** "Jarvis" so'zini ajratuvchi kichik tarmoq: shu loyiha uchun o'rgatilgan (tools/wake). */
class WakeHead(private val mean: FloatArray, private val scale: FloatArray, private val layers: List<Layer>) {
    class Layer(val inputs: Int, val outputs: Int, val w: FloatArray, val b: FloatArray)

    /** Logit: 0 dan katta bo'lsa, so'z borligi ehtimoli yuqori. */
    fun score(x: FloatArray): Float {
        var a = FloatArray(x.size) { (x[it] - mean[it]) * scale[it] }
        layers.forEachIndexed { n, l ->
            val o = l.b.copyOf()
            for (i in 0 until l.inputs) {
                val v = a[i]
                if (v == 0f) continue
                val at = i * l.outputs
                for (j in 0 until l.outputs) o[j] += v * l.w[at + j]
            }
            if (n < layers.size - 1) for (j in o.indices) if (o[j] < 0) o[j] = 0f
            a = o
        }
        return a[0]
    }

    companion object {
        fun load(bytes: ByteArray): WakeHead {
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(b.int == 0x314B574A) { "model fayli noto'g'ri" } // "JWK1"
            fun floats(n: Int) = FloatArray(n) { b.float }
            val n = b.int
            val count = b.int
            val mean = floats(n)
            val scale = floats(n)
            return WakeHead(mean, scale, List(count) {
                val i = b.int
                val o = b.int
                Layer(i, o, floats(i * o), floats(o))
            })
        }
    }
}

/**
 * Oqimdan "Jarvis"ni qidiradi. 80 ms lik bo'laklar beriladi. Jimlikda tarmoqlar ishlamaydi:
 * batareyaning asosiy qismi shu yerda tejaladi.
 */
class WakeDetector(private val mel: Net, private val embed: Net, private val head: WakeHead, var threshold: Float) {
    private val ring = FloatArray(SPAN)
    private val embeddings = ArrayDeque<FloatArray>()
    private var floor = 200f
    private var awake = 0
    private var last = -99f
    val noise get() = floor

    fun reset() {
        embeddings.clear()
        awake = 0
        last = -99f
        ring.fill(0f)
    }

    /** true: so'z hozirgina aytildi. */
    fun push(chunk: ShortArray): Boolean {
        require(chunk.size == CHUNK)
        ring.copyInto(ring, 0, CHUNK)
        var sum = 0.0
        for (i in chunk.indices) {
            ring[SPAN - CHUNK + i] = chunk[i].toFloat()
            sum += chunk[i].toDouble() * chunk[i]
        }
        val rms = sqrt(sum / CHUNK).toFloat()
        // Shovqin darajasi tez tushadi, sekin ko'tariladi.
        floor = if (rms < floor) floor * .7f + rms * .3f else floor * .995f + rms * .005f
        if (rms > max(40f, floor * 1.8f)) awake = HANG
        if (awake == 0) {
            embeddings.clear()
            last = -99f
            return false
        }
        awake--
        // Jimlikdan keyin: so'z boshi yo'qolmasin deb, xotiradagi ovoz ham hisoblanadi.
        for (back in STEPS - 1 - embeddings.size downTo 0) embeddings.addLast(embedding(back))
        while (embeddings.size > STEPS) embeddings.removeFirst()
        val s = score()
        val hit = (s + last) / 2 > threshold
        last = s
        if (hit) reset()
        return hit
    }

    private fun embedding(back: Int): FloatArray {
        val end = SPAN - back * CHUNK
        val m = mel.run(ring.copyOfRange(end - WINDOW, end), longArrayOf(1, WINDOW.toLong()))
        for (i in m.indices) m[i] = m[i] / 10 + 2
        return embed.run(m, longArrayOf(1, 76, 32, 1))
    }

    private fun score(): Float {
        val x = FloatArray(STEPS * 96)
        embeddings.forEachIndexed { i, e -> e.copyInto(x, i * 96) }
        val s = head.score(x)
        embeddings.removeFirst()
        return s
    }

    /** Yozuvdagi eng yuqori ball: ovozni o'rgatishda tekshirish uchun. */
    fun best(pcm: ShortArray): Float {
        val saved = threshold
        threshold = Float.MAX_VALUE
        reset()
        var top = -99f
        var at = 0
        val padded = ShortArray(pcm.size + 6 * CHUNK).also { pcm.copyInto(it) }
        while (at + CHUNK <= padded.size) {
            val before = last
            awake = HANG
            push(padded.copyOfRange(at, at + CHUNK))
            if (before > -99f) top = max(top, (before + last) / 2)
            at += CHUNK
        }
        threshold = saved
        reset()
        return top
    }

    companion object {
        const val RATE = 16_000
        const val CHUNK = 1280
        const val STEPS = 16
        const val WINDOW = 12_640
        private const val HANG = 20
        private const val SPAN = WINDOW + (STEPS - 1) * CHUNK
    }
}

/** Kaldi uslubidagi 80 o'lchamli log-mel. Ovoz izi modeli aynan shunga o'rgatilgan. */
object Fbank {
    private const val N = 512
    private const val FRAME = 400
    private const val HOP = 160
    const val BINS = 80
    private val window = FloatArray(FRAME) { (.5 - .5 * cos(2 * PI * it / (FRAME - 1))).pow(.85).toFloat() }
    private val bank: Array<Pair<Int, FloatArray>>

    init {
        fun mel(h: Double) = 1127 * ln(1 + h / 700)
        val lo = mel(20.0)
        val step = (mel(8000.0) - lo) / (BINS + 1)
        bank = Array(BINS) { b ->
            val l = lo + b * step
            val w = FloatArray(N / 2) { i ->
                val m = mel(i * 16000.0 / N)
                max(0.0, min((m - l) / step, (l + 2 * step - m) / step)).toFloat()
            }
            val from = w.indexOfFirst { it > 0 }
            from to w.copyOfRange(from, w.indexOfLast { it > 0 } + 1)
        }
    }

    /** Natija: kadrlar x 80, har ustunning o'rtachasi ayirilgan. */
    fun compute(pcm: ShortArray): FloatArray {
        val frames = if (pcm.size < FRAME) 0 else 1 + (pcm.size - FRAME) / HOP
        val out = FloatArray(frames * BINS)
        val re = FloatArray(N)
        val im = FloatArray(N)
        for (f in 0 until frames) {
            var mean = 0f
            for (i in 0 until FRAME) mean += pcm[f * HOP + i]
            mean /= FRAME
            re.fill(0f)
            im.fill(0f)
            var prev = pcm[f * HOP] - mean
            for (i in 0 until FRAME) {
                val v = pcm[f * HOP + i] - mean
                re[i] = (v - .97f * prev) * window[i]
                prev = v
            }
            fft(re, im)
            for (b in 0 until BINS) {
                val (from, w) = bank[b]
                var e = 0f
                for (i in w.indices) e += w[i] * (re[from + i] * re[from + i] + im[from + i] * im[from + i])
                out[f * BINS + b] = ln(max(e, 1.1920929e-7f))
            }
        }
        for (b in 0 until BINS) {
            var m = 0f
            for (f in 0 until frames) m += out[f * BINS + b]
            m /= max(1, frames)
            for (f in 0 until frames) out[f * BINS + b] -= m
        }
        return out
    }

    private fun fft(re: FloatArray, im: FloatArray) {
        var j = 0
        for (i in 1 until N) {
            var bit = N shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j or bit
            if (i < j) {
                re[i] = re[j].also { re[j] = re[i] }
                im[i] = im[j].also { im[j] = im[i] }
            }
        }
        var len = 2
        while (len <= N) {
            val half = len / 2
            for (k in 0 until half) {
                val a = -2 * PI * k / len
                val c = cos(a).toFloat()
                val s = sin(a).toFloat()
                var i = k
                while (i < N) {
                    val h = i + half
                    val tr = re[h] * c - im[h] * s
                    val ti = re[h] * s + im[h] * c
                    re[h] = re[i] - tr
                    im[h] = im[i] - ti
                    re[i] += tr
                    im[i] += ti
                    i += len
                }
            }
            len *= 2
        }
    }
}

/**
 * Ovoz izi. Bu FILTR, qulf emas: yozib olingan yoki sun'iy yasalgan ovoz uni aldashi mumkin.
 * Shuning uchun nimaga ruxsat berilishini [HandsFree] alohida cheklaydi.
 */
class VoicePrint(private val net: Net) {
    fun of(pcm: ShortArray): FloatArray {
        val f = Fbank.compute(pcm)
        require(f.size >= 30 * Fbank.BINS) { "ovoz juda qisqa" }
        return unit(net.run(f, longArrayOf(1, (f.size / Fbank.BINS).toLong(), Fbank.BINS.toLong())))
    }

    companion object {
        const val NORMAL = .50f
        const val STRICT = .60f

        fun unit(v: FloatArray): FloatArray {
            val n = sqrt(v.sumOf { it.toDouble() * it }).toFloat()
            if (n == 0f || n.isNaN()) throw IllegalArgumentException("bo'sh ovoz izi")
            return FloatArray(v.size) { v[it] / n }
        }

        fun average(all: List<FloatArray>): FloatArray = unit(FloatArray(all[0].size) { i -> all.sumOf { it[i].toDouble() }.toFloat() })

        fun likeness(a: FloatArray, b: FloatArray): Float {
            if (a.size != b.size) return -1f
            var s = 0f
            for (i in a.indices) s += a[i] * b[i]
            return if (s.isNaN()) -1f else s
        }
    }
}

/** Buyruq qachon tugaganini jimlikdan aniqlaydi. */
class EndOfSpeech(
    /** Atrofdagi shovqin darajasi: to'xtovsiz gapirilganda birinchi bo'lakdan bilib bo'lmaydi. */
    noise: Float = 100f,
    private val waitChunks: Int = 50, private val quietChunks: Int = 13, private val maxChunks: Int = 190,
) {
    private var n = 0
    private var quiet = 0
    private var peak = 0f
    private var floor = max(noise, 20f)
    var spoke = false
        private set

    /** true: yozishni to'xtatish kerak. */
    fun push(chunk: ShortArray): Boolean {
        n++
        val rms = sqrt(chunk.sumOf { it.toDouble() * it } / chunk.size).toFloat()
        floor = min(floor, max(rms, 20f))
        peak = max(peak * .995f, rms)
        val loud = rms > max(120f, max(floor * 2.5f, peak * .12f))
        if (loud) {
            quiet = 0
            spoke = true
        } else quiet++
        return n >= maxChunks || if (spoke) quiet >= quietChunks else n >= waitChunks
    }
}

/** Jarvis qulflangan paytda ovoz bilan nimalar mumkin. */
enum class HandsFree(val id: String) {
    OFF("off"),

    /** Savol-javob va zararsiz amallar. Shaxsiy ma'lumot yopiq qoladi. */
    LIMITED("limited"),

    /** Ovoz izi shifrlangan omborni ham ochadi. Foydalanuvchi xavfini bilib yoqadi. */
    FULL("full");

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: OFF

        /** Qulflangan holatda LIMITED uchun ruxsat etilgan vositalar. Boshqasi ro'yxatda bo'lmaydi, chaqirib ham bo'lmaydi. */
        val LOCKED_TOOLS = setOf("flashlight", "set_volume", "battery")
    }

    fun tools(all: List<Tool>): List<Tool> = when (this) {
        OFF -> emptyList()
        LIMITED -> all.filter { it.name in LOCKED_TOOLS }
        FULL -> all
    }

    /**
     * Ekransiz tasdiq. FULL rejimda egasining ovozi oddiy tasdiq o'rniga o'tadi, lekin barmoq izi
     * talab qiladigan va ishonchsiz matndan keyingi amallar baribir ekranda qoladi.
     */
    fun approver() = Approver { p -> this == FULL && p.decision == Decision.CONFIRM && !p.tainted }
}
