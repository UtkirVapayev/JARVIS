package uz.jarvis.core

class ToolCall(val id: String?, val name: String, val args: Map<String, Any?>)

/** Model javobi. [content] o'zgartirilmay saqlanadi: ichida thoughtSignature bo'lishi mumkin. */
class Reply(val content: Map<String, Any?>, val text: String, val calls: List<ToolCall>)

class ModelException(message: String) : Exception(message)

fun interface Model {
    fun send(requestJson: String): String
}

/** generateContent so'rovi va javobi. Tarmoq bu yerda yo'q, shuning uchun to'liq sinaladi. */
object Gemini {
    private val MODEL = Regex("[a-z0-9][a-z0-9.-]{2,60}")
    fun validModel(name: String) = MODEL.matches(name) && ".." !in name

    fun request(system: String, contents: List<Map<String, Any?>>, tools: List<Tool>): String {
        val body = linkedMapOf<String, Any?>(
            "systemInstruction" to mapOf("parts" to listOf(mapOf("text" to system))),
            "contents" to contents,
            "generationConfig" to mapOf("maxOutputTokens" to 8192),
            "store" to false,
        )
        if (tools.isNotEmpty()) body["tools"] = listOf(mapOf("functionDeclarations" to tools.map(::declare)))
        return Json.write(body)
    }

    private fun declare(t: Tool): Map<String, Any?> {
        val m = linkedMapOf<String, Any?>("name" to t.name, "description" to t.description)
        if (t.params.isNotEmpty()) m["parameters"] = mapOf(
            "type" to "OBJECT",
            "properties" to t.params.associate {
                it.name to mapOf(
                    "type" to when (it.type) {
                        ParamType.TEXT -> "STRING"
                        ParamType.INTEGER -> "INTEGER"
                        ParamType.BOOLEAN -> "BOOLEAN"
                    },
                    "description" to it.description,
                )
            },
            "required" to t.params.filter { it.required }.map { it.name },
        )
        return m
    }

    fun userText(text: String): Map<String, Any?> =
        mapOf("role" to "user", "parts" to listOf(mapOf("text" to text)))

    fun toolResults(results: List<Pair<ToolCall, String>>): Map<String, Any?> = mapOf(
        "role" to "user",
        "parts" to results.map { (c, r) ->
            val f = linkedMapOf<String, Any?>("name" to c.name, "response" to mapOf("result" to r))
            if (c.id != null) f["id"] = c.id
            mapOf("functionResponse" to f)
        },
    )

    fun isUserTurn(c: Map<String, Any?>): Boolean =
        c["role"] == "user" && (c["parts"] as? List<*>)?.any { (it as? Map<*, *>)?.containsKey("text") == true } == true

    @Suppress("UNCHECKED_CAST")
    fun parse(json: String): Reply {
        val root = try {
            Json.parseObject(json)
        } catch (e: JsonException) {
            throw ModelException("Server javobini o'qib bo'lmadi.")
        }
        val cand = (root["candidates"] as? List<*>)?.firstOrNull() as? Map<String, Any?>
        if (cand == null) {
            val why = (root["promptFeedback"] as? Map<*, *>)?.get("blockReason") as? String
            throw ModelException(if (why != null) "Gemini bu so'rovni rad etdi (${Safe.oneLine(why, 40)})." else "Gemini bo'sh javob qaytardi.")
        }
        val content = cand["content"] as? Map<String, Any?>
        val parts = (content?.get("parts") as? List<*>)?.mapNotNull { it as? Map<String, Any?> }.orEmpty()
        if (content == null || parts.isEmpty()) {
            val why = Safe.oneLine(cand["finishReason"] as? String ?: "noma'lum", 40)
            throw ModelException("Gemini javob bermadi (sabab: $why).")
        }
        val text = parts.filter { it["thought"] != true }.mapNotNull { it["text"] as? String }.joinToString("")
        val calls = parts.mapNotNull { it["functionCall"] as? Map<String, Any?> }.map {
            ToolCall(
                it["id"] as? String,
                it["name"] as? String ?: throw ModelException("Gemini nomsiz amal so'radi."),
                it["args"] as? Map<String, Any?> ?: emptyMap(),
            )
        }
        return Reply(if (content["role"] == null) content + ("role" to "model") else content, text, calls)
    }
}
