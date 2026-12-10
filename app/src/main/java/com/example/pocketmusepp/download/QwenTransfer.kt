package com.example.pocketmusepp.download

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

// Export for the same MNN generation as the bundled 0.8B. Never resolve a moving branch.
internal const val QWEN_REVISION = "35781816d7b6a9dcb273a6765ac9563401951c3c"
internal data class QwenFile(val name: String, val size: Long, val hash: String)

internal val qwenFiles = listOf(
    QwenFile("config.json", 652, "92853033efe602f95efca3e1c05cd8b108f973c8beed417843a9671f8147ed8d"),
    QwenFile("llm_config.json", 8692, "a88234b36c2af0eff8e5c89667011badf71c15e30459eb0e21030a8f3f9ed240"),
    QwenFile("tokenizer.txt", 6465727, "7e75de1f279a10b65bd9dc1a5207205cb8993823861c4c42bbbd74e48e1c23a4"),
    QwenFile("llm.mnn", 2148136, "23df98f8b341b277365e0bbca025c1d192939e3d32d7f79776352c6f32e77960"),
    QwenFile("llm.mnn.weight", 1176647702, "c93f71a2dbecf9328782bd38861656d8faa82e95e7f99607350074768a482054"),
    QwenFile("visual.mnn", 488096, "88fc40a7b676e90eb2cb86d854db15cb90b9eb1f34087ab0f48c5e43572c8dac"),
    QwenFile("visual.mnn.weight", 195587264, "8f90e106f5b9ae9a939faed240305cfdd5c6740ae91d3fc418a990bee0cce36b"),
)
internal val qwenBytes = qwenFiles.sumOf { it.size }

internal fun File.partialBytes(files: List<QwenFile> = qwenFiles) = files.sumOf { part ->
    resolve(part.name).length().takeIf { it <= part.size } ?: 0L
}

internal class QwenTransfer(
    client: OkHttpClient = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build(),
    private val files: List<QwenFile> = qwenFiles,
) {
    private val http = DownloadHttp(client)

    /** One writer owns the private staging directory. Interrupted files remain resumable. */
    suspend fun install(root: File, progress: (Long) -> Unit) = withContext(Dispatchers.IO) {
        val partial = root.resolve("partial")
        Files.createDirectories(partial.toPath())
        var done = partial.partialBytes(files)
        for (part in files) {
            ensureActive()
            val file = partial.resolve(part.name)
            if (file.length() > part.size) Files.delete(file.toPath())
            done -= file.length()
            if (file.length() < part.size) fetch(part, file) { progress(done + it) }
            if (file.length() != part.size) throw DownloadFailure(DownloadError.InvalidLength)
            if (file.sha256(coroutineContext.job) != part.hash) {
                Files.delete(file.toPath())
                throw DownloadFailure(DownloadError.InvalidHash)
            }
            done += part.size
            progress(done)
        }
        ensureActive()
        Files.move(partial.toPath(), root.resolve(QWEN_REVISION).toPath(), ATOMIC_MOVE)
        Unit
    }

    private suspend fun fetch(part: QwenFile, file: File, progress: (Long) -> Unit) {
        val url = "https://huggingface.co/taobao-mnn/Qwen3.5-2B-MNN/resolve/$QWEN_REVISION/${part.name}"
        val offset = file.length()
        http.response(url.toHttpUrl(), rangeStart = offset) { response ->
            val append = response.code == 206
            if (append && (offset == 0L || response.header("Content-Range") !=
                    "bytes $offset-${part.size - 1}/${part.size}")) throw DownloadFailure(DownloadError.InvalidLength)
            val body = if (append) response.body else response.requireBody()
            var count = if (append) offset else 0L
            if (body == null || body.contentLength().let { it >= 0 && it != part.size - count })
                throw DownloadFailure(DownloadError.InvalidLength)
            val input = body.byteStream()
            val buffer = ByteArray(128 * 1024)
            var last = 0L
            progress(count)
            FileOutputStream(file, append).use { out ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    count += read
                    if (count > part.size) throw DownloadFailure(DownloadError.InvalidLength)
                    fileIo(file.parentFile!!, read.toLong()) { out.write(buffer, 0, read) }
                    val now = System.nanoTime() / 1_000_000
                    if (now - last >= PROGRESS_INTERVAL_MS) {
                        last = now
                        progress(count)
                    }
                }
                out.fd.sync()
            }
        }
    }
}
