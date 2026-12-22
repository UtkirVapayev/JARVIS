package uz.jarvis.core

/** Ovoz faqat xotirada turadi, faylga yozilmaydi. */
class Pcm(val rate: Int, val channels: Int, val data: ByteArray)

object Wav {
    fun encode(pcm: ByteArray, rate: Int): ByteArray {
        val h = ByteArray(44)
        fun text(at: Int, s: String) = s.forEachIndexed { i, c -> h[at + i] = c.code.toByte() }
        fun le(at: Int, v: Int, n: Int) = repeat(n) { h[at + it] = (v shr (8 * it)).toByte() }
        text(0, "RIFF"); le(4, 36 + pcm.size, 4); text(8, "WAVEfmt ")
        le(16, 16, 4); le(20, 1, 2); le(22, 1, 2)
        le(24, rate, 4); le(28, rate * 2, 4); le(32, 2, 2); le(34, 16, 2)
        text(36, "data"); le(40, pcm.size, 4)
        return h + pcm
    }

    /** 16-bit PCM WAV. Serverdan kelgan o'lchamlarga ko'r-ko'rona ishonilmaydi. */
    fun decode(b: ByteArray): Pcm {
        fun bad(): Nothing = throw ModelException("Ovoz formati noma'lum.")
        fun u16(at: Int) = (b[at].toInt() and 255) or ((b[at + 1].toInt() and 255) shl 8)
        fun u32(at: Int) = u16(at).toLong() or (u16(at + 2).toLong() shl 16)
        fun tag(at: Int) = String(b, at, 4, Charsets.ISO_8859_1)
        if (b.size < 12 || tag(0) != "RIFF" || tag(8) != "WAVE") bad()
        var at = 12L
        var rate = 0
        var channels = 0
        while (at + 8 <= b.size) {
            val i = at.toInt()
            val size = u32(i + 4)
            val start = i + 8
            when (tag(i)) {
                "fmt " -> {
                    if (size < 16 || start + 16 > b.size) bad()
                    val format = u16(start)
                    if (format != 1 && format != 0xFFFE || u16(start + 14) != 16) bad()
                    channels = u16(start + 2)
                    val r = u32(start + 4)
                    if (channels !in 1..2 || r !in 8000L..48000L) bad()
                    rate = r.toInt()
                }
                "data" -> {
                    if (rate == 0) bad()
                    // Oqim rejimida o'lcham noto'g'ri yozilishi mumkin: bor qismi olinadi.
                    val n = minOf(size, (b.size - start).toLong()).toInt()
                    return Pcm(rate, channels, b.copyOfRange(start, start + n - n % (2 * channels)))
                }
            }
            at = start + size + size % 2
        }
        bad()
    }
}
