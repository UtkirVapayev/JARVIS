package uz.jarvis.core

/** Bir suhbat holati. [tainted] faqat suhbat tozalanganda tushadi. */
class Conversation(
    val contents: List<Map<String, Any?>> = emptyList(),
    val tainted: Boolean = false,
) {
    fun toJson(): String = Json.write(mapOf("contents" to contents, "tainted" to tainted))

    companion object {
        @Suppress("UNCHECKED_CAST")
        fun fromJson(s: String): Conversation {
            val m = Json.parseObject(s)
            return Conversation(
                (m["contents"] as? List<*>).orEmpty().map { it as Map<String, Any?> },
                // Maydon yo'q bo'lsa, ehtiyotkor tomon tanlanadi.
                m["tainted"] as? Boolean ?: true,
            )
        }
    }
}

enum class Outcome { DONE, DENIED, REJECTED, FAILED }

class AuditEntry(val tool: String, val title: String, val decision: Decision?, val outcome: Outcome, val detail: String = "")

class TurnResult(val conversation: Conversation, val text: String)

class Cancelled : Exception("to'xtatildi")

/** Model -> siyosat -> (tasdiq) -> amal sikli. */
class Agent(
    private val model: Model,
    private val tools: ToolRegistry,
    private val approver: Approver,
    private val system: () -> String,
    private val audit: (AuditEntry) -> Unit = {},
    private val cancelled: () -> Boolean = { false },
) {
    fun turn(before: Conversation, userText: String, shared: String? = null): TurnResult {
        val tainted = before.tainted || shared != null
        val message = if (shared == null) userText else userText + "\n\n" + Safe.wrapUntrusted("boshqa ilova", shared)
        var contents = trim(before.contents) + Gemini.userText(message)
        var calls = 0

        repeat(MAX_STEPS) {
            check()
            val reply = Gemini.parse(model.send(Gemini.request(system(), contents, tools.all)))
            check()
            contents = contents + reply.content
            if (reply.calls.isEmpty()) {
                return TurnResult(Conversation(contents, tainted), reply.text.ifBlank { "(bo'sh javob)" })
            }
            val results = reply.calls.map { c ->
                calls++
                c to if (calls > MAX_CALLS) {
                    audit(AuditEntry(Safe.oneLine(c.name, 40), "Chegara", null, Outcome.REJECTED))
                    "RAD ETILDI: bir so'rovda amallar soni chegaradan oshdi."
                } else execute(c, tainted)
            }
            contents = contents + Gemini.toolResults(results)
        }
        throw ModelException("Vazifa juda ko'p qadam talab qildi, to'xtatildi.")
    }

    /** Oflayn tushunilgan buyruq: modelsiz, lekin o'sha siyosat va tasdiq orqali. */
    fun offline(before: Conversation, userText: String, u: Understood): TurnResult {
        val text = when (u) {
            is Understood.Say -> u.text
            is Understood.Command -> Brain.answer(u.call.name, execute(u.call, before.tainted))
        }
        check()
        val said = mapOf("role" to "model", "parts" to listOf(mapOf("text" to text)))
        return TurnResult(Conversation(trim(before.contents) + Gemini.userText(userText) + said, before.tainted), text)
    }

    private fun execute(c: ToolCall, tainted: Boolean): String {
        val tool = tools[c.name]
        if (tool == null) {
            audit(AuditEntry(Safe.oneLine(c.name, 40), "Noma'lum amal", null, Outcome.REJECTED))
            return "RAD ETILDI: bunday amal yo'q."
        }
        val args = try {
            tools.validate(tool, c.args)
        } catch (e: BadArguments) {
            audit(AuditEntry(tool.name, tool.title, null, Outcome.REJECTED))
            return "RAD ETILDI: ${e.message}"
        }
        val decision = Policy.decide(tool, tainted)
        fun note(o: Outcome, detail: String = "") = audit(AuditEntry(tool.name, tool.title, decision, o, detail))
        val plan = try {
            tool.plan?.invoke(args) ?: Plan(
                tool.params.filter { args.has(it.name) }.map { it.label to args.raw(it.name).toString() } + tool.preview(args),
            ) { tool.run(args) }
        } catch (e: BadArguments) {
            note(Outcome.REJECTED)
            return "RAD ETILDI: ${e.message}"
        } catch (e: Refused) {
            note(Outcome.FAILED, e.message.orEmpty())
            return "BAJARILMADI: ${e.message}"
        } catch (e: Exception) {
            note(Outcome.FAILED)
            return "XATO: amalni tayyorlab bo'lmadi."
        }
        check()
        val shown = plan.details.map { it.first to Safe.visible(it.second) }
        if (decision != Decision.ALLOW) {
            val ok = try {
                approver.approve(Proposal(tool.title, shown, decision, tainted))
            } catch (e: Exception) {
                false
            }
            check()
            if (!ok) {
                note(Outcome.DENIED)
                return "BAJARILMADI: foydalanuvchi tasdiqlamadi. Qayta urinma."
            }
        }
        check()
        return try {
            plan.run().also { note(Outcome.DONE, shown.joinToString(", ") { d -> Safe.oneLine(d.second, 40) }) }
        } catch (e: Refused) {
            note(Outcome.FAILED, e.message.orEmpty())
            "BAJARILMADI: ${e.message}"
        } catch (e: Exception) {
            note(Outcome.FAILED)
            "XATO: amal bajarilmadi (${e.javaClass.simpleName})."
        }
    }

    private fun check() {
        if (cancelled()) throw Cancelled()
    }

    companion object {
        const val MAX_STEPS = 6
        const val MAX_CALLS = 8
        const val MAX_HISTORY_CHARS = 60_000

        /** Eski turlarni butunligicha tashlaydi: functionCall javobsiz qolmaydi. */
        fun trim(contents: List<Map<String, Any?>>, max: Int = MAX_HISTORY_CHARS): List<Map<String, Any?>> {
            val sizes = contents.map { Json.write(it).length }
            var total = sizes.sum()
            var from = 0
            while (total > max && from < contents.size) {
                do {
                    total -= sizes[from++]
                } while (from < contents.size && !Gemini.isUserTurn(contents[from]))
            }
            return contents.subList(from, contents.size).toList()
        }
    }
}
