package pocketmuse.harness.cli

import java.io.File
import kotlin.random.Random
import kotlinx.serialization.json.*
import pocketmuse.harness.*

/** Frozen A–F configurations. Suffixes isolate context and sampling variables on development cases. */
internal fun profile(name: String): HarnessConfig {
    val d = HarnessConfig()
    return when (name) {
        "A" -> d.copy(architecture = Architecture.Flat)
        "B" -> d.copy(architecture = Architecture.FlatRevised)
        "C" -> d.copy(routerTurns = 1)
        "D" -> d
        "D-topic" -> d.copy(routerTopic = true)
        "D-pixels" -> d.copy(editPixels = true)
        "D-history" -> d.copy(handlerTurns = mapOf(Stage.Edit to 3, Stage.Vision to 3))
        "E-router" -> d.copy(sampling = mapOf(Stage.Router to Sampling.Package))
        "E-package", "E-tuned" -> d.copy(sampling = Stage.entries.filter { it != Stage.Router }.associateWith {
            if (name == "E-tuned") Sampling.Tuned else Sampling.Package
        })
        "F" -> d.copy(jsonPlanner = true)
        "R", "R-json" -> d.copy(routerPrompt = RouterPrompt.Examples, jsonPlanner = name == "R-json")
        "Q", "Q-json" -> d.copy(routerPrompt = RouterPrompt.ClassificationQuestion, jsonPlanner = name == "Q-json")
        "U", "U-text", "V" -> d.copy(architecture = Architecture.ThreeWay,
            multimodalPixels = name != "U-text", separateEditFields = name == "V")
        "U-cap512" -> profile("U").copy(limits = mapOf(Stage.Multimodal to 512))
        "S", "S-json" -> d.copy(routerPrompt = RouterPrompt.Demonstrations, jsonPlanner = name == "S-json")
        "T", "T-json" -> d.copy(routerPrompt = RouterPrompt.MultipleChoice, jsonPlanner = name == "T-json")
        else -> error("Unknown experiment $name")
    }
}

private data class Observation(val ctx: Context, val reply: Reply?, val error: String? = null) {
    fun json() = buildJsonObject {
        put("role",ctx.stage.name); put("sampling",ctx.sampling.name); put("limit",ctx.limit)
        put("turns",ctx.turns.size); put("pixels",ctx.image != null); put("tools",ctx.tools.size)
        put("raw",reply?.text); put("finish",reply?.finish?.name); put("tokens",reply?.tokens)
        put("input_tokens",reply?.inputTokens); put("load_us",reply?.loadUs); put("inference_us",reply?.inferenceUs); put("vision_us",reply?.visionUs)
        put("error",error)
    }
}

private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content

internal fun selectCases(rows: List<JsonObject>, ids: String?, sequential: Boolean): List<JsonObject> {
    if (ids == null) return rows
    val requested = ids.split(',')
    val selected = requested.toSet()
    val subset = rows.filter { it.str("id") in selected }
    require(requested.size == selected.size && subset.size == selected.size) { "Unknown or duplicate case IDs" }
    if (sequential) {
        val skipped = mutableSetOf<String>()
        for (row in rows) {
            val group = row.str("conversation")
            if (row.str("id") !in selected) skipped += group
            else require(group !in skipped) { "Missing preceding turn of conversation $group" }
        }
    }
    return subset
}

private fun seedContext(c: Conversation, row: JsonObject, fixtures: File) {
    fun addFixture(id: String) {
        val item = Json.parseToJsonElement(fixtures.resolve("index.json").readText()).jsonObject.getValue(id).jsonObject
        val bytes = fixtures.resolve(item.str("file")).readBytes()
        c.append(ImageMessage(ImageMetadata(c.nextMessageId(),"fixture",item.str("prompt"),c.seed,
            item.getValue("steps").jsonPrimitive.int,item["strength"]?.jsonPrimitive?.double,
            if ("strength" in item) Mode.Img2Img else Mode.Txt2Img), ImageData { bytes }))
    }
    row["history"]?.jsonArray?.forEach {
        val (role, value) = it.jsonArray.map { part -> part.jsonPrimitive.content }
        if (role == "Image") addFixture(value) else c.append(TextMessage(Role.valueOf(role),value))
    }
    row["fixture"]?.jsonPrimitive?.content?.let(::addFixture)
}

/** Independent mode uses the production planner with a fresh gold context and has no ImageEngine.
 * Sequential mode executes the full harness and never seeds history with fixtures or gold turns.
 */
