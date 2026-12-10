package com.example.pocketmusepp.download

import com.example.pocketmusepp.PocketMuseApp
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import kotlinx.coroutines.*
import org.json.JSONObject

internal fun finishCleanup(dao: InstallDao, item: ModelInstall, source: File) {
    if (item.stage == Stage.Ready && item.cleanupPending && !item.request.keepSource &&
        (!source.exists() || source.delete())
    ) dao.update(item.copy(cleanupPending = false))
}

internal class InstallRunner(
    private val app: PocketMuseApp,
    private val dao: InstallDao,
    private val transfer: CivitaiTransfer = CivitaiTransfer(),
    private val downloadToken: suspend () -> String? = { app.authManager.downloadToken() }
) {
    private val converter = ModelConverter(app)

    /** The queue owns this installation directory until HTTP and synchronous JNI calls have returned. */
    suspend fun run(initial: ModelInstall, show: (ModelInstall) -> Unit) {
        val dir = app.noBackupFilesDir.resolve("models/${initial.id}")
        val source = dir.resolve("checkpoint.safetensors")
        val partial = dir.resolve("checkpoint.part")
        val output = dir.resolve("converted")
        val staging = dir.resolve("converted.partial")
        var item = initial
        val job = currentCoroutineContext().job
        fun save(next: ModelInstall) {
            job.ensureActive()
            if (!dao.advance(next)) throw CancellationException()
            item = next
            show(next)
        }
        fun stage(next: Stage, bytes: Long = 0, total: Long? = null) {
            save(item.copy(stage = next, bytes = bytes, total = total))
        }
        fun fail(error: DownloadError) {
            val failed = item.copy(stage = Stage.Failed, error = error)
            dao.advance(if (source.isFile) failed else failed.copy(sourceHash = null, sourceBytes = null))
        }

        if (item.stage == Stage.Ready) {
            // A previous process may have died between registration and source removal.
            try {
                if (item.outputFiles != verifiedOutput(output, job)) throw DownloadFailure(DownloadError.Output)
                finishCleanup(dao, item, source)
            } catch (_: IOException) {
                dao.update(item.copy(stage = Stage.Failed, error = DownloadError.Output, cleanupPending = false))
            }
            return
        }
        try {
            if (item.stage == Stage.Cancelling) return
            Files.createDirectories(dir.toPath())
            Files.deleteIfExists(partial.toPath())
            if (staging.exists() && !staging.deleteRecursively()) throw DownloadFailure(DownloadError.FileWrite)
            if (output.exists() && (item.outputFiles != null || !hasExpectedLayout(output))) {
                app.computeGate.run {
                    if (!output.deleteRecursively()) throw DownloadFailure(DownloadError.FileWrite)
                }
                save(item.copy(outputFiles = null))
            }
            if (!output.isDirectory) {
                if (source.isFile && item.sourceHash != null) {
                    stage(Stage.Verifying)
                    if (source.length() != item.sourceBytes || source.sha256(job) != item.sourceHash ||
                        !source.hasCheckpointHeader()
                    ) {
                        Files.delete(source.toPath())
                        save(item.copy(sourceHash = null, sourceBytes = null))
                        throw DownloadFailure(DownloadError.InvalidHash)
                    }
                } else {
                    save(item.copy(stage = Stage.Downloading, sourceBytes = null, sourceHash = null))
                    val token = withContext(Dispatchers.Main) { downloadToken() }
                        ?: throw DownloadFailure(DownloadError.AuthRequired)
                    val verified = try {
                        transfer.download(item.request, token, partial,
                            progress = { stage(Stage.Downloading, it.bytes, it.total) },
                            verifying = { stage(Stage.Verifying, it, it) })
                    } catch (e: DownloadFailure) {
                        if (e.code == DownloadError.AuthRequired) app.authManager.rejectDownloadToken(token)
                        throw e
                    }
                    // Persist the digest before rename so a crash after publication never costs another download.
                    save(item.copy(sourceHash = verified.sha256, sourceBytes = verified.bytes))
                    Files.move(partial.toPath(), source.toPath(), ATOMIC_MOVE)
                }
                stage(Stage.Converting)
                app.computeGate.run {
                    converter.convert(source, output, item.request, job) { written, total ->
                        stage(Stage.Converting, written, total)
                    }
                }
            }
            stage(Stage.Registering)
            val files = verifiedOutput(output, job)
            save(item.copy(stage = Stage.Ready, outputFiles = files, cleanupPending = !item.request.keepSource,
                hasThumbnail = item.saveThumbnail(app)))
            finishCleanup(dao, item, source)
        } catch (e: DownloadFailure) {
            fail(e.code)
        } catch (_: IOException) {
            job.ensureActive()
            fail(if (item.stage == Stage.Downloading) DownloadError.Network else DownloadError.FileWrite)
        } catch (_: LinkageError) {
            fail(DownloadError.Conversion)
        } finally {
            partial.delete()
            if (dao.get(item.id)?.stage == Stage.Cancelling) {
                staging.deleteRecursively()
                dao.update(item.copy(stage = Stage.Cancelled))
            }
        }
    }
}

internal fun hasExpectedLayout(output: File): Boolean {
    val identity = output.resolve("template.sha256")
    return identity.isFile && identity.length() == 64L && identity.readText() == TEMPLATE_ID &&
        outputSizes.all { (name, size) -> output.resolve(name).let { it.isFile && it.length() == size } }
}

internal fun verifiedOutput(output: File, job: Job, checkStop: () -> Unit = {}): String {
    if (!hasExpectedLayout(output)) throw DownloadFailure(DownloadError.Output)
    val result = JSONObject().put("template", TEMPLATE_ID)
    for ((name, size) in outputSizes) {
        val file = output.resolve(name)
        result.put(name, JSONObject().put("bytes", size).put("sha256", file.sha256(job, checkStop)))
    }
    return result.toString()
}
