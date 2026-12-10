package com.example.pocketmusepp

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.example.pocketmusepp.download.*
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.buffer
import okio.source
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class InstallSmokeTest {
    @Test fun streamedDownloadAutomaticallyStartsNativeConversionAndCanBeCancelled() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<PocketMuseApp>()
        val fixture = File(app.dataDir, "test-checkpoint.safetensors")
        assumeTrue(app.packageName.endsWith(".installcheck") && fixture.isFile)
        val dao = app.installDatabase.installs()
        val request = InstallRequest(1, 2, System.nanoTime(), "DreamShaper", "8", fixture.length(),
            "879db523c30d3b9017143d56705015e15a2cb5628762c11d086fed9538abd7fd")
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val body = if (chain.request().url.encodedPath.startsWith("/api/v1/")) {
                """{"modelId":1,"id":2,"files":[{"id":${request.fileId},"type":"Model",
                    "name":"fixture.safetensors","metadata":{"format":"SafeTensor"},
                    "downloadUrl":"https://civitai.com/api/download/models/2"}]}""".toResponseBody()
            } else object : ResponseBody() {
                private val input = fixture.source().buffer()
                override fun source() = input
                override fun contentLength() = fixture.length()
                override fun contentType() = null
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .message("fixture").code(200).body(body).build()
        }.build()
        val id = dao.insert(ModelInstall(request))
        val runner = InstallRunner(app, dao, CivitaiTransfer(client)) { "test" }
        val seen = mutableSetOf<Stage>()
        val task = launch(Dispatchers.IO) {
            runner.run(dao.get(id)!!) { item ->
                seen.add(item.stage)
                if (item.stage == Stage.Converting && item.bytes > 0) {
                    assertEquals(1, dao.cancel(id))
                    cancel()
                }
            }
        }
        task.join()
        assertTrue(seen.containsAll(listOf(Stage.Downloading, Stage.Verifying, Stage.Converting)))
        val dir = app.noBackupFilesDir.resolve("models/$id")
        assertEquals(Stage.Cancelled, dao.get(id)!!.stage)
        assertEquals(fixture.length(), dir.resolve("checkpoint.safetensors").length())
        assertFalse(dir.resolve("checkpoint.part").exists())
        assertFalse(dir.resolve("converted.partial").exists())
        assertFalse(dir.resolve("converted").exists())
    }

    @Test fun resumeVerifiedCheckpointInBackground() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<PocketMuseApp>()
        val fixture = File(app.dataDir, "test-checkpoint.safetensors")
        assumeTrue(app.packageName.endsWith(".installcheck") && fixture.isFile)
        val dao = app.installDatabase.installs()
        val hash = "879db523c30d3b9017143d56705015e15a2cb5628762c11d086fed9538abd7fd"
        for ((passes, expected) in listOf(
            0 to "4764f39f9704b2c73ab954449a7c45d0a1f0dd0ed480fcd2c1654c12ab8e6707",
            10 to "5da15c66ed7d8ca346355b18334dddbdf4af63c585529dff138986a0c45937d6"
        )) {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val request = InstallRequest(1, 2, System.nanoTime(), "DreamShaper", "8", fixture.length(),
                    hash, iterations = passes, lcm = passes > 0, keepSource = passes == 0)
                val id = dao.insert(ModelInstall(request, stage = Stage.Cancelled,
                    sourceHash = hash, sourceBytes = fixture.length()))
                check(id > 0)
                val dir = app.noBackupFilesDir.resolve("models/$id")
                check(dir.mkdirs())
                val source = dir.resolve("checkpoint.safetensors")
                Files.copy(fixture.toPath(), source.toPath())
                assertEquals(1, dao.retry(id))
                scenario.onActivity { app.installs.recover() }
                withTimeout(30_000) {
                    app.installs.items.first { items -> items.any { it.id == id &&
                        (it.stage == Stage.Converting || it.stage == Stage.Failed) } }
                }
                scenario.moveToState(Lifecycle.State.CREATED)
                val result = withTimeout(600_000) {
                    app.installs.items.first { items -> items.any { it.id == id && !it.stage.pending &&
                        !it.cleanupPending } }.single { it.id == id }
                }
                assertEquals(result.error?.name, Stage.Ready, result.stage)
                assertEquals(request.keepSource, source.isFile)
                val files = JSONObject(result.outputFiles!!)
                assertEquals("cc2882f29ed22ca5bc6153f2f9e9a13bb685e4f92a7dfeabe469a7d679416a21",
                    files.getJSONObject("text_encoder.mnn").getString("sha256"))
                assertEquals("3becf78b527ac1b519475694323ee42874551895a175ef0f47c95d115e90f6be",
                    files.getJSONObject("vae_decoder.mnn").getString("sha256"))
                assertEquals(expected, files.getJSONObject("unet.mnn").getString("sha256"))
            }
        }
    }
}
