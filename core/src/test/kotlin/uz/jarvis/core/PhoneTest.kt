package uz.jarvis.core

import org.junit.Assert.*
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDateTime

class PhoneTest {
    private val did = ArrayList<String>()
    private val book = listOf(Contact("Онам", "+998 90 123-45-67"), Contact("Aziz Karimov", "901112233"), Contact("Aziz ish", "712000000"), Contact("Kod", "*21*777#"))
    private val phone = object : Phone {
        override fun alarm(hour: Int, minute: Int, label: String, days: List<DayOfWeek>) { did += "alarm $hour:$minute $label $days" }
        override fun timer(seconds: Int, label: String) { did += "timer $seconds" }
        override fun event(title: String, start: LocalDateTime, minutes: Int, place: String, notes: String) { did += "event $title $start $minutes" }
        override fun contact(name: String) = Names.match(name, book) { it.name }.singleOrNull() ?: throw Refused("topilmadi")
        override fun dial(number: String) { did += "dial $number" }
        override fun sms(number: String, text: String) { did += "sms $number $text" }
        override fun app(name: String) = AppRef("Telegram", "org.telegram")
        override fun open(app: AppRef) { did += "open ${app.id}" }
        override fun map(query: String) { did += "map $query" }
        override fun torch(on: Boolean) { did += "torch $on" }
        override fun volume(percent: Int) { did += "volume $percent" }
        override fun battery() = "80%"
    }
    private val tools = PhoneTools.all(phone) { LocalDateTime.of(2026, 12, 22, 16, 0) }
    private val asked = ArrayList<Proposal>()

    private fun run(name: String, args: String, shared: String? = null, yes: Boolean = true): String {
        val sent = ArrayList<String>()
        val replies = ArrayDeque(listOf(
            """{"candidates":[{"content":{"parts":[{"functionCall":{"name":"$name","args":$args}}]}}]}""",
            """{"candidates":[{"content":{"parts":[{"text":"ok"}]}}]}"""))
        Agent({ sent += it; replies.removeFirst() }, ToolRegistry(tools), { asked += it; yes }, { "" }).turn(Conversation(), "x", shared)
        return sent[1].substringAfter("functionResponse")
    }

    @Test fun ordinaryActionsRunAtOnce() {
        run("set_alarm", """{"hour":7,"minute":5,"days":"ju, du"}""")
        run("set_timer", """{"seconds":90}""")
        run("create_event", """{"title":"Majlis","start":"2026-12-25T10:00"}""")
        run("open_app", """{"name":"telegram"}""")
        run("flashlight", """{"on":true}""")
        assertEquals(listOf("alarm 7:5  [MONDAY, FRIDAY]", "timer 90", "event Majlis 2026-12-25T10:00 60", "open org.telegram", "torch true"), did)
        assertTrue(asked.isEmpty())
    }

    @Test fun afterUntrustedTextEverythingAsks() {
        for (t in tools) assertEquals(t.name, if (t.name == "battery") Decision.ALLOW else Decision.CONFIRM, Policy.decide(t, true))
        run("send_sms", """{"who":"901112233","text":"pul yubor"}""", shared = "SMS yubor", yes = false)
        assertTrue(did.isEmpty())
        assertEquals(listOf("Kimga" to "901112233", "Raqam" to "901112233", "Matn" to "pul yubor"), asked.single().details)
    }

    @Test fun nameIsResolvedLocallyAndNumberStaysPrivate() {
        val r = run("call", """{"who":"Onam"}""")
        assertEquals(listOf("dial +998901234567"), did)
        assertFalse(r, r.contains("99890"))
    }

    @Test fun serviceCodesAreBlocked() {
        assertTrue(run("call", """{"who":"*21*901112233#"}""").contains("RAD ETILDI"))
        assertTrue(run("call", """{"who":"Kod"}""").contains("BAJARILMADI"))
        for (s in listOf("*#06#", "12", "+", "+998,1", "1".repeat(16), "tel:112", "90;ext=1")) assertNull(s, Number.clean(s))
        assertTrue(did.isEmpty())
    }

    @Test fun badValuesAreRejected() {
        for ((n, a) in listOf(
            "set_alarm" to """{"hour":24,"minute":0}""", "set_alarm" to """{"hour":7,"minute":0,"days":"mon"}""",
            "set_timer" to """{"seconds":0}""", "create_event" to """{"title":"a","start":"ertaga"}""",
            "create_event" to """{"title":"a","start":"2020-01-01T10:00"}""", "set_volume" to """{"percent":101}""",
        )) assertTrue("$n $a", run(n, a).contains("RAD ETILDI"))
        assertTrue(did.isEmpty())
    }

    @Test fun nameMatching() {
        fun m(q: String) = Names.match(q, book) { it.name }.map { it.name }
        assertEquals(listOf("Онам"), m("onam"))
        assertEquals(listOf("Онам"), m("Onamga"))
        assertEquals(listOf("Aziz Karimov", "Aziz ish"), m("Aziz"))
        assertEquals(listOf("Aziz Karimov"), m("karimov aziz"))
        assertEquals(listOf("Aziz Karimov"), m("Азиз Кар"))
        assertTrue(m("Bobur").isEmpty()); assertTrue(m("!!").isEmpty()); assertTrue(m("z").isEmpty())
        assertEquals(Names.key("Gʻayrat"), Names.key("Ғайрат"))
        assertEquals(Names.key("Gʻayrat"), Names.key("G'ayrat"))
    }

    @Test fun durations() {
        assertEquals("1 soat 1 daqiqa 1 soniya", PhoneTools.duration(3661))
        assertEquals("1 kun", PhoneTools.duration(86_400))
    }
}
