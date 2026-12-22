package uz.jarvis.core

import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.LocalDateTime

/** Amal bajarilmadi va sababi modelga (foydalanuvchiga aytishi uchun) beriladi. */
class Refused(message: String) : Exception(message)

class Contact(val name: String, val number: String)

/** Telefon imkoniyatlari. Android qismi amalga oshiradi, testlar soxtasini beradi. */
interface Phone {
    fun alarm(hour: Int, minute: Int, label: String, days: List<DayOfWeek>)
    fun timer(seconds: Int, label: String)
    fun event(title: String, start: LocalDateTime, minutes: Int, place: String, notes: String)

    /** Ismni telefonning o'zida raqamga aylantiradi, kerak bo'lsa foydalanuvchidan tanlatadi. */
    fun contact(name: String): Contact
    fun dial(number: String)
    fun sms(number: String, text: String)
    fun app(name: String): AppRef
    fun open(app: AppRef)
    fun map(query: String)
    fun torch(on: Boolean)
    fun volume(percent: Int)
    fun battery(): String
}

class AppRef(val label: String, val id: String)

object PhoneTools {
    private val DAYS = linkedMapOf(
        "du" to DayOfWeek.MONDAY, "se" to DayOfWeek.TUESDAY, "ch" to DayOfWeek.WEDNESDAY, "pa" to DayOfWeek.THURSDAY,
        "ju" to DayOfWeek.FRIDAY, "sh" to DayOfWeek.SATURDAY, "ya" to DayOfWeek.SUNDAY,
    )

    fun days(s: String): List<DayOfWeek> = s.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        .map { DAYS[it] ?: throw BadArguments("kunlar: du,se,ch,pa,ju,sh,ya") }.distinct().sorted()

