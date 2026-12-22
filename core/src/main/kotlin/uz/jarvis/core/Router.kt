package uz.jarvis.core

/** Server 200 dan boshqa javob berdi. [reason]: Google'ning qisqa sababi, masalan API_KEY_INVALID. */
class HttpFailure(val code: Int, val reason: String? = null) : Exception("HTTP $code")

/**
 * Google serveri band bo'lganda taslim bo'lmaydi: kutib qayta urinadi, keyin zaxira modelga o'tadi.
 * Band model ikki daqiqa navbat oxiriga suriladi, har savolda qaytadan kutilmaydi.
 */
class Router(
    private val spare: List<String>,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val sleep: (Long) -> Unit = Thread::sleep,
    private val jitter: () -> Double = { Math.random() },
) {
    val models: List<String> get() = spare
    private val busyUntil = HashMap<String, Long>()

    @Synchronized
    private fun order(first: String): List<String> {
        val all = (listOf(first) + spare).distinct()
        val (busy, free) = all.partition { (busyUntil[it] ?: 0) > now() }
        return free + busy
    }

    @Synchronized
    private fun mark(model: String, ok: Boolean) {
        if (ok) busyUntil.remove(model) else busyUntil[model] = now() + BUSY_MS
    }

    /** @param waiting har qayta urinishdan oldin chaqiriladi; istisno otsa, urinish to'xtaydi. */
    fun run(first: String, request: String, waiting: () -> Unit = {}, call: (String, String) -> String): String {
        val models = order(first)
        // Birinchi modelga ikki marta, qolganlariga bir martadan, oxirida yana birinchisiga.
        val steps = listOf(models[0]) + models + models[0]
        val dead = HashSet<String>()
        var failure: HttpFailure? = null
        var retries = 0
        var body = request
        for (m in steps) {
            if (m in dead) continue
            if (failure != null) {
                waiting()
                if (failure.code != 429) sleep((minOf(4000L, 1000L shl retries) * (1 + .3 * jitter())).toLong())
                retries++
            }
            try {
                return attempt(m, body, call).also { mark(m, true) }
            } catch (e: HttpFailure) {
                when {
                    e.code == 429 -> {
                        // Limit har model uchun alohida: boshqasi ishlashi mumkin.
                        mark(m, false)
                        dead += m
                        if (failure == null) failure = e
                    }
                    e.code == 408 || e.code in 500..599 -> {
                        mark(m, false)
                        failure = e
                    }
                    // Zaxira modelning o'z muammosi asosiy sababni yashirmasin.
                    m != first && failure != null -> dead += m
                    else -> throw e
                }
            }
        }
        throw failure!!
    }

    /** Boshqa model qo'ygan imzo rad etilsa, tarix imzosiz bir marta qayta yuboriladi. */
    private fun attempt(model: String, body: String, call: (String, String) -> String): String = try {
        call(model, body)
    } catch (e: HttpFailure) {
        if (e.code != 400 || e.reason == BAD_KEY || SIGNATURE !in body) throw e
        call(model, Json.write(strip(Json.parse(body))))
    }

    private fun strip(v: Any?): Any? = when (v) {
        is Map<*, *> -> v.filterKeys { it != SIGNATURE }.mapValues { strip(it.value) }
        is List<*> -> v.map(::strip)
        else -> v
    }

    companion object {
        const val BUSY_MS = 120_000L
        const val BAD_KEY = "API_KEY_INVALID"
        private const val SIGNATURE = "thoughtSignature"

        val text = Router(listOf("gemini-3.6-flash", "gemini-3.5-flash-lite"))
        val speech = Router(listOf("gemini-3.8-flash-tts"))

        /** Xato javobidan faqat sabab kodi olinadi. */
        fun reason(json: String): String? = runCatching {
            val e = Json.parseObject(json)["error"] as Map<*, *>
            ((e["details"] as? List<*>)?.firstNotNullOfOrNull { (it as? Map<*, *>)?.get("reason") as? String } ?: e["status"] as? String)
                ?.takeIf { it.matches(Regex("[A-Z_]{2,60}")) }
        }.getOrNull()

        fun explain(e: HttpFailure, model: String): String = when {
            e.reason == BAD_KEY -> "Gemini kaliti yaroqsiz. Sozlamalarda uni qayta, to'liq nusxalab kiriting."
            e.code == 400 -> "Gemini so'rovni qabul qilmadi (400${e.reason?.let { ", $it" } ?: ""}). Kalit yoki model nomini Sozlamalarda tekshiring."
            e.code == 401 || e.code == 403 -> "Gemini kaliti rad etildi (${e.code}). Sozlamalarda kalitni yangilang."
            e.code == 404 -> "\"$model\" modeli topilmadi. Sozlamalarda boshqa model yozing."
            e.code == 429 -> "Gemini limiti tugadi, zaxira modellar ham javob bermadi. Birozdan keyin qayta urinib ko'ring."
            e.code == 408 || e.code in 500..599 -> "Google serverlari hozir band (${e.code}). Bir necha marta va zaxira modellarda ham urinib ko'rdim. Bir-ikki daqiqadan keyin qayta yuboring."
            else -> "Kutilmagan javob (${e.code})."
        }
    }
}
