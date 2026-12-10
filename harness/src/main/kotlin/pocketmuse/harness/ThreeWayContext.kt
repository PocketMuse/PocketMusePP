package pocketmuse.harness

import kotlinx.serialization.json.*

private val noImageTools = JsonArray(emptyList())
private const val classification = """Choose the action requested NOW. 마지막 사용자 요청을 분류하세요.
CHAT = answer in words. Includes conversation, questions about a picture, clarification and unavailable actions.
GENERATE = draw a separate new picture / 새로운 그림을 만들어 줘.
EDIT = change the latest available picture / 직전 그림을 수정해 줘.
Questions about what you see are CHAT. Unclear requests, missing edit sources and older targets need a text reply.
Return one uppercase label."""

internal fun threeWayRouter(recent: List<TextMessage>, hasLatest: Boolean): Context {
    val available = if (hasLatest) "A latest picture exists." else "No latest picture."
    val question = "Classify this request: " + JsonPrimitive(recent.last().text) +
        "\n$available\nWhich action does the user want: CHAT, GENERATE, or EDIT? Answer with one label."
    return Context(classification, noImageTools, recent.dropLast(1) + TextMessage(Role.User, question), null, Stage.Router)
}

internal fun multimodalContext(text: List<TextMessage>, pixels: ByteArray?, missingEdit: Boolean): Context {
    val evidence = when {
        missingEdit -> "The latest image cannot be edited. Explain that the source is unavailable."
        pixels == null -> "No image is attached. If asked about visible details, explain that you cannot inspect them."
        else -> "For a question about the picture, inspect the attached pixels. A requested drawing may differ from the result."
    }
    val system = """Answer the last request briefly and naturally in the user's language. Use relevant conversation facts.
For unrelated questions, answer the question without discussing the picture. Ask for the missing detail if unclear.
Only the latest image can be inspected or edited. Do not claim to have performed an action. $evidence"""
    return Context(system, noImageTools, text.takeLast(9), pixels, Stage.Multimodal)
}

internal fun imagePlannerContext(text: List<TextMessage>, mode: Mode, latest: ImageMessage?, policy: ExecutionPolicy,
    separateFields: Boolean): Context {
    val edit = mode == Mode.Img2Img
    val task = if (edit) """Only change the latest available image. If an older picture is requested, explain the limitation.
Describe the finished image in English. Replace the old attribute with the requested one.
Preserve unaffected subjects, setting, composition and style. Do not include conflicting old and new attributes or editing instructions."""
        else """Only draw an explicitly requested new image. Write a complete English visual prompt.
For a separate new subject do not borrow unrelated details or style from previous pictures."""
    val system = """$task
Preserve the requested visual details and allowed parameters. Use the supplied function once if the request is executable.
If the target or change is unclear, the action is unsupported, or this is the wrong tool, answer in words instead.
Ask one brief question or explain the limitation in the user's language. Never guess a subject or substitute an allowed value."""
    val recent = text.takeLast(3)
    val turns = if (!edit) recent else {
        val previous = requireNotNull(latest).metadata
        if (separateFields) recent.dropLast(1) + TextMessage(Role.User, buildJsonObject {
            put("previous_visual_prompt", previous.prompt)
            put("previous_steps", previous.steps)
            put("current_edit_request", recent.last().text)
        }.toString()) else withReference(recent, "Previous visual prompt: ${previous.prompt}\nPrevious steps: ${previous.steps}")
    }
    return Context(system, policy.tools(true, mode), turns, null, if (edit) Stage.Edit else Stage.Generate)
}
