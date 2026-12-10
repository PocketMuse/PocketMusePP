package pocketmuse.harness

import kotlinx.serialization.json.*

internal fun schemaParameters(tool: JsonElement) = tool.jsonObject.getValue("function").jsonObject.getValue("parameters")

// Parse flat JSON members in order so duplicate keys cannot be silently overwritten by JsonObject.
private val stringToken = """\"(?:[^\"\\\x00-\x1f]++|\\(?:["\\/bfnrt]|u[0-9a-fA-F]{4}))*+\""""
private val numberToken = """-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?"""
private val member = Regex("""[ \t\r\n]*($stringToken)[ \t\r\n]*:[ \t\r\n]*($stringToken|$numberToken)[ \t\r\n]*([,}])""")

internal fun plannerCall(output: String, mode: Mode, json: Boolean): Call {
    if (!json) return requireNotNull(ToolCallParser.parse(output)) { "Expected official tool call" }
    val text = output.trim()
    require(text.startsWith('{')) { "Expected JSON object" }
    var pos = 1
    val args = mutableMapOf<String, String>()
    while (true) {
        val match = requireNotNull(member.matchAt(text, pos)) { "Invalid planner JSON" }
        val key = Json.decodeFromString<String>(match.groupValues[1])
        val value = Json.parseToJsonElement(match.groupValues[2]).jsonPrimitive
        require((key == "prompt") == value.isString) { "Invalid JSON parameter type" }
        require(args.put(key, value.content) == null) { "Duplicate parameter" }
        pos = match.range.last + 1
        if (match.groupValues[3] == "}") break
    }
    require(pos == text.length) { "Trailing planner output" }
    return Call(mode.tool, args)
}

// Reject adjacent repeated clause blocks, or a whole undelimited prompt made of a repeated word block.
internal fun hasRepeatedClause(prompt: String): Boolean {
    val normalized = prompt.trim().lowercase()
    val clauses = normalized.split(Regex("""[.!?。\n,]+""")).map { it.trim() }.filter { it.isNotEmpty() }
    for (start in clauses.indices) for (width in 1..(clauses.size - start) / 2) {
        if ((0 until width).all { clauses[start + it] == clauses[start + width + it] }) return true
    }
    val words = normalized.split(Regex("""\s+"""))
    return (1..words.size / 2).any { width -> words.size % width == 0 &&
        (width until words.size).all { words[it] == words[it % width] } }
}
