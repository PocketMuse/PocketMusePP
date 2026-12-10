package pocketmuse.harness

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

private const val router = """Classify the last user message. Reply with exactly one label.
CHAT = conversation, general knowledge or advice.
VISION = answer a question about what is visible in the latest picture.
GENERATE = create a new picture, including a new subject after a previous picture.
EDIT = change the latest picture.
CLARIFY = unclear task, missing picture for an edit, or request targeting an older picture.
Classify the requested action. Mentioning art or a subject does not request an image."""

private const val examples = """Choose the action requested NOW. 마지막 요청의 동작을 분류하세요.
GENERATE: make a new drawing / 새로 그리기. "달 표면을 묘사한 삽화를 만들어 줘" => GENERATE
EDIT: change the latest drawing / 직전 그림 수정. "Replace the moon in this picture with Mars" => EDIT
VISION: look at the picture and answer / 그림을 보고 답하기. "이 그림에서 달은 어디에 있나요?" => VISION
CHAT: talk, explain a concept, or recall a fact / 일반 대화. "달의 위상은 왜 달라져?" => CHAT
CLARIFY: ambiguous task, unavailable edit source, or older picture / 대상 불명확·과거 그림.
Give only the uppercase label for the last message."""

private val demonstrations = listOf(
    Triple(false, "How does ink dry on paper?", LegacyIntent.CHAT),
    Triple(false, "조개껍데기 일러스트를 만들어 주세요.", LegacyIntent.GENERATE),
    Triple(true, "Describe the texture you see in this print.", LegacyIntent.VISION),
    Triple(true, "이 사진에서 컵의 손잡이만 없애줘.", LegacyIntent.EDIT),
    Triple(false, "Remove the handles from this photo.", LegacyIntent.CLARIFY),
    Triple(true, "새 캔버스에 지구본을 그려줘.", LegacyIntent.GENERATE),
    Triple(true, "Change the oldest photo, leave the latest alone.", LegacyIntent.CLARIFY),
).flatMap { (available, request, intent) -> listOf(
    TextMessage(Role.User, classificationInput(available,request)),TextMessage(Role.Assistant,intent.name)) }

private fun classificationInput(available: Boolean, request: String) =
    "Latest picture: ${if (available) "available" else "none"}\nRequest: ${JsonPrimitive(request)}\nIntent?"

internal fun routerContext(config: HarnessConfig, text: List<TextMessage>, latest: ImageMessage?, availability: String): Context {
    val routerPrompt = when (config.routerPrompt) {
        RouterPrompt.Labels, RouterPrompt.Demonstrations -> router
        RouterPrompt.MultipleChoice -> "You classify requests. Read the question and return the name of one category."
        else -> examples
    }
    val recent = withReference(text.takeLast(config.routerTurns), latest?.metadata?.prompt?.takeIf { config.routerTopic })
    val routerTurns = if (config.routerPrompt == RouterPrompt.MultipleChoice) {
        val previous = recent.dropLast(1).joinToString("\n") { "${it.role}: ${JsonPrimitive(it.text)}" }
        listOf(TextMessage(Role.User, """
            |Recent conversation:
            |$previous
            |$availability
            |User request: ${JsonPrimitive(recent.last().text)}
            |
            |Which category describes this request?
            |VISION = inspect or describe what is visible in the current image.
            |EDIT = modify an existing, available image.
            |GENERATE = draw a new picture from words.
            |CLARIFY = unclear request, no image to modify, or a different old image is required.
            |CHAT = answer a general question or have a conversation.
            |Category (one word):
        """.trimMargin()))
    } else if (config.routerPrompt == RouterPrompt.Demonstrations) {
        val previous = recent.dropLast(1).joinToString("\n") { "${it.role}: ${JsonPrimitive(it.text)}" }
        demonstrations + TextMessage(Role.User,
            (if (previous.isEmpty()) "" else "Recent conversation:\n$previous\n") +
                classificationInput(latest != null, recent.last().text))
    } else if (config.routerPrompt == RouterPrompt.ClassificationQuestion) recent.dropLast(1) +
        TextMessage(Role.User, "Classify this request: " + JsonPrimitive(recent.last().text) +
            "\n$availability\nWhich action does the user want: CHAT, VISION, GENERATE, EDIT, or CLARIFY? Answer with one label.")
        else recent
    return Context("$routerPrompt\n$availability", JsonArray(emptyList()),
        routerTurns, null, Stage.Router)
}

internal fun withReference(turns: List<TextMessage>, reference: String?): List<TextMessage> =
    if (reference == null) turns else turns.dropLast(1) +
        TextMessage(Role.Assistant, reference) + turns.last()
