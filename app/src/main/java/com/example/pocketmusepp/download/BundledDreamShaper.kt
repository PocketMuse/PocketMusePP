package com.example.pocketmusepp.download

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.Properties
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import pocketmuse.harness.StopSignal

internal object BundledDreamShaper {
    const val ID = "dreamshaper8"
    const val NAME = "DreamShaper 8"
    const val ITERATIONS = 20

    // The isolated Stage 2 app previously registered this exact fixture as a Room download.
    val legacyFixture = InstallRequest(1, 2, 3, "DreamShaper", "8", 0, null, iterations = ITERATIONS)

    /** Called on the image worker under the compute gate, before MNN opens the model directory. */
    suspend fun prepare(context: Context, stop: StopSignal): File {
        val job = currentCoroutineContext().job
        val dir = context.noBackupFilesDir.resolve("models/$ID")
        Files.createDirectories(dir.toPath())
        val hashes = Properties().apply { context.assets.open("$ID.properties").use { load(it) } }
        fun checkStop() = check(!stop.cancelled) { "이미지 모델 준비가 중단됐어요." }
        for (name in outputSizes.keys + "template.sha256") {
            checkStop()
            val hash = hashes.getProperty(name)
            val target = dir.resolve(name)
            if (target.isFile && target.sha256(job, ::checkStop) == hash) continue
            val temp = dir.resolve("$name.tmp")
            try {
                context.assets.open("sd15/$ID/$name").use { input ->
                    temp.outputStream().use { output ->
                        val buffer = ByteArray(256 * 1024)
                        while (true) {
                            job.ensureActive()
                            checkStop()
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                    }
                }
                check(temp.sha256(job, ::checkStop) == hash) { "내장 이미지 모델 파일을 확인할 수 없어요." }
                Files.move(temp.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                temp.delete()
            }
        }
        check(hasExpectedLayout(dir)) { "내장 이미지 모델 구성이 올바르지 않아요." }
        return dir
    }
}
