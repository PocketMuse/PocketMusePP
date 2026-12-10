package com.example.pocketmusepp

import android.content.Context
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
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

@Keep
internal object NativeChat {
    init { System.loadLibrary("pocketmuse") }
    @JvmStatic external fun open(config: String): Long
    @JvmStatic external fun generate(handle: Long, payload: String, observer: NativeObserver): Boolean
    @JvmStatic external fun close(handle: Long)
}

@Keep
internal class NativeObserver(
    private val stop: AtomicBoolean,
    private val append: (String) -> Unit,
) {
    fun onText(text: String) = append(text)
    fun isStopped(): Boolean = stop.get()
}

internal sealed interface GenerationEvent {
    data class Text(val fragment: String) : GenerationEvent
    data class End(val stopped: Boolean) : GenerationEvent
}

internal class ChatEngine(private val context: Context) {
    fun generate(payload: String, stop: AtomicBoolean): Flow<GenerationEvent> = channelFlow {
        fun publish(event: GenerationEvent) { trySendBlocking(event).getOrThrow() }
        val config = prepareModel(stop)
        if (config == null || stop.get()) {
            publish(GenerationEvent.End(true))
            return@channelFlow
        }
        // No suspension between open and close: MNN sessions are thread-affine.
        val handle = NativeChat.open(config.path)
        try {
            val observer = NativeObserver(stop) { publish(GenerationEvent.Text(it)) }
            publish(GenerationEvent.End(NativeChat.generate(handle, payload, observer)))
        } finally {
            NativeChat.close(handle)
        }
    }.flowOn(Dispatchers.IO)

    private fun prepareModel(stop: AtomicBoolean): File? {
        val dir = File(context.noBackupFilesDir, MODEL)
        Files.createDirectories(dir.toPath())
        val stamp = File(dir, "installed")
        val revision = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
        val config = File(dir, "chat.json")
        val cacheRoot = File(context.cacheDir, MODEL)
        val cache = File(cacheRoot, revision)
        Files.createDirectories(cache.toPath())
        if (stamp.isFile && stamp.readText() == revision && config.isFile) return config
        // Cache directories are named for the installation that generated their weights.
        cacheRoot.listFiles().orEmpty().filter { it.name != revision && it.name.toLongOrNull() != null }
            .forEach { it.deleteRecursively() }

        val prefix = "models/$MODEL"
        val files = requireNotNull(context.assets.list(prefix)).also { require("config.json" in it) }
        val buffer = ByteArray(512 * 1024)
        for (name in files) {
            val temp = File(dir, "extract.tmp")
            context.assets.open("$prefix/$name").use { input ->
                temp.outputStream().use { output ->
                    while (true) {
                        if (stop.get()) return null
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
            Files.move(temp.toPath(), File(dir, name).toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        }
        config.writeText(JSONObject(File(dir, "config.json").readText())
            .put("use_mmap", true).put("use_cached_mmap", true).put("tmp_path", cache.path).toString())
        stamp.writeText(revision)
        return config
    }
}
