package com.example.pocketmusepp

import android.content.Context
import androidx.annotation.Keep
import org.json.JSONObject
import pocketmuse.harness.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

@Keep
private object NativeImage {
    init { System.loadLibrary("pocketmuse") }
    @JvmStatic external fun create(): Long
    @JvmStatic external fun cancel(token: Long)
    @JvmStatic external fun destroy(token: Long)
    @JvmStatic external fun generate(token: Long, json: String, source: ByteArray?, observer: ImageObserver): ByteArray?
}

@Keep
internal class ImageObserver(
    private val progress: (String, Int, Int) -> Unit,
    private val preview: (ByteArray) -> Unit,
) {
    fun onProgress(phase: String, done: Int, total: Int) = progress(phase, done, total)
    fun onPreview(png: ByteArray) = preview(png)
}

internal class ImageRuntime(private val context: Context) {
    // Extract the hash-checked APK pair once per process under the compute gate.
    private val taesd by lazy {
        val dir = context.noBackupFilesDir.resolve("taesd")
        Files.createDirectories(dir.toPath())
        for (name in listOf("taesd_encoder.mnn", "taesd_decoder.mnn")) {
            val temp = dir.resolve("$name.tmp")
            context.assets.open("sd15/$name").use { input ->
                temp.outputStream().use { input.copyTo(it) }
            }
            Files.move(temp.toPath(), dir.resolve(name).toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        }
        dir
    }

    /** On the gate's worker, keep the selected output immutable until this returns. Null means cancelled. */
    fun run(model: File, prompt: String, steps: Int, seed: UInt, source: ByteArray?, strength: Double?,
        stop: StopSignal, observer: ImageObserver): ByteArray? {
        if (stop.cancelled) return null
        val json = JSONObject().put("model", model.path).put("taesd", taesd.path)
            .put("prompt", prompt).put("steps", steps).put("seed", seed.toLong()).put("strength", strength)
        if (BuildConfig.IMAGE_OPENCL) json.put("opencl", context.noBackupFilesDir.resolve("opencl").path)
        val token = NativeImage.create()
        try {
            stop.onCancel { NativeImage.cancel(token) }
            return NativeImage.generate(token, json.toString(), source, observer)
        } finally {
            stop.onCancel(null)
            NativeImage.destroy(token)
        }
    }
}

internal data class ImageSelection(val name: String, val engine: ImageEngine, val hqqIterations: Int)

internal class AndroidImageEngine(
    private val runtime: ImageRuntime,
    installId: Long,
    private val verifiedModel: suspend (StopSignal) -> File,
) : ImageEngine {
    override val modelId = installId.toString()

    override suspend fun generate(request: ImageRequest, stop: StopSignal,
        report: suspend (ImageUpdate) -> Unit): ImageData {
        var result: ByteArray? = null
        channelFlow<ImageUpdate> {
            fun publish(update: ImageUpdate) {
                if (!stop.cancelled) trySendBlocking(update).getOrThrow()
            }
            val model = verifiedModel(stop)
            result = runtime.run(model, request.prompt, request.steps, request.seed, request.source,
                request.strength, stop, ImageObserver(
                    { phase, done, total -> publish(ImageUpdate.Progress(phase, done, total)) },
                    { publish(ImageUpdate.Preview(it)) }))
        }.buffer(0).flowOn(Dispatchers.IO).collect(report)
        val png = checkNotNull(result) { "이미지 생성이 중단됐어요." }
        return ImageData { png }
    }
}
