package com.example.pocketmusepp.download

import android.content.Context
import androidx.annotation.Keep
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive

@Keep
private object NativeConverter {
    init { System.loadLibrary("pocketmuse") }
    @JvmStatic external fun convert(
        source: String, template: String, output: String, lcm: String?, iterations: Int,
        observer: ConversionObserver
    )
}

@Keep
internal class ConversionObserver(private val job: Job, private val progress: (Long, Long) -> Unit) {
    private var lastUpdate = 0L

    fun onProgress(written: Long, total: Long): Boolean {
        val now = System.nanoTime()
        if (job.isActive && total > 0 && (lastUpdate == 0L || now - lastUpdate >= 500_000_000L)) {
            progress(written, total)
            lastUpdate = now
        }
        return job.isActive
    }
}

internal const val TEMPLATE_ID = "166511c5a2d66db75159a4aeb121f6f39ef1d4a4c738e1e1b5853665598eef56"

internal fun File.sha256(job: Job, checkStop: () -> Unit = {}): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val block = ByteArray(256 * 1024)
        while (true) {
            job.ensureActive()
            checkStop()
            val read = input.read(block)
            if (read < 0) break
            digest.update(block, 0, read)
        }
    }
    return digest.digest().toHexString()
}

/** Run on the serial install worker. Keep the inputs and output directory exclusive until JNI returns. */
internal class ModelConverter(private val context: Context) {
    fun convert(source: File, output: File, options: InstallRequest, job: Job, progress: (Long, Long) -> Unit) {
        val template = context.noBackupFilesDir.resolve("sd15/$TEMPLATE_ID")
        Files.createDirectories(template.toPath())
        fun prepare(name: String, hash: String): File {
            val file = template.resolve(name)
            if (file.isFile && file.sha256(job) == hash) return file
            val tmp = template.resolve("$name.tmp")
            context.assets.open("sd15/$name").use { input ->
                tmp.outputStream().use { input.copyTo(it, 128 * 1024) }
            }
            job.ensureActive()
            if (tmp.sha256(job) != hash) throw DownloadFailure(DownloadError.InvalidHash)
            Files.move(tmp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            return file
        }
        prepare("graph.bin", "4fdbf2fb1897534c444b292f30712c69b146d52f0ad6300de845e7833789e8e7")
        prepare("manifest.json", "feaa91cc80906e54cbc46511a31e0e8984e34585bfd2e2366af6d7fbc7c1fbe5")
        val lcm = if (options.lcm) prepare("lcm-lora-sd15.safetensors",
            "8f90d840e075ff588a58e22c6586e2ae9a6f7922996ee6649a7f01072333afe4") else null
        if (output.parentFile!!.usableSpace < OUTPUT_BYTES) throw DownloadFailure(DownloadError.NoSpace)
        job.ensureActive()
        try {
            NativeConverter.convert(source.path, template.path, output.path, lcm?.path,
                options.iterations, ConversionObserver(job, progress))
        } catch (error: IllegalStateException) {
            job.ensureActive()
            throw DownloadFailure(DownloadError.Conversion, error)
        }
    }
}
