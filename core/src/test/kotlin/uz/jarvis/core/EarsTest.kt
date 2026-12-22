package uz.jarvis.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.sin

class EarsTest {
    private val assets = listOf("../app/src/main/assets/voice", "app/src/main/assets/voice", "/home/claude/repo/app/src/main/assets/voice").map(::File).first { it.exists() }

    /** Kutilgan sonlar o'rgatish kodidan (Python) olingan. */
    @Test fun headMatchesTraining() {
        val h = WakeHead.load(File(assets, "wake.bin").readBytes())
        assertEquals(-13.6438f, h.score(FloatArray(1536) { ((it * 37) % 101 - 50) / 25f }), .01f)
    }

    @Test fun fbankMatchesReference() {
        val x = ShortArray(8000) { (8000 * sin(.05 * it) + 3000 * sin(.31 * it + 1) + ((it * 7919) % 401 - 200)).toInt().toShort() }
        val f = Fbank.compute(x)
        assertEquals(48 * 80, f.size)
        for ((at, v) in listOf(0 to -.332f, 10 * 80 + 5 to .001f, 20 * 80 + 40 to -.121f, 30 * 80 + 79 to .002f, 47 * 80 + 20 to .049f)) assertEquals("$at", v, f[at], .02f)
        assertEquals(0, Fbank.compute(ShortArray(100)).size)
    }

    private fun detector(calls: IntArray, value: () -> Float): WakeDetector {
        val head = WakeHead(FloatArray(1536), FloatArray(1536) { 1f }, listOf(WakeHead.Layer(1536, 1, FloatArray(1536) { if (it == 15 * 96) 1f else 0f }, FloatArray(1))))
        return WakeDetector({ i, s -> assertEquals(WakeDetector.WINDOW, i.size); assertEquals(2, s.size); FloatArray(76 * 32) },
            { i, _ -> calls[0]++; assertEquals(2f, i[0]); FloatArray(96) { value() } }, head, 1f)
    }

    private fun tone(a: Int) = ShortArray(WakeDetector.CHUNK) { (a * sin(it * .3)).toInt().toShort() }

    @Test fun silenceCostsNothing() {
        val n = IntArray(1)
        val d = detector(n) { 5f }
        repeat(200) { assertFalse(d.push(tone(3))) }
        assertEquals(0, n[0])
    }

    @Test fun speechWakesOnceAndNeedsTwoFrames() {
        val n = IntArray(1)
        val d = detector(n) { 5f }
        repeat(20) { d.push(tone(3)) }
        assertFalse(d.push(tone(6000)))
        assertEquals("oldingi ovoz ham hisoblanadi", 16, n[0])
        assertTrue(d.push(tone(6000)))
        assertEquals(17, n[0])
        assertFalse(d.push(tone(6000)))
    }

    @Test fun endOfSpeech() {
        fun run(vararg parts: Pair<Int, Int>): Pair<Int, Boolean> {
            val e = EndOfSpeech(); var n = 0
            for ((amp, count) in parts) repeat(count) { n++; if (e.push(tone(amp))) return n to e.spoke }
            return n to e.spoke
        }
        assertEquals(50 to false, run(10 to 100))
        assertEquals(5 + 20 + 13 to true, run(10 to 5, 5000 to 20, 10 to 60))
        assertEquals(190 to true, run(5000 to 400))
        val (n, s) = run(10 to 3, 5000 to 10, 10 to 8, 5000 to 10, 10 to 60)
        assertTrue(s); assertEquals(3 + 10 + 8 + 10 + 13, n)
    }

    @Test fun likenessIsSafe() {
        val a = VoicePrint.unit(floatArrayOf(3f, 4f))
        assertEquals(1f, VoicePrint.likeness(a, a), 1e-5f)
        assertEquals(-1f, VoicePrint.likeness(a, floatArrayOf(1f)), 0f)
        assertEquals(-1f, VoicePrint.likeness(a, floatArrayOf(Float.NaN, 1f)), 0f)
        assertThrows(IllegalArgumentException::class.java) { VoicePrint.unit(FloatArray(3)) }
    }

    // ---------- Qo'lsiz rejim qoidalari
    private fun tool(name: String, risk: Risk) = Tool(name, name, "d", risk) { "ok" }

    @Test fun limitedModeHidesPrivateTools() {
        val notes = BasicTools.notes(Notes({ null }, {}))
        val all = notes + listOf("flashlight", "set_volume", "battery", "call", "send_sms").map { tool(it, Risk.SAFE) }
        assertEquals(setOf("flashlight", "set_volume", "battery"), HandsFree.LIMITED.tools(all).map { it.name }.toSet())
        assertTrue(HandsFree.OFF.tools(all).isEmpty())
        assertEquals(all.size, HandsFree.FULL.tools(all).size)
    }

    @Test fun voiceNeverReplacesFingerprint() {
        fun ask(m: HandsFree, d: Decision, tainted: Boolean) = m.approver().approve(Proposal("", emptyList(), d, tainted))
        for (m in HandsFree.entries) {
            assertFalse(ask(m, Decision.BIOMETRIC, false))
            assertFalse(ask(m, Decision.BIOMETRIC, true))
            assertFalse(ask(m, Decision.CONFIRM, true))
            assertEquals(m == HandsFree.FULL, ask(m, Decision.CONFIRM, false))
        }
    }

    @Test fun unknownModeIsOff() = assertEquals(HandsFree.OFF, HandsFree.of("xyz"))

    @Test fun everyLookIsReadable() {
        fun lum(c: Int) = listOf(16, 8, 0).map { (c shr it and 255) / 255.0 }.map { if (it <= .03928) it / 12.92 else Math.pow((it + .055) / 1.055, 2.4) }.let { .2126 * it[0] + .7152 * it[1] + .0722 * it[2] }
        fun contrast(a: Int, b: Int) = (maxOf(lum(a), lum(b)) + .05) / (minOf(lum(a), lum(b)) + .05)
        for (k in Look.all) {
            for (b in listOf(k.bg, k.card, k.mine)) assertTrue("${k.id} matn", contrast(k.text, b) >= 7)
            for (c in listOf(k.muted, k.accent, k.warn)) assertTrue("${k.id} $c", contrast(c, k.bg) >= 4.5)
            assertTrue("${k.id} tugma", contrast(k.accent, if (k.light) k.card else k.bg) >= 4.5)
        }
        assertEquals(Look.all.size, Look.all.map { it.id }.toSet().size)
    }
}
