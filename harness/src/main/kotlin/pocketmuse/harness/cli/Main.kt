package pocketmuse.harness.cli

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import pocketmuse.harness.*

private data class Case(val group: String, val user: String, val expected: String?, val rubric: String = "")

private fun readCases(file: File): List<Case> = file.readLines().filter { it.isNotBlank() }.map {
    val row = Json.parseToJsonElement(it).jsonObject
    fun field(key: String) = row.getValue(key).jsonPrimitive.content
    Case(field("conversation"), field("input"), field("expect"), field("rubric"))
}

/** Run from the repository root. Raw engine output is recorded only in explicit evaluation mode. */
fun main(args: Array<String>) = runBlocking {
    val root = File("").absoluteFile
    val runtime = WindowsRuntime(root)
    if (args.firstOrNull() == "experiment") return@runBlocking experiment(root,runtime,args.drop(1))
    if (args.contentEquals(arrayOf("smoke"))) return@runBlocking runtimeSmoke(runtime)
    val eval = args.firstOrNull() == "eval"
    val chatProfile = args.firstOrNull() == "chat-profile"
    require(eval || chatProfile || args.firstOrNull() == "chat") { "Use chat, chat-profile PROFILE, eval, experiment or smoke" }
    val config = if (chatProfile) profile(requireNotNull(args.getOrNull(1)) { "Provide a profile" }) else profile("A")
    val dataset = root.resolve(args.getOrNull(1) ?: "harness/eval/cases.jsonl")
    val cases = if (eval) readCases(dataset)
        else args.drop(if (chatProfile) 2 else 1).map { Case("chat", it, null) }.also { require(it.isNotEmpty()) { "Provide at least one user turn" } }
    val report = if (eval) root.resolve(args.getOrNull(2) ?: "harness/build/eval/results.jsonl") else null
    report?.let {
        require(it.canonicalFile != dataset.canonicalFile) { "Evaluation output must differ from the dataset" }
        it.parentFile.mkdirs()
        it.writeText("")
    }
    var reply: Reply? = null
    var invoked = false
    val observedImages = object : ImageEngine by runtime.images {
        override suspend fun generate(request: ImageRequest, stop: StopSignal, report: suspend (ImageUpdate) -> Unit): ImageData {
            invoked = true
            return runtime.images.generate(request, stop, report)
        }
    }
    val harness = ChatHarness(LanguageEngine { context, stop -> runtime.language.respond(context, stop).also { reply = it } }, observedImages,
        config = config)
    val conversations = mutableMapOf<String, Conversation>()
    val evaluationSeeds = kotlin.random.Random(3200412345L)
    for (case in cases) {
        val c = conversations.getOrPut(case.group) { if (eval) Conversation(evaluationSeeds.nextInt().toUInt()) else Conversation() }
        reply = null
        invoked = false
        var selected: ImageRequest? = null
        val events = mutableListOf<String>()
        val before = c.latestImage?.metadata
        var text: String? = null
        var error: String? = null
        println("User [${case.group}, seed=${c.seed}] ${case.user}")
        harness.execute(c, case.user).collect { event ->
            val name = event.javaClass.simpleName
            events += name
            val detail = when (event) {
                is TextDelta -> event.text.also { text = it }
                is ToolCallStarted -> event.request.let { selected = it; "${it.mode.tool} steps=${it.steps} strength=${it.strength} prompt=${it.prompt}" }
                is ImageProgress -> event.progress.toString()
                is ImagePreview -> "${event.png.size} PNG bytes"
                is ImageCompleted -> event.message.metadata.toString()
                is Failed -> event.reason.also { error = it }
                else -> ""
            }
            println("$name $detail")
        }
        if (report != null) {
            val raw = reply
            val parsed = raw?.let { runCatching { ToolCallParser.parse(it.text) } }
            val call = parsed?.getOrNull()
            val attempt = call != null || parsed?.isFailure == true && !raw?.text.isNullOrBlank()
            val actual = when {
                raw?.finish != Finish.Stop || parsed?.isSuccess != true -> "invalid"
                call != null -> call.name
                else -> "text"
            }
            val job = selected
            val row = buildJsonObject {
                put("conversation", case.group); put("input", case.user); put("expect", case.expected)
                put("rubric", case.rubric); put("seed", c.seed.toLong()); put("priorPrompt", before?.prompt)
                put("finish", raw?.finish?.name); put("raw", raw?.text); put("selection", actual)
                if (attempt) put("parsed", raw?.finish == Finish.Stop && call != null)
                if (call != null) put("valid", selected != null)
                put("imageInvoked", invoked); put("prompt", job?.prompt); put("steps", job?.steps); put("strength", job?.strength)
                put("text", text); put("vision_us", runtime.visionMicros); put("error", error)
                putJsonArray("events") { events.forEach { add(it) } }
                put("terminal", events.last())
            }
            report.appendText(row.toString() + "\n")
        }
    }
}
