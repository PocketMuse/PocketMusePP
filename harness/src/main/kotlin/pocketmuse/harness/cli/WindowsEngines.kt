package pocketmuse.harness.cli

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*
import pocketmuse.harness.*

/** Working directories and the model installation are chosen by the host, never by Qwen. */
internal class WindowsRuntime(root: File) {
    private val native = root.resolve("external/to-mnn-rust")
    private val dll = native.resolve("artifacts/native/x86_64-pc-windows-msvc")
    private val worker = root.resolve("harness/windows-runtime/target/release/harness-worker.exe")
    private val config = root.resolve("assets/models/llm/Qwen3.5-0.8B-MNN/config.json")

    private val model = root.resolve("assets/models/image/dream-shaper8-lcm-hqq20")
    private val taesd = root.resolve("assets/models/image/taesd")

    private suspend fun runProcess(args: List<String>, dir: File, stop: StopSignal, poll: suspend () -> Unit = {}) {
        check(!stop.cancelled) { "Cancelled" }
        val err = dir.resolve("stderr.log")
        val builder = ProcessBuilder(args).directory(dir).redirectOutput(dir.resolve("stdout.log")).redirectError(err)
        builder.environment()["PATH"] = dll.path + File.pathSeparator + System.getenv("PATH")
        // Windows resolves imported DLLs from the executable directory and the child PATH.
        val process = builder.start()
        try {
            while (process.isAlive) {
                currentCoroutineContext().ensureActive()
                check(!stop.cancelled) { "Cancelled" }
                poll()
                delay(50)
            }
            check(process.exitValue() == 0) { "Engine exited " + process.exitValue() + " " + err.readText().takeLast(1500) }
            poll()
        } finally {
            if (process.isAlive) process.destroyForcibly()
            process.waitFor()
        }
    }

    private suspend fun <T> temporary(block: suspend (File) -> T): T {
        val dir = Files.createTempDirectory("pocketmuse-harness-").toFile()
        try { return block(dir) } finally { dir.deleteRecursively() }
    }

    var visionMicros: Long? = null
        private set

    val language = LanguageEngine { ctx, stop -> temporary { dir ->
        val input = dir.resolve("input.json")
        val output = dir.resolve("reply.json")
        input.writeText(buildJsonObject {
            put("system", ctx.system)
            put("limit", ctx.limit)
            put("greedy", ctx.sampling == Sampling.Greedy)
            putJsonArray("turns") {
                for (turn in ctx.turns) addJsonObject { put("role", turn.role.name); put("text", literalText(turn.text)) }
            }
            ctx.image?.let { bytes ->
                val image = dir.resolve("latest.png")
                image.writeBytes(bytes)
                put("image", image.path)
            }
        }.toString())
        visionMicros = null
        // Preserve the package's Jinja template. Supply its standard tools variable only for this session.
        val original = Json.parseToJsonElement(config.readText()).jsonObject
        val jinja = original.getValue("jinja").jsonObject
        val variables = jinja.getValue("context").jsonObject
        val sessionConfig = dir.resolve("config.json")
        val overrides = if (ctx.sampling == Sampling.Tuned) mapOf(
            "presence_penalty" to JsonPrimitive(if (ctx.stage == Stage.Vision) 1.5 else 2.0),
            "repetition_penalty" to JsonPrimitive(1.0),
            "temperature" to JsonPrimitive(if (ctx.stage == Stage.Vision) 0.7 else 1.0),
            "topP" to JsonPrimitive(if (ctx.stage == Stage.Vision) 0.8 else 1.0)
        ) else emptyMap()
        sessionConfig.writeText(JsonObject(original + overrides + mapOf(
            "base_dir" to JsonPrimitive(config.parentFile.invariantSeparatorsPath + "/"),
            "jinja" to JsonObject(jinja + ("context" to JsonObject(variables + ("tools" to ctx.tools))))
        )).toString())
        runProcess(listOf(worker.path, "chat", sessionConfig.path, input.path, output.path), dir, stop)
        val json = Json.parseToJsonElement(output.readText()).jsonObject
        visionMicros = json.getValue("vision_us").jsonPrimitive.long
        Reply(json.getValue("text").jsonPrimitive.content, Finish.valueOf(json.getValue("finish").jsonPrimitive.content),
            json.getValue("tokens").jsonPrimitive.int, json.getValue("load_us").jsonPrimitive.long,
            json.getValue("inference_us").jsonPrimitive.long, visionMicros!!, json["input_tokens"]?.jsonPrimitive?.int)
    } }

    val images = object : ImageEngine {
        override val modelId = model.name
        override suspend fun generate(request: ImageRequest, stop: StopSignal, report: suspend (ImageUpdate) -> Unit): ImageData = temporary { dir ->
            dir.resolve("image.json").writeText(buildJsonObject {
                put("model", model.path)
                put("taesd", taesd.path)
                put("prompt", request.prompt)
                put("steps", request.steps)
                put("seed", request.seed.toLong())
                put("strength", request.strength)
            }.toString())
            request.source?.let { dir.resolve("source.png").writeBytes(it) }
            var consumed = 0
            val progress = dir.resolve("progress")
            runProcess(listOf(worker.path, "image"), dir, stop) {
                if (progress.isFile) {
                    val lines = progress.readText().split('\n').dropLast(1)
                    val updates = lines.drop(consumed)
                    consumed = lines.size
                    val newest = updates.indexOfLast { it.startsWith("preview ") }
                    updates.forEachIndexed { index, line ->
                        val parts = line.trim().split(' ')
                        if (parts.first() == "preview") {
                            // Rust closes each unique file before publishing its event. A slow reader
                            // cannot block publication of the next frame on Windows.
                            val frame = dir.resolve("preview-" + parts[1].toInt() + ".png")
                            if (index == newest) report(ImageUpdate.Preview(frame.readBytes()))
                            Files.delete(frame.toPath())
                        } else {
                            val (phase, done, total) = parts
                            report(ImageUpdate.Progress(phase, done.toInt(), total.toInt()))
                        }
                    }
                }
            }
            val png = dir.resolve("image.png").readBytes()
            ImageData { png }
        }
    }
}

// llm::Part::Text reserves inline media tags. Keep user-visible history untouched.
internal fun literalText(text: String): String = text.replace("<img>", "&lt;img>")
    .replace("<audio>", "&lt;audio>").replace("<video>", "&lt;video>").replace("<|", "&lt;|")
