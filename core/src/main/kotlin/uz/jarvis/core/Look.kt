package uz.jarvis.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Chizish vositasi. Android'da Canvas, testda oddiy rasm: ko'rinishni telefonsiz tekshirish uchun. */
interface Pen {
    /** [stroke] 0 bo'lsa, ichi to'ldiriladi. Rang: ARGB. */
    fun circle(x: Float, y: Float, r: Float, color: Int, stroke: Float = 0f)
    fun arc(x: Float, y: Float, r: Float, start: Float, sweep: Float, color: Int, stroke: Float)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float, color: Int, stroke: Float)
    fun shape(xy: FloatArray, closed: Boolean, color: Int, stroke: Float = 0f)
}

enum class Mood { IDLE, LISTENING, THINKING, SPEAKING, LOCKED }

/** Mavzu: ranglar, burchaklar va markaz shakli. Hammasi shu loyiha uchun chizilgan. */
class Look(
    val id: String,
    val title: String,
    val about: String,
    val light: Boolean,
    val bg: Int,
    val card: Int,
    val mine: Int,
    val text: Int,
    val muted: Int,
    val accent: Int,
    val second: Int,
    val warn: Int,
    /** Karta burchagi, dp. */
    val corner: Int,
    val mono: Boolean,
    private val core: Core.() -> Unit,
    private val back: Core.() -> Unit = {},
) {
    /**
     * @param t soniya; @param level 0..1 ovoz balandligi
     */
    fun drawCore(p: Pen, w: Float, h: Float, t: Float, mood: Mood, level: Float) =
        Core(p, this, w / 2, h / 2, min(w, h) * .46f, w, h, t, mood, level.coerceIn(0f, 1f)).core()

    fun drawBack(p: Pen, w: Float, h: Float) = Core(p, this, w / 2, h / 2, min(w, h) / 2, w, h, 0f, Mood.IDLE, 0f).back()

    companion object {
        fun of(id: String?): Look = all.firstOrNull { it.id == id } ?: all[0]

        val all: List<Look> = listOf(
            Look(
                "gologramma", "Gologramma", "Moviy nur, oqib turuvchi to'lqin halqasi", false,
                bg = 0xFF040B12.toInt(), card = 0xFF0B1B28.toInt(), mine = 0xFF0D3C4C.toInt(), text = 0xFFE6F6FB.toInt(),
                muted = 0xFF86A5B4.toInt(), accent = 0xFF55DDF5.toInt(), second = 0xFF3A7BFF.toInt(), warn = 0xFFFFC46B.toInt(),
                corner = 6, mono = true, core = Core::waves, back = Core::scanGrid,
            ),
            Look(
                "samarqand", "Samarqand", "Feruza va zar, aylanuvchi girih naqshi", false,
                bg = 0xFF06142B.toInt(), card = 0xFF0D2344.toInt(), mine = 0xFF0E4F5C.toInt(), text = 0xFFF3EEDF.toInt(),
                muted = 0xFF9DB0C6.toInt(), accent = 0xFF36D1C4.toInt(), second = 0xFFE4B559.toInt(), warn = 0xFFFFB35C.toInt(),
                corner = 18, mono = false, core = Core::girih, back = Core::tiles,
            ),
            Look(
                "koinot", "Koinot", "Binafsha tuman, ovozga javob beruvchi yulduzlar", false,
                bg = 0xFF0C0718.toInt(), card = 0xFF1B1230.toInt(), mine = 0xFF43216B.toInt(), text = 0xFFF2ECFB.toInt(),
                muted = 0xFFA99BC4.toInt(), accent = 0xFFC79BFF.toInt(), second = 0xFFFF8FC0.toInt(), warn = 0xFFFFC978.toInt(),
                corner = 22, mono = false, core = Core::galaxy, back = Core::stars,
            ),
            Look(
                "chogh", "Cho'g'", "Qora fon, qizg'ish nurli ustunlar", false,
                bg = 0xFF0D0705.toInt(), card = 0xFF20120D.toInt(), mine = 0xFF5A2412.toInt(), text = 0xFFFBEFE8.toInt(),
                muted = 0xFFBC9E92.toInt(), accent = 0xFFFF8A4C.toInt(), second = 0xFFFFD166.toInt(), warn = 0xFFFFD166.toInt(),
                corner = 3, mono = true, core = Core::embers, back = Core::diagonals,
            ),
            Look(
                "kunduz", "Kunduz", "Yorug' va sokin, quyoshda ham o'qiladi", true,
                bg = 0xFFF3F6F8.toInt(), card = 0xFFFFFFFF.toInt(), mine = 0xFFD3E6F6.toInt(), text = 0xFF14222D.toInt(),
                muted = 0xFF566976.toInt(), accent = 0xFF0B66A8.toInt(), second = 0xFF1B9C85.toInt(), warn = 0xFF9A5B00.toInt(),
                corner = 16, mono = false, core = Core::ripples,
            ),
        )
    }
}

