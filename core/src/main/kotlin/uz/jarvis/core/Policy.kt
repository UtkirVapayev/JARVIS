package uz.jarvis.core

enum class Decision { ALLOW, CONFIRM, BIOMETRIC }

/**
 * Yagona ruxsat nuqtasi. Model bu yerga faqat so'rov yuboradi; "tasdiqlandi" degan
 * parametr yo'q va bo'lmaydi.
 */
object Policy {
    /**
     * @param tainted suhbatda ishonchsiz (boshqa ilovadan kelgan) matn bormi. Bo'lsa,
     *   model aldangan bo'lishi mumkin deb hisoblanadi va talab bir pog'ona ko'tariladi.
     */
    fun decide(tool: Tool, tainted: Boolean): Decision = when (tool.risk) {
        Risk.CRITICAL -> Decision.BIOMETRIC
        Risk.CONFIRM -> if (tainted) Decision.BIOMETRIC else Decision.CONFIRM
        Risk.SAFE -> if (tainted && tool.readsPrivate) Decision.CONFIRM else Decision.ALLOW
    }
}

/** Foydalanuvchiga ko'rsatiladigan aniq taklif. */
class Proposal(
    val title: String,
    /** (yorliq, qiymat): bajariladigan qiymatning o'zi, to'liq. */
    val details: List<Pair<String, String>>,
    val decision: Decision,
    val tainted: Boolean,
)

/** Tasdiqni faqat interfeys beradi. Javob bo'lmasa, vaqt o'tsa yoki xato bo'lsa: false. */
fun interface Approver {
    fun approve(p: Proposal): Boolean
}
