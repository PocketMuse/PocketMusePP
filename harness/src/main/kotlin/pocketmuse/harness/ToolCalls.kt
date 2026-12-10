package pocketmuse.harness

import kotlinx.serialization.json.*

internal data class Call(val name: String, val args: Map<String, String>)

internal object ToolCallParser {
    private val reserved = Regex("""</?(?:tool_call|function|parameter)\b""", RegexOption.IGNORE_CASE)
    private val envelope = Regex("""<tool_call>\s*<function=(\w+)>\s*([\s\S]*?)\s*</function>\s*</tool_call>""")
    private val field = Regex("""<parameter=(\w+)>([^<>]*)</parameter>\s*""")

    private val tags = listOf("<tool_call>", "</tool_call>", "<function=", "</function>", "<parameter=", "</parameter>")
    internal fun hasMarkup(text: String): Boolean {
        if (reserved.containsMatchIn(text)) return true
        val i = text.lastIndexOf('<')
        if (i < 0) return false
        val tail = text.substring(i).trimEnd()
        return (tail.length > 1 || text.trim() == "<") && tags.any { it.startsWith(tail, ignoreCase = true) }
    }

    /** Null is plain chat. Reserved markup must form exactly one complete standalone call. */
    fun parse(output: String, rejectPartialTags: Boolean = false): Call? {
        val text = output.trim()
        require(text.isNotEmpty()) { "Empty response" }
        val marked = if (rejectPartialTags) hasMarkup(text) else reserved.containsMatchIn(text) ||
            (text.startsWith('<') && "<tool_call>".startsWith(text))
        if (!marked) return null
        val match = requireNotNull(envelope.matchEntire(text)) { "Malformed or multiple tool calls" }
        val (name, body) = match.destructured
        val args = mutableMapOf<String, String>()
        var pos = 0
        while (pos < body.length) {
            val arg = requireNotNull(field.matchAt(body, pos)) { "Invalid parameter markup" }
            require(args.put(arg.groupValues[1], arg.groupValues[2].trim()) == null) { "Duplicate parameter" }
            pos = arg.range.last + 1
        }
        return Call(name, args)
    }
}

/** Both the model's tool descriptions and runtime validation use these allowed values. */
class ExecutionPolicy(strengths: Set<Double> = setOf(0.5, 0.85, 0.9)) {
    private val strengths = strengths.toSet().also { require(it.isNotEmpty() && it.all { s -> s > 0 && s <= 1 }) }
    private val steps = setOf(4, 6, 8)

    internal fun instructions(editable: Boolean) = buildString {
        append("You are PocketMuse. For explicit drawing requests use the image tool. Prefer 4 steps. ")
        append("For chat, descriptions and questions, reply in the user's language with text only. If the subject or requested change is unclear, ask a short question. Never invent a subject. ")
        append(if (editable) "Only the latest image is available for edits. Decline requests for an older image. For edits prefer the previous steps." else "There is no image to edit.")
        append(" Never substitute a new image for an unavailable edit. More steps need not improve quality. Output a tool call without surrounding prose.")
    }

    internal fun tools(editable: Boolean, only: Mode? = null): JsonArray = buildJsonArray {
        for (mode in Mode.entries) {
            if (only != null && only != mode) continue
            if (!editable && mode == Mode.Img2Img) continue
            val edit = mode == Mode.Img2Img
            addJsonObject {
                put("type", "function")
                putJsonObject("function") {
                    put("name", mode.tool)
                    put("description", if (edit) "Modify the latest image when requested." else "Draw a new image when explicitly requested.")
                    putJsonObject("parameters") {
                        put("type", "object")
                        putJsonObject("properties") {
                            putJsonObject("prompt") {
                                put("type", "string")
                                put("description", if (edit) "Complete English visual prompt describing changes and preserved details" else "English visual prompt preserving the requested scene and style")
                            }
                            putJsonObject("steps") {
                                put("type", "integer")
                                putJsonArray("enum") { steps.forEach { add(it) } }
                            }
                            if (edit) putJsonObject("strength") {
                                put("type", "number")
                                putJsonArray("enum") { strengths.forEach { add(it) } }
                            }
                        }
                        putJsonArray("required") { add("prompt"); add("steps"); if (edit) add("strength") }
                        put("additionalProperties", false)
                    }
                }
            }
        }
    }
    internal fun validate(call: Call, seed: UInt, source: ByteArray?): ImageRequest {
        val mode = requireNotNull(Mode.entries.find { it.tool == call.name }) { "Unknown tool" }
        val edit = mode == Mode.Img2Img
        require(!edit || source != null) { "Latest image unavailable" }
        require(call.args.keys == if (edit) setOf("prompt", "steps", "strength") else setOf("prompt", "steps")) { "Unexpected or missing parameters" }
        val prompt = call.args.getValue("prompt")
        require(prompt.any { it in 'A'..'Z' || it in 'a'..'z' }) { "Expected an English visual description" }
        require(prompt.isNotBlank() && prompt.encodeToByteArray().size <= 16384 && '\u0000' !in prompt) { "Invalid prompt" }
        val count = requireNotNull(call.args.getValue("steps").toIntOrNull()?.takeIf { it in steps }) { "Invalid steps" }
        val strength = if (edit) {
            val value = call.args.getValue("strength").toBigDecimalOrNull()
            requireNotNull(strengths.find { value?.compareTo(it.toBigDecimal()) == 0 }) { "Invalid strength" }
        } else null
        return ImageRequest(mode, prompt, count, strength, seed, source.takeIf { edit })
    }
}
