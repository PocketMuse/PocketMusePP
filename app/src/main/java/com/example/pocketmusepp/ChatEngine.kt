package com.example.pocketmusepp

import android.content.Context
import com.example.pocketmusepp.download.QWEN_REVISION
import com.example.pocketmusepp.download.qwenFiles
import androidx.annotation.Keep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import kotlinx.coroutines.withContext
import org.json.JSONArray
import pocketmuse.harness.*
import pocketmuse.harness.Context as LanguageContext
import org.json.JSONObject

@Keep
private object NativeChat {
    init { System.loadLibrary("pocketmuse") }
    @JvmStatic external fun generate(config: String, payload: String, image: ByteArray?, limit: Int,
        greedy: Boolean, packageThinking: Boolean, observer: NativeObserver): Int
}

internal fun nativeFinish(code: Int) = when (code) {
    0 -> Finish.Stop
    1 -> Finish.Limit
    2 -> Finish.Cancelled
    else -> error("알 수 없는 모델 종료 코드 ($code)")
}

internal fun LanguageContext.payload(): String {
    val messages = JSONArray().put(JSONObject().put("role", "system").put("text", system))
    for (turn in turns) messages.put(JSONObject().put("role", turn.role.name.lowercase())
        .put("text", literalText(turn.text)))
    return messages.toString()
}

internal fun LanguageContext.sessionSettings(original: String) = JSONObject(original).apply {
    getJSONObject("jinja").getJSONObject("context").put("tools", JSONArray(tools.toString()))
    if (sampling == Sampling.Tuned) {
        put("presence_penalty", if (stage == Stage.Vision) 1.5 else 2.0)
        put("repetition_penalty", 1.0)
        put("temperature", if (stage == Stage.Vision) 0.7 else 1.0)
        put("topP", if (stage == Stage.Vision) 0.8 else 1.0)
    }
}

@Keep
internal class NativeObserver(
    private val stop: StopSignal,
    private val append: (String) -> Unit,
) {
    fun onText(text: String) = append(text)
    fun isStopped(): Boolean = stop.cancelled
}

internal sealed interface GenerationEvent {
    data class Text(val fragment: String) : GenerationEvent
    data class End(val stopped: Boolean) : GenerationEvent
}

internal enum class TextModel(val id: String, val label: String) {
    Bundled(MODEL, "Qwen3.5 0.8B"),
    TwoB("Qwen3.5-2B-MNN", "Qwen3.5 2B"),
}

internal fun File.hasQwenPackage() = qwenFiles.all { part ->
    resolve(part.name).let { it.isFile && it.length() == part.size }
}

internal class ChatEngine(private val context: Context, private val model: TextModel = TextModel.Bundled) : LanguageEngine {
    override suspend fun respond(context: LanguageContext, stop: StopSignal): Reply = withContext(Dispatchers.IO) {
        require(context.limit > 0)
        val base = prepareModel(stop) ?: return@withContext Reply("", Finish.Cancelled)
        val config = File(base.parentFile, "harness.json")
        try {
            config.writeText(context.sessionSettings(base.readText()).toString())
            if (stop.cancelled) return@withContext Reply("", Finish.Cancelled)
            val text = StringBuilder()
            val finish = nativeFinish(NativeChat.generate(config.path, context.payload(), context.image,
                context.limit, context.sampling == Sampling.Greedy, context.packageThinking,
                NativeObserver(stop) { text.append(it) }))
            Reply(text.toString(), finish)
        } finally {
            config.delete()
        }
    }

    fun generate(payload: String, stop: StopSignal): Flow<GenerationEvent> = channelFlow {
        fun publish(event: GenerationEvent) { trySendBlocking(event).getOrThrow() }
        val config = prepareModel(stop)
        if (config == null || stop.cancelled) {
            publish(GenerationEvent.End(true))
            return@channelFlow
        }
        val status = nativeFinish(NativeChat.generate(config.path, payload, null, 0, false, false,
            NativeObserver(stop) { publish(GenerationEvent.Text(it)) }))
        publish(GenerationEvent.End(status == Finish.Cancelled))
    }.flowOn(Dispatchers.IO)

    private fun prepareModel(stop: StopSignal): File? {
        val root = context.noBackupFilesDir.resolve(model.id)
        val dir = if (model == TextModel.TwoB) root.resolve(QWEN_REVISION) else root
        if (model == TextModel.TwoB) check(dir.hasQwenPackage()) { "Market에서 2B 모델을 다시 설치해 주세요." }
        Files.createDirectories(dir.toPath())
        val stamp = File(dir, "installed")
        val revision = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
        val config = File(dir, "chat.json")
        val cacheRoot = File(context.cacheDir, model.id)
        val cache = File(cacheRoot, revision)
        Files.createDirectories(cache.toPath())
        if (stamp.isFile && stamp.readText() == revision && config.isFile) return config
        // Cache directories are named for the installation that generated their weights.
        cacheRoot.listFiles().orEmpty().filter { it.name != revision && it.name.toLongOrNull() != null }
            .forEach { it.deleteRecursively() }

        if (model == TextModel.Bundled && !extractBundled(dir, stop)) return null
        val pending = dir.resolve("chat.tmp")
        pending.writeText(JSONObject(File(dir, "config.json").readText())
            .put("use_mmap", true).put("use_cached_mmap", true).put("tmp_path", cache.path).toString())
        Files.move(pending.toPath(), config.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        stamp.writeText(revision)
        return config
    }

    private fun extractBundled(dir: File, stop: StopSignal): Boolean {
        val prefix = "models/$MODEL"
        val files = requireNotNull(context.assets.list(prefix)).also { require("config.json" in it) }
        val buffer = ByteArray(512 * 1024)
        for (name in files) {
            val temp = File(dir, "extract.tmp")
            context.assets.open("$prefix/$name").use { input ->
                temp.outputStream().use { output ->
                    while (true) {
                        if (stop.cancelled) return false
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
            Files.move(temp.toPath(), File(dir, name).toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        }
        return true
    }
}
