package uz.jarvis.core

import org.junit.Assert.*
import org.junit.Test

class RouterTest {
    private var clock = 0L
    private val slept = ArrayList<Long>()
    private val router = Router(listOf("b", "c"), { clock }, { slept += it; clock += it }, { 0.0 })
    private val used = ArrayList<String>()

    private fun go(answers: Map<String, List<Int>>, body: String = "{}"): String {
        used.clear(); slept.clear()
        val left = answers.mapValues { ArrayDeque(it.value) }
        return router.run("a", body) { m, _ ->
            used += m
            val c = left[m]?.removeFirstOrNull() ?: 200
            if (c != 200) throw HttpFailure(c) else m
        }
    }

    private fun fails(answers: Map<String, List<Int>>) = assertThrows(HttpFailure::class.java) { go(answers) }.code
    private val always = List(9) { 503 }

    @Test fun healthyServerIsCalledOnce() { assertEquals("a", go(emptyMap())); assertEquals(listOf("a"), used); assertTrue(slept.isEmpty()) }

    @Test fun shortOverloadIsRetried() { assertEquals("a", go(mapOf("a" to listOf(503)))); assertEquals(listOf(1000L), slept) }

    @Test fun longOverloadUsesSpareAndRemembers() {
        assertEquals("b", go(mapOf("a" to always)))
        assertEquals(listOf("a", "a", "b"), used); assertEquals(listOf(1000L, 2000L), slept)
        // Keyingi savolda band model kutilmaydi, vaqt o'tgach esa yana birinchi bo'ladi.
        assertEquals("b", go(emptyMap())); assertEquals(listOf("b"), used)
        clock += Router.BUSY_MS + 1
        assertEquals("a", go(emptyMap()))
    }

    @Test fun everythingBusyStops() {
        assertEquals(503, fails(mapOf("a" to always, "b" to always, "c" to always)))
        assertEquals(listOf("a", "a", "b", "c", "a"), used)
        assertTrue(slept.sum() <= 12_000)
    }

    @Test fun quotaSwitchesModelWithoutWaiting() {
        assertEquals("b", go(mapOf("a" to listOf(429)))); assertEquals(listOf("a", "b"), used); assertTrue(slept.isEmpty())
    }

    @Test fun wrongKeyIsNotRetried() {
        for (c in listOf(400, 401, 403, 404)) { assertEquals(c, fails(mapOf("a" to listOf(c)))); assertEquals(listOf("a"), used) }
    }

    @Test fun brokenSpareDoesNotHideTheCause() = assertEquals(503, fails(mapOf("a" to always, "b" to listOf(404), "c" to listOf(400))))

    @Test fun foreignSignatureIsDroppedOnce() {
        val sent = ArrayList<String>()
        val r = router.run("a", """{"contents":[{"thoughtSignature":"S","text":"x"}]}""") { _, b -> sent += b; if ("thoughtSignature" in b) throw HttpFailure(400) else "ok" }
        assertEquals("ok", r); assertEquals("""{"contents":[{"text":"x"}]}""", sent[1])
    }

    @Test fun lockStopsRetrying() {
        assertThrows(Cancelled::class.java) { router.run("a", "{}", { throw Cancelled() }) { _, _ -> throw HttpFailure(503) } }
        assertTrue(slept.isEmpty())
    }

    @Test fun reasonIsReadSafely() {
        assertEquals("API_KEY_INVALID", Router.reason("""{"error":{"code":400,"status":"INVALID_ARGUMENT","details":[{"reason":"API_KEY_INVALID"}]}}"""))
        assertEquals("UNAVAILABLE", Router.reason("""{"error":{"code":503,"message":"maxfiy","status":"UNAVAILABLE"}}"""))
        for (s in listOf("", "<html>", "[]", "{}", """{"error":{"status":"a b"}}""")) assertNull(s, Router.reason(s))
    }
}
