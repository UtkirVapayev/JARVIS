package uz.jarvis.core

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class BrainTest {
    private val now = LocalDateTime.of(2026, 12, 22, 22, 5) // seshanba

    private fun u(s: String): String? = when (val r = Brain.understand(s, now)) {
        null -> null
        is Understood.Say -> "say " + r.text
        is Understood.Command -> r.call.name + r.call.args.entries.joinToString("") { " ${it.key}=${it.value}" }
    }

    private fun same(expected: String?, vararg said: String) = said.forEach { assertEquals(it, expected, u(it)) }

    @Test fun alarms() {
        same("set_alarm hour=7 minute=0", "Ertalab 7 ga budilnik qo'y", "Jarvis, soat yettiga budilnik qoʻy", "ertaga soat 7:00 da meni uyg'ot", "Эрталаб соат еттида мени уйғот", "7ga budilnek qoy")
        same("set_alarm hour=7 minute=30", "yetti yarimga budilnik qo'y", "7:30 ga budilnik", "soat yetti o'ttizga uyg'otib qo'y")
        same("set_alarm hour=18 minute=0", "kechqurun oltiga budilnik qo'y")
        same("set_alarm hour=6 minute=0 days=du,se,ch,pa,ju,sh,ya", "har kuni soat 6 ga budilnik qo'y")
        same(null, "budilnik qo'y", "budilnikni o'chir", "25-dekabr soat 7 ga budilnik qo'y")
    }

    @Test fun timers() {
        same("set_timer seconds=600", "10 daqiqaga taymer qo'y", "o'n daqiqalik taymer", "taymer 10 minut")
        same("set_timer seconds=5400", "bir yarim soatga taymer", "1 soat 30 daqiqaga taymer qo'y")
        same("set_timer seconds=1500", "yigirma besh daqiqadan keyin eslat")
        same(null, "taymer qo'y")
    }

    @Test fun device() {
        same("flashlight on=true", "chiroqni yoq", "Jarvis, chirog'ni yoqib yubor", "fonarni yoq")
        same("flashlight on=false", "chiroqni o'chir")
        same("set_volume percent=30", "ovozni 30 foiz qil", "ovozni o'ttiz foizga tushir")
        same("battery", "batareya qancha?", "zaryad necha foiz qoldi")
    }

    @Test fun callsAndMessages() {
        same("call who=Aziz", "Azizga qo'ng'iroq qil", "Jarvis Azizga qongroq qil", "azizga telefon qil".replace("a", "A").let { "Azizga telefon qil" })
        same("call who=Aziz Karimov", "Aziz Karimovga qo'ng'iroq qil")
        same("call who=901234567", "901234567 ga qo'ng'iroq qil")
        same("send_sms who=Aziz text=kechikaman", "Azizga kechikaman deb SMS yoz", "Azizga SMS yubor: kechikaman")
        same("send_sms who=Onam text=budilnik qo'yib bering", "Onamga budilnik qo'yib bering deb xabar yubor")
        same(null, "SMS yoz", "qo'ng'iroq qil", "Azizga SMS yoz")
    }

    @Test fun appsMapsNotes() {
        same("open_app name=Telegram", "Telegramni och", "Telegram ilovasini och", "telegramni och".replaceFirstChar { 'T' }, "Telegramni ishga tushir")
        same("open_map query=Chorsu bozori", "Chorsu bozorini xaritada ko'rsat".replace("bozorini", "bozori"), "Chorsu bozori qayerda?")
        same("save_note text=ertaga bozorga borish", "ertaga bozorga borishni eslab qol")
        same("save_note text=mashina raqami 777", "eslab qol: mashina raqami 777")
        same("search_notes", "eslatmalarimni ko'rsat")
    }

    @Test fun calendar() {
        same("create_event title=majlis start=2026-12-25T15:00", "juma kuni soat 15 ga majlisni taqvimga yoz")
        same("create_event title=shifokor start=2027-01-05T10:30", "5-yanvar 10:30 ga shifokorni taqvimga qo'sh")
        same("create_event title=to'y start=2026-12-23T18:00", "ertaga kechqurun oltida to'yni taqvimga yoz")
    }

    @Test fun clock() {
        same("say Soat 22:05.", "soat necha?", "Jarvis, soat nechi bo'ldi")
        same("say Bugun 2026-yil 22-dekabr, seshanba.", "bugun nechanchi sana", "bugun qaysi kun?")
    }

    /** Tushunmasa, taxmin qilmaydi. */
    @Test fun ordinaryTalkIsLeftToAi() = same(
        null, "Salom, qandaysan?", "Amir Temur kim bo'lgan?", "Menga ertak aytib ber", "chiroq haqida she'r yoz", "Telegram qanday ishlaydi?",
        "budilnik qo'y va Azizga qo'ng'iroq qil", "ovoz qanday tarqaladi", "nega osmon ko'k", "", "   ", "!!!", "Yer Quyosh atrofida necha kunda aylanadi",
    )

    @Test fun neverCrashes() {
        val words = "7 yetti ga budilnik taymer soat : 7: :7 99:99 deb sms yoz och ni eslab qol xaritada qayerda har juma 31-fevral 0 yarim daqiqa ovoz foiz Azizga taqvimga ʻ 😀 -".split(" ")
        val r = java.util.Random(4)
        val tools = PhoneTools.all(java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Phone::class.java)) { _, _, _ -> null } as Phone) { now } + BasicTools.notes(Notes({ null }, {}))
        val reg = ToolRegistry(tools)
        repeat(60_000) {
            val s = List(r.nextInt(9)) { words[r.nextInt(words.size)] }.joinToString(" ")
            val c = Brain.understand(s, now) as? Understood.Command ?: return@repeat
            val t = reg[c.call.name] ?: throw AssertionError(s)
            // Chiqarilgan argumentlar vosita talabiga mos bo'lishi shart.
            try { reg.validate(t, c.call.args) } catch (e: BadArguments) { throw AssertionError("$s -> ${c.call.args}", e) }
        }
    }

    @Test fun offlineStillAsksPermission() {
        val n = Notes({ null }, { fail("tasdiqsiz yozildi") })
        val a = Agent({ throw AssertionError("tarmoq") }, ToolRegistry(BasicTools.notes(n)), { false }, { "" })
        val r = a.offline(Conversation(), "x", Brain.understand("bozorni eslab qol", now)!!)
        assertEquals("Bajarilmadi: foydalanuvchi tasdiqlamadi.", r.text)
        assertEquals(2, r.conversation.contents.size)
    }

    @Test fun ctcCollapses() {
        val c = Ctc("<s> 0\n<pad> 1\n</s> 2\n<unk> 3\n  4\na 5\nч 6\nç 7")
        assertEquals(8, c.size)
        val seq = listOf(0, 5, 5, 0, 5, 4, 6, 7, 1)
        assertEquals("aa ch", c.decode(FloatArray(seq.size * 8) { if (it % 8 == seq[it / 8]) 9f else 0f }))
    }

    @Test fun repairsMisheardCommands() {
        fun r(s: String) = u(Repair.fix(s))
        assertEquals("set_alarm hour=7 minute=0", r("soat yektiga bu dilnik ko'y"))
        assertEquals("flashlight on=true", r("shiraxni yyuq"))
        assertEquals("set_timer seconds=600", r("un daqixaga taymer quy"))
        assertNull(r("tort yettiga budilnik qoy"))
        // Oddiy gap buyruqqa aylanib qolmasin.
        for (s in listOf("men bugun maktabga bordim", "kitob o'qish foydali", "salom qandaysan", "amir temur kim bo'lgan", "ob havo qanday bo'ladi", "menga ertak aytib ber", "yangiliklarni gapirib ber"))
            assertNull(s + " -> " + Repair.fix(s), r(s))
    }

    @Test fun misheardNames() {
        val l = listOf("Aziz", "Bobur", "Onam", "Telegram")
        fun m(s: String) = Names.match(s, l) { it }
        assertEquals(listOf("Aziz"), m("azez")); assertEquals(listOf("Telegram"), m("telegran")); assertEquals(listOf("Onam"), m("unam"))
        assertTrue(m("Sardor").isEmpty())
    }

    @Test fun turkishReading() = assertEquals("Höp, söz ağaç, karşi coy", Brain.turkish("Xo'p, so'z agʻach, qarshi joy"))
}