internal suspend fun experiment(root: File, runtime: WindowsRuntime, args: List<String>) {
    require(args.size in 4..5) { "experiment PROFILE independent|sequential|handler DATASET NEW_OUTPUT [id,id,...]" }
    val (name, mode, input, out) = args
    require(mode in setOf("independent","sequential","handler"))
    val cfg = profile(name)
    require(mode != "handler" || cfg.architecture in setOf(Architecture.Hierarchical, Architecture.ThreeWay))
    val dataset = root.resolve(input)
    val fixtures = dataset.resolveSibling("fixtures").takeIf { it.isDirectory } ?: root.resolve("harness/eval/stage1b/fixtures")
    val allRows = dataset.readLines().filter(String::isNotBlank).map { Json.parseToJsonElement(it).jsonObject }
    val rows = selectCases(allRows, args.getOrNull(4), mode == "sequential")
    require(rows.isNotEmpty()) { "No cases" }
    val output = root.resolve(out)
    output.parentFile.mkdirs()
    require(output.createNewFile()) { "Output already exists: $output" }
    val observations = mutableListOf<Observation>()
    val language = LanguageEngine { ctx, stop ->
        try { runtime.language.respond(ctx,stop).also { observations += Observation(ctx,it) } }
        catch (e: Exception) { observations += Observation(ctx,null,e.message); throw e }
    }
    val planner = TurnPlanner(language,ExecutionPolicy(),cfg)
    var invoked = false
    val images = object : ImageEngine by runtime.images {
        override suspend fun generate(request: ImageRequest, stop: StopSignal, report: suspend (ImageUpdate) -> Unit): ImageData {
            invoked = true
            return runtime.images.generate(request,stop,report)
        }
    }
    val harness = ChatHarness(language,images,config = cfg)
    val conversations = mutableMapOf<String,Conversation>()
    val random = Random(3200412345L)
    val seeds = allRows.map { it.str("conversation") }.distinct().associateWith { random.nextInt().toUInt() }
    for ((i,row) in rows.withIndex()) {
        observations.clear()
        invoked = false
        val group = row.str("conversation")
        val user = row.str("input")
        val seed = seeds.getValue(group)
        val c = if (mode == "sequential") conversations.getOrPut(group) { Conversation(seed) }
            else Conversation(seed).also { seedContext(it,row,fixtures) }
        val prior = c.latestImage?.metadata
        val events = mutableListOf<String>()
        var job: ImageRequest? = null
        var response: String? = null
        var error: String? = null
        val start = System.nanoTime()
        if (mode != "sequential") {
            c.append(TextMessage(Role.User,user))
            try {
                val result = if (mode == "handler" && cfg.architecture == Architecture.ThreeWay)
                    planner.handleThreeWay(c, when (LegacyIntent.valueOf(row.str("intent"))) {
                        LegacyIntent.GENERATE -> Intent.GENERATE
                        LegacyIntent.EDIT -> Intent.EDIT
                        else -> Intent.CHAT
                    }, StopSignal())
                else if (mode == "handler") planner.handle(c,LegacyIntent.valueOf(row.str("intent")),StopSignal())
                    else planner.decide(c,StopSignal())
                when (result) {
                    is Decision.Image -> job = result.request
                    is Decision.Text -> response = result.value
                    Decision.Stopped -> error = "Cancelled"
                }
            } catch (e: Exception) { error = e.message ?: e.javaClass.simpleName }
        } else harness.execute(c,user).collect {
            events += it.javaClass.simpleName
            when (it) {
                is TextDelta -> response = it.text
                is ToolCallStarted -> job = it.request
                is Failed -> error = it.reason
                else -> Unit
            }
        }
        val elapsed = (System.nanoTime() - start) / 1000
        val last = observations.last()
        val raw = last.reply
        val isPlanner = last.ctx.stage in setOf(Stage.Generate,Stage.Edit)
        val call = if (raw?.finish == Finish.Stop) runCatching {
            if (isPlanner) plannerCall(raw.text,if (last.ctx.stage == Stage.Edit) Mode.Img2Img else Mode.Txt2Img,cfg.jsonPlanner)
            else ToolCallParser.parse(raw.text)
        }.getOrNull() else null
        val record = buildJsonObject {
            put("id",row["id"] ?: JsonPrimitive(i+1)); put("conversation",group); put("input",user)
            put("expected",row["intent"] ?: JsonNull); put("rubric",row.getValue("rubric")); put("profile",name); put("mode",mode)
            put("seed",seed.toLong()); put("priorPrompt",prior?.prompt)
            put("router",observations.find { it.ctx.stage == Stage.Router }?.reply?.takeIf { it.finish == Finish.Stop }?.text?.trim())
            put("handler",last.ctx.stage.name)
            put("attempt", if (cfg.architecture == Architecture.ThreeWay)
                raw?.text?.let(ToolCallParser::hasMarkup) == true
                else isPlanner || raw?.text?.contains("<tool_call") == true || call != null)
            put("parsed",call != null); put("valid",job != null); put("tool",job?.mode?.tool)
            put("selection",call?.name ?: if (response != null) "text" else "invalid")
            put("prompt",job?.prompt); put("steps",job?.steps); put("strength",job?.strength)
            put("text",response); put("engineInvoked",invoked); put("error",error)
            put("elapsed_us",elapsed); putJsonArray("calls") { observations.forEach { add(it.json()) } }
            putJsonArray("events") { events.forEach { add(it) } }
        }
        output.appendText(record.toString()+"\n")
        println("$name $mode ${i+1}/${rows.size} ${last.ctx.stage} ${error.orEmpty()}")
    }
}
