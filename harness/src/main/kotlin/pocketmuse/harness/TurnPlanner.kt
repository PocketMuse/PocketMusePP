package pocketmuse.harness

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonArray

enum class Stage(val limit: Int) { Flat(384), Router(32), Chat(2048), Vision(1024), Generate(512), Edit(512), Clarify(256) }
enum class Sampling { Greedy, Package, Tuned }
enum class Architecture { Flat, FlatRevised, Hierarchical }
enum class RouterPrompt { Labels, Examples, ClassificationQuestion, Demonstrations, MultipleChoice }
internal enum class Intent { CHAT, VISION, GENERATE, EDIT, CLARIFY }

/** Per-request inference settings. History counts include the current user message. */
data class HarnessConfig(
    val architecture: Architecture = Architecture.Hierarchical,
    val routerTurns: Int = 3,
    val handlerTurns: Map<Stage, Int> = emptyMap(),
    val routerTopic: Boolean = false,
    val editPixels: Boolean = false,
    val jsonPlanner: Boolean = false,
    val routerPrompt: RouterPrompt = RouterPrompt.Labels,
    val sampling: Map<Stage, Sampling> = emptyMap(),
    val limits: Map<Stage, Int> = emptyMap(),
) {
    init { require(routerTurns > 0 && limits.values.all { it > 0 } && handlerTurns.values.all { it > 0 }) }
}

internal sealed interface Decision {
    data class Text(val value: String) : Decision
    data class Image(val request: ImageRequest) : Decision
    data object Stopped : Decision
}

private val noTools = JsonArray(emptyList())
private const val revisedFlat = """Answer conversation and general questions in the user's language. Describe a picture only from its pixels. Ask one question when the task is unclear or the edit target is unavailable. Only call an image tool for an explicit request to draw a new picture or change the latest picture. For those requests only, return one tool call with a complete English visual prompt and the required parameters. Preserve details the user wants to keep."""

internal class TurnPlanner(private val language: LanguageEngine, private val policy: ExecutionPolicy,
    private val config: HarnessConfig) {
    /** The current user message must already be the last history entry. No state is committed here. */
    suspend fun decide(c: Conversation, stop: StopSignal): Decision {
        if (config.architecture != Architecture.Hierarchical) {
            val flat = c.context(policy)
            val ctx = if (config.architecture == Architecture.Flat) flat else flat.copy(system = revisedFlat)
            val text = ask(ctx, stop) ?: return Decision.Stopped
            val call = ToolCallParser.parse(text) ?: return Decision.Text(text)
            if (config.architecture == Architecture.FlatRevised)
                require(!hasRepeatedClause(call.args["prompt"].orEmpty())) { "Repeated planner text" }
            return Decision.Image(policy.validate(call, c.seed, flat.image))
        }

        val latest = c.latestImage
        val text = c.history.filterIsInstance<TextMessage>()
        val availability = availability(latest)
        val label = ask(routerContext(config, text, latest, availability), stop)?.trim() ?: return Decision.Stopped
        val intent = requireNotNull(Intent.entries.find { it.name == label }) { "Invalid router label" }
        return handle(c, intent, stop)
    }

    private fun availability(latest: ImageMessage?) = if (latest == null) "No latest picture." else "A latest picture exists."

    /** Also used in explicitly gold-routed handler diagnostics. No image engine is invoked here. */
    internal suspend fun handle(c: Conversation, intent: Intent, stop: StopSignal): Decision {
        val latest = c.latestImage
        val text = c.history.filterIsInstance<TextMessage>()
        val pixels = if (intent == Intent.VISION || intent == Intent.EDIT) latest.pixels() else null
        val unavailable = pixels == null && (intent == Intent.EDIT || intent == Intent.VISION)
        val stage = when {
            unavailable -> Stage.Clarify
            else -> when (intent) {
                Intent.CHAT -> Stage.Chat
                Intent.VISION -> Stage.Vision
                Intent.GENERATE -> Stage.Generate
                Intent.EDIT -> Stage.Edit
                Intent.CLARIFY -> Stage.Clarify
            }
        }
        val mode = when (stage) { Stage.Generate -> Mode.Txt2Img; Stage.Edit -> Mode.Img2Img; else -> null }
        val ctx = handlerContext(stage, mode, text, latest, pixels, unavailable, availability(latest))
        val output = ask(ctx, stop) ?: return Decision.Stopped
        if (mode == null) {
            require(ToolCallParser.parse(output) == null) { "Unexpected responder tool call" }
            return Decision.Text(output)
        }
        val call = plannerCall(output, mode, config.jsonPlanner)
        require(call.name == mode.tool) { "Unexpected planner tool" }
        require(!hasRepeatedClause(call.args["prompt"].orEmpty())) { "Repeated planner text" }
        return Decision.Image(policy.validate(call, c.seed, pixels))
    }

    private suspend fun ask(ctx: Context, stop: StopSignal): String? {
        currentCoroutineContext().ensureActive()
        if (stop.cancelled) return null
        val reply = language.respond(ctx.copy(limit = config.limits[ctx.stage] ?: ctx.stage.limit,
            sampling = config.sampling[ctx.stage] ?: Sampling.Greedy), stop)
        currentCoroutineContext().ensureActive()
        if (stop.cancelled || reply.finish == Finish.Cancelled) return null
        require(reply.finish == Finish.Stop) { "Model reached output limit" }
        return reply.text
    }

    private fun handlerContext(stage: Stage, mode: Mode?, text: List<TextMessage>, latest: ImageMessage?,
        pixels: ByteArray?, unavailable: Boolean, availability: String): Context {
        val system = when (stage) {
            Stage.Chat -> "Answer the last user message briefly and naturally in the user's language. Use relevant conversation facts."
            Stage.Vision -> "Answer the last question in the user's language using the attached image as evidence. Describe only visible details."
            Stage.Clarify -> if (unavailable) "Tell the user briefly in their language that the latest image is unavailable for analysis or editing."
                else "Ask one short clarification in the user's language, or explain that only the latest available picture can be inspected or changed. $availability"
            Stage.Generate, Stage.Edit -> buildString {
                append(if (stage == Stage.Edit) "Revise the previous visual prompt. Include both the requested change and unchanged subjects, composition and style. "
                    else "Compose a visual prompt for the new picture requested in the last message. ")
                append("Translate all requested visual details into English. Preserve counts, colors and style. Choose steps from the allowed values. ")
                if (config.jsonPlanner) {
                    append("Return only a JSON object. Use a string prompt and numeric steps")
                    if (mode == Mode.Img2Img) append(" and numeric strength")
                    append(". Allowed parameter schema: ")
                    append(policy.tools(true, mode).single().let { schemaParameters(it) })
                } else append("Call the supplied function exactly once with a complete English prompt.")
            }
            else -> error("Not a handler")
        }
        val history = text.takeLast(config.handlerTurns[stage] ?: when (stage) {
            Stage.Chat -> 9
            Stage.Vision, Stage.Edit -> 1
            else -> 3
        })
        val reference = if (stage == Stage.Edit) "Previous visual prompt: ${latest!!.metadata.prompt}\nPrevious steps: ${latest.metadata.steps}" else null
        return Context(system, if (mode == null || config.jsonPlanner) noTools else policy.tools(true, mode),
            withReference(history, reference), pixels.takeIf { stage == Stage.Vision || stage == Stage.Edit && config.editPixels }, stage)
    }
}