    /**
     * Bu yerdagi amallar SAFE + guarded: yo osongina ortga qaytadi, yo oxirgi tugmani foydalanuvchi
     * telefonning o'z ilovasida bosadi. Suhbatda ishonchsiz matn bo'lsa, hammasi tasdiq so'raydi.
     */
    fun all(phone: Phone, now: () -> LocalDateTime): List<Tool> = listOf(
        Tool(
            "set_alarm", "Budilnik",
            "Eng yaqin shu soatga budilnik qo'yadi yoki hafta kunlari bo'yicha takrorlaydi. Boshqa aniq sana uchun create_event ishlat.",
            Risk.SAFE, guarded = true,
            params = listOf(
                Param("hour", "Soat", ParamType.INTEGER, "0-23", range = 0..23L),
                Param("minute", "Daqiqa", ParamType.INTEGER, "0-59", range = 0..59L),
                Param("label", "Nomi", ParamType.TEXT, "Qisqa nom", required = false, maxLength = 80),
                Param("days", "Takror", ParamType.TEXT, "Takrorlansa kunlar, vergul bilan: du,se,ch,pa,ju,sh,ya", required = false, maxLength = 40),
            ),
            plan = { a ->
                val h = a.integer("hour").toInt()
                val m = a.integer("minute").toInt()
                val d = days(a.textOr("days", ""))
                val label = a.textOr("label", "")
                Plan(
                    listOf("Vaqt" to "%02d:%02d".format(h, m)) + opt("Takror", d.joinToString(", ") { x -> DAYS.entries.first { it.value == x }.key }) + opt("Nomi", label),
                ) {
                    phone.alarm(h, m, label, d)
                    "Soat ilovasiga topshirildi."
                }
            },
        ),
        Tool(
            "set_timer", "Taymer", "Teskari sanoqni boshlaydi.", Risk.SAFE, guarded = true,
            params = listOf(
                Param("seconds", "Soniya", ParamType.INTEGER, "Umumiy soniya", range = 1..86_400L),
                Param("label", "Nomi", ParamType.TEXT, "Qisqa nom", required = false, maxLength = 80),
            ),
            plan = { a ->
                val s = a.integer("seconds").toInt()
                Plan(listOf("Davomiyligi" to duration(s)) + opt("Nomi", a.textOr("label", ""))) {
                    phone.timer(s, a.textOr("label", ""))
                    "Soat ilovasiga topshirildi."
                }
            },
        ),
        Tool(
            "create_event", "Taqvimga yozish",
            "Taqvim ilovasida to'ldirilgan tadbirni ochadi. Saqlashni foydalanuvchi o'zi bosadi.",
            Risk.SAFE, guarded = true,
            params = listOf(
                Param("title", "Nomi", ParamType.TEXT, "Tadbir nomi", maxLength = 200),
                Param("start", "Boshlanishi", ParamType.TEXT, "Mahalliy vaqt: YYYY-MM-DDTHH:MM", maxLength = 16),
                Param("minutes", "Daqiqa", ParamType.INTEGER, "Davomiyligi, odatda 60", required = false, range = 5..10_080L),
                Param("place", "Joyi", ParamType.TEXT, "Manzil", required = false, maxLength = 200),
                Param("notes", "Izoh", ParamType.TEXT, "Izoh", required = false, maxLength = 1000),
            ),
            plan = { a ->
                val start = try {
                    LocalDateTime.parse(a.text("start"))
                } catch (e: DateTimeException) {
                    throw BadArguments("start: YYYY-MM-DDTHH:MM kutilgan")
                }
                if (start.isBefore(now().minusDays(1)) || start.isAfter(now().plusYears(10))) throw BadArguments("start: sana noto'g'ri (o'tib ketgan yoki juda uzoq)")
                val min = if (a.has("minutes")) a.integer("minutes").toInt() else 60
                Plan(
                    listOf("Nomi" to a.text("title"), "Vaqti" to a.text("start").replace('T', ' '), "Davomiyligi" to duration(min * 60)) +
                        opt("Joyi", a.textOr("place", "")) + opt("Izoh", a.textOr("notes", "")),
                ) {
                    phone.event(a.text("title"), start, min, a.textOr("place", ""), a.textOr("notes", ""))
                    "Taqvim oynasi ochiladi; foydalanuvchi \"Saqlash\"ni bosishi kerak."
                }
            },
        ),
        Tool(
            "call", "Qo'ng'iroq",
            "Raqam terish oynasini ochadi. Qo'ng'iroq tugmasini foydalanuvchi o'zi bosadi.",
            Risk.SAFE, guarded = true,
            params = listOf(who()),
            plan = { a ->
                val c = target(phone, a.text("who"))
                Plan(listOf("Kimga" to c.name, "Raqam" to c.number)) {
                    phone.dial(c.number)
                    "Raqam terish oynasi ochiladi; foydalanuvchi qo'ng'iroq tugmasini bosishi kerak."
                }
            },
        ),
        Tool(
            "send_sms", "SMS yozish",
            "SMS ilovasida tayyor matnni ochadi. Yuborishni foydalanuvchi o'zi bosadi.",
            Risk.SAFE, guarded = true,
            params = listOf(who(), Param("text", "Matn", ParamType.TEXT, "Xabar, foydalanuvchi aytgan mazmunda", maxLength = 1000)),
            plan = { a ->
                val c = target(phone, a.text("who"))
                Plan(listOf("Kimga" to c.name, "Raqam" to c.number, "Matn" to a.text("text"))) {
                    phone.sms(c.number, a.text("text"))
                    "SMS oynasi ochiladi; foydalanuvchi yuborish tugmasini bosishi kerak."
                }
            },
        ),
        Tool(
            "open_app", "Ilova ochish", "Telefondagi ilovani nomi bo'yicha ochadi.", Risk.SAFE, guarded = true,
            params = listOf(Param("name", "Ilova", ParamType.TEXT, "Ilova nomi", maxLength = 60)),
            plan = { a ->
                val r = phone.app(a.text("name"))
                Plan(listOf("Ilova" to r.label)) {
                    phone.open(r)
                    "Ilova ochiladi."
                }
            },
        ),
        Tool(
            "open_map", "Xarita", "Joy yoki manzilni xarita ilovasida ochadi.", Risk.SAFE, guarded = true,
            params = listOf(Param("query", "Qidiruv", ParamType.TEXT, "Joy nomi yoki manzil", maxLength = 200)),
        ) { a -> phone.map(a.text("query")); "Xarita ochiladi." },
        Tool(
            "flashlight", "Chiroq", "Telefon chirog'ini yoqadi yoki o'chiradi.", Risk.SAFE, guarded = true,
            params = listOf(Param("on", "Yoqish", ParamType.BOOLEAN, "true: yoqish, false: o'chirish")),
        ) { a -> phone.torch(a.boolean("on")); if (a.boolean("on")) "Yoqildi." else "O'chirildi." },
        Tool(
            "set_volume", "Media ovozi", "Musiqa va video ovozini belgilaydi.", Risk.SAFE, guarded = true,
            params = listOf(Param("percent", "Foiz", ParamType.INTEGER, "0-100", range = 0..100L)),
        ) { a -> phone.volume(a.integer("percent").toInt()); "Ovoz ${a.integer("percent")}% qilindi." },
        Tool("battery", "Batareya", "Batareya foizi va quvvatlanish holati.", Risk.SAFE) { phone.battery() },
    )

    private fun who() = Param("who", "Kimga", ParamType.TEXT, "Kontakt ismi qo'shimchasiz (\"onamga\" emas, \"Onam\") yoki raqam", maxLength = 80)

    private fun target(phone: Phone, who: String): Contact {
        if (!Number.looksLike(who)) {
            val c = phone.contact(who)
            return Contact(c.name, Number.clean(c.number) ?: throw Refused("bu kontaktning raqami yaroqsiz."))
        }
        val n = Number.clean(who) ?: throw BadArguments("who: raqam noto'g'ri (* va # mumkin emas)")
        return Contact(n, n)
    }

    private fun opt(label: String, v: String) = if (v.isBlank()) emptyList() else listOf(label to v)

    fun duration(s: Int): String = listOf(s / 86_400 to "kun", s % 86_400 / 3600 to "soat", s % 3600 / 60 to "daqiqa", s % 60 to "soniya")
        .filter { it.first > 0 }.joinToString(" ") { "${it.first} ${it.second}" }
}