/** Markaz va fon chizmalari. Har kadrda chaqiriladi, shuning uchun og'ir hisob yo'q. */
class Core internal constructor(
    private val p: Pen, private val k: Look,
    private val x: Float, private val y: Float, private val r: Float,
    private val w: Float, private val h: Float,
    private val t: Float, private val mood: Mood, private val level: Float,
) {
    private val tau = (2 * PI).toFloat()

    /** Holatga qarab tezlik: o'ylaganda tezroq, qulfda deyarli to'xtaydi. */
    private val pace = when (mood) {
        Mood.IDLE -> .5f
        Mood.LISTENING -> .9f
        Mood.THINKING -> 2.2f
        Mood.SPEAKING -> 1.1f
        Mood.LOCKED -> .2f
    }
    private val force = when (mood) {
        Mood.LISTENING, Mood.SPEAKING -> .15f + .85f * level
        Mood.THINKING -> .35f + .15f * sin(t * 5)
        Mood.IDLE -> .12f + .05f * sin(t * 1.4f)
        Mood.LOCKED -> .04f
    }
    private val dim = if (mood == Mood.LOCKED) .55f else 1f

    private fun a(color: Int, alpha: Float): Int = (color and 0xFFFFFF) or ((255 * (alpha * dim).coerceIn(0f, 1f)).toInt() shl 24)

    fun waves() {
        val n = 120
        for (j in 0 until 5) {
            val base = r * (.60f + .045f * j)
            val lobes = 3 + j
            val dir = if (j % 2 == 0) 1 else -1
            val amp = r * (.03f + .26f * force) * (1 - j * .12f)
            val xy = FloatArray(n * 2)
            for (i in 0 until n) {
                val f = i * tau / n
                val d = base + amp * sin(f * lobes + dir * t * pace * (1.3f + .3f * j)) * (.55f + .45f * sin(f * 2 - t * pace * .7f + j))
                xy[2 * i] = x + d * cos(f)
                xy[2 * i + 1] = y + d * sin(f)
            }
            p.shape(xy, true, a(if (j % 2 == 0) k.accent else k.second, .95f - .15f * j), r * .012f)
        }
        // Bo'linmalar: sekin aylanib, yuqoridan o'tganda yorishadi.
        for (i in 0 until 72) {
            val f = i * tau / 72 + t * pace * .06f
            val long = i % 6 == 0
            val glow = ((-sin(f) + 1) / 2)
            p.line(x + r * .94f * cos(f), y + r * .94f * sin(f), x + r * (if (long) 1.02f else .97f) * cos(f), y + r * (if (long) 1.02f else .97f) * sin(f), a(k.accent, .15f + .5f * glow), r * .010f)
        }
        p.circle(x, y, r * (.10f + .10f * force), a(k.accent, .22f))
        p.circle(x, y, r * (.045f + .05f * force), a(k.text, .95f))
    }

    fun girih() {
        val spin = t * pace * .12f
        star(12, r * .98f, r * .70f, spin, a(k.second, .55f), r * .012f)
        star(12, r * .98f, r * .70f, spin + tau / 24, a(k.second, .30f), r * .010f)
        star(8, r * (.70f + .10f * force), r * (.46f + .04f * force), -spin * 1.6f, a(k.accent, .95f), r * .016f)
        star(8, r * (.70f + .10f * force), r * (.46f + .04f * force), -spin * 1.6f + tau / 16, a(k.accent, .55f), r * .012f)
        // Kvadrat ustiga burilgan kvadrat: o'zbek koshinkoriligidagi sakkiz qirrali yulduz.
        for (q in 0..1) star(4, r * (.36f + .10f * force), 0f, spin * 2.2f + q * tau / 8, a(k.second, .9f), r * .014f)
        for (i in 0 until 12) {
            val f = spin + i * tau / 12
            p.circle(x + r * .84f * cos(f), y + r * .84f * sin(f), r * (.014f + .014f * force), a(k.second, .9f))
        }
        p.circle(x, y, r * (.07f + .12f * force), a(k.second, .28f))
        p.circle(x, y, r * (.05f + .05f * force), a(k.text, .95f))
    }

    /** [inner] 0 bo'lsa, muntazam ko'pburchak. */
    private fun star(n: Int, outer: Float, inner: Float, turn: Float, color: Int, stroke: Float) {
        val m = if (inner > 0) 2 * n else n
        val xy = FloatArray(2 * m)
        for (i in 0 until m) {
            val d = if (inner > 0 && i % 2 == 1) inner else outer
            val f = turn + i * tau / m
            xy[2 * i] = x + d * cos(f)
            xy[2 * i + 1] = y + d * sin(f)
        }
        p.shape(xy, true, color, stroke)
    }

    fun galaxy() {
        val n = 260
        for (i in 0 until n) {
            val u = (i + .5f) / n
            val d = sqrt(u)
            val f = i * 2.3999632f + t * pace * (.55f - .4f * d) + d * 2.2f
            val push = 1 + .22f * force * sin(d * 9 - t * 4)
            val px = x + r * .98f * d * push * cos(f)
            val py = y + r * .98f * d * push * sin(f) * .82f
            val tw = .5f + .5f * sin(t * 2 + i * 1.7f)
            p.circle(px, py, r * (.007f + .013f * hash(i) + .010f * force), a(if (hash(i + 7) > .62f) k.second else k.accent, .30f + .65f * tw * (1.1f - .5f * d)))
        }
        p.circle(x, y, r * (.20f + .10f * force), a(k.accent, .12f))
        p.circle(x, y, r * (.12f + .07f * force), a(k.second, .22f))
        p.circle(x, y, r * (.055f + .045f * force), a(k.text, .97f))
    }

    fun embers() {
        val n = 56
        for (i in 0 until n) {
            val f = i * tau / n - tau / 4
            val wave = abs(sin(i * .45f + t * pace * 2.1f)) * .6f + abs(sin(i * 1.3f - t * pace * 1.4f)) * .4f
            val len = r * (.06f + .46f * (.18f + .82f * force) * wave)
            val from = r * .48f
            p.line(x + from * cos(f), y + from * sin(f), x + (from + len) * cos(f), y + (from + len) * sin(f), a(if (wave > .72f) k.second else k.accent, .45f + .55f * wave), r * .030f)
        }
        val s = t * pace * 40
        p.arc(x, y, r * .40f, s, 80f, a(k.accent, .9f), r * .014f)
        p.arc(x, y, r * .40f, s + 180, 80f, a(k.accent, .9f), r * .014f)
        p.arc(x, y, r * .32f, -s * 1.4f, 130f, a(k.second, .7f), r * .010f)
        // Markazda uchqun: romb.
        val q = r * (.10f + .10f * force)
        p.shape(floatArrayOf(x, y - q, x + q * .7f, y, x, y + q, x - q * .7f, y), true, a(k.second, .95f))
    }

    fun ripples() {
        for (j in 0 until 4) {
            val u = ((t * pace * .22f + j / 4f) % 1f)
            p.circle(x, y, r * (.42f + .56f * u), a(k.accent, (.05f + .5f * (.3f + .7f * force)) * (1 - u)), r * .012f)
        }
        p.circle(x, y, r * (.44f + .07f * force), a(k.accent, .12f))
        p.circle(x, y, r * (.34f + .06f * force), a(k.accent, 1f))
        if (mood == Mood.THINKING) p.arc(x, y, r * .42f, t * 200, 90f, a(k.second, 1f), r * .02f)
        for (i in -2..2) {
            val v = .05f + .30f * force * (.5f + .5f * sin(t * 7 + i * 1.3f)) * (1 - abs(i) * .22f)
            p.line(x + i * r * .085f, y - r * v / 2 - r * .02f, x + i * r * .085f, y + r * v / 2 + r * .02f, a(k.card, .98f), r * .035f)
        }
    }

    // -------- fon: juda past kontrast, matnni o'qishga xalaqit bermaydi

    fun scanGrid() {
        val s = w / 9
        var gx = s / 2
        while (gx < w) {
            var gy = s / 2
            while (gy < h) {
                val d = hypot(gx - w / 2, gy - h * .2f) / h
                val c = a(k.accent, (.16f - .16f * d).coerceAtLeast(.03f))
                p.line(gx - s * .05f, gy, gx + s * .05f, gy, c, w * .0022f)
                p.line(gx, gy - s * .05f, gx, gy + s * .05f, c, w * .0022f)
                gy += s
            }
            gx += s
        }
    }

    fun tiles() {
        val s = w / 4
        var row = 0
        while (row * s * .5f < h + s) {
            for (c in -1..4) {
                val cx = c * s + if (row % 2 == 0) 0f else s / 2
                val cy = row * s * .5f
                for (q in 0..1) {
                    val xy = FloatArray(8)
                    for (i in 0..3) {
                        val f = q * tau / 8 + i * tau / 4
                        xy[2 * i] = cx + s * .20f * cos(f)
                        xy[2 * i + 1] = cy + s * .20f * sin(f)
                    }
                    p.shape(xy, true, a(k.second, .055f), w * .0025f)
                }
            }
            row++
        }
    }

    fun stars() {
        for (i in 0 until 130) p.circle(hash(i) * w, hash(i + 500) * h, w * (.0012f + .0028f * hash(i + 900)), a(if (i % 5 == 0) k.second else k.text, .10f + .30f * hash(i + 300)))
    }

    fun diagonals() {
        val s = w / 14
        var i = 0f
        while (i < w + h) {
            p.line(i, 0f, i - h, h, a(k.accent, .035f), w * .002f)
            i += s
        }
    }

    private fun hash(i: Int): Float {
        val v = sin(i * 127.1f + 311.7f) * 43758.547f
        return v - kotlin.math.floor(v)
    }
}
