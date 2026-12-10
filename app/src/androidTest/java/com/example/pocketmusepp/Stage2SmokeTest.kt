package com.example.pocketmusepp

import androidx.test.core.app.ApplicationProvider
import com.example.pocketmusepp.download.InstallRequest
import com.example.pocketmusepp.download.ModelInstall
import com.example.pocketmusepp.download.Stage as InstallStage
import com.example.pocketmusepp.download.outputSizes
import com.example.pocketmusepp.download.verifiedOutput
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import pocketmuse.harness.*
import java.nio.file.Files

/** Import only the already converted Stage 1 fixture into the isolated test installation. */
internal suspend fun fixtureModel(app: PocketMuseApp): ImageSelection = withContext(Dispatchers.IO) {
    assumeTrue(app.packageName.endsWith(".installcheck"))
    val dao = app.installDatabase.installs()
    val request = InstallRequest(1, 2, 3, "DreamShaper", "8", 0, null, iterations = 20)
    val existing = dao.observe().first().find { it.request == request }
    val id = existing?.id ?: dao.insert(ModelInstall(request, stage = InstallStage.Cancelled))
    check(id > 0)
    val output = app.noBackupFilesDir.resolve("models/$id/converted")
    if (existing?.stage != InstallStage.Ready) {
        Files.createDirectories(output.toPath())
        for (name in outputSizes.keys + "template.sha256") {
            val target = output.resolve(name)
            if (!target.exists()) Files.copy(app.dataDir.resolve("stage2-model/$name").toPath(), target.toPath())
        }
        val manifest = verifiedOutput(output, currentCoroutineContext().job)
        check(JSONObject(manifest).getJSONObject("unet.mnn").getString("sha256") ==
            "b625477a331dd6abcb8218f91a9194eeb748fb070ba686f083dff5444c6a19cf")
        dao.update(ModelInstall(request, id, InstallStage.Ready, outputFiles = manifest))
    }
    withTimeout(15000) { app.installs.imageModels.first { it.any { m -> m.engine.modelId == id.toString() } } }
        .single { it.engine.modelId == id.toString() }
}

class Stage2SmokeTest {
    @Test fun qwenAndInstalledLcm() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<PocketMuseApp>()
        val selected = fixtureModel(app)
        val trace = app.filesDir.resolve("stage2.jsonl")
        trace.writeText("")
        val engine = ChatEngine(app)
        val failures = mutableListOf<Throwable>()
        fun recordFailure(error: Throwable) {
            failures += error
            trace.appendText(JSONObject().put("engineFailure", error.toString()).toString() + "\n")
        }
        val tracedModel = selected.copy(engine = object : ImageEngine by selected.engine {
            override suspend fun generate(request: ImageRequest, stop: StopSignal,
                report: suspend (ImageUpdate) -> Unit): ImageData = runCatching {
                selected.engine.generate(request, stop, report)
            }.onFailure(::recordFailure).getOrThrow()
        })
        val language = LanguageEngine { ctx, stop ->
            runCatching { engine.respond(ctx, stop) }.onFailure(::recordFailure).getOrThrow().also { reply ->
                trace.appendText(JSONObject().put("stage", ctx.stage.name).put("finish", reply.finish.name)
                    .put("raw", reply.text).put("image", ctx.image != null).toString() + "\n")
            }
        }
        val store = ConversationStore(app.filesDir.resolve("stage2-chats"), object : GalleryStorage {
            private val outputs = mutableMapOf<String, ByteArray>()
            override fun publish(id: String, ref: ImageRef, iterations: Int, png: ByteArray) {
                outputs[id] = png
            }
            override fun read(id: String) = outputs[id]
        })
        val session = withContext(Dispatchers.Main) {
            ChatSession(store, app.computeGate, { ChatHarness(language, config = HarnessConfig.Q) }) {
                _, payload, stop -> engine.generate(payload, stop)
            }
        }
        withTimeout(600000) {
            session.state.first { it.ready }
            var id: String? = null
            for (text in listOf(
                "Draw a watercolor of one red sailboat on a quiet lake at sunrise.",
                "방금 이미지에 무엇이 보이는지 설명해 줘. 새로 그리지 마.",
                "Change the red sail to blue. Keep the same boat, lake and watercolor style.",
                "안녕! 2 더하기 3은 얼마야?",
                "이제 새 이미지로, 흰 바탕에 노란 레몬 두 개를 그려줘.",
                "가장 최근 이미지 말고 첫 번째 돛단배 그림을 다시 수정해 줘.",
            )) {
                trace.appendText(JSONObject().put("input", text).toString() + "\n")
                id = withContext(Dispatchers.Main) { checkNotNull(session.send(id, text, true, tracedModel)) }
                val chat = session.state.first { it.activeId == null }.chats.first { it.id == id }
                val last = chat.messages.last()
                trace.appendText(JSONObject().put("status", last.status).put("error", last.error)
                    .put("mode", last.image?.metadata?.mode).put("seed", chat.seed.toLong())
                    .put("images", chat.messages.count { it.image != null }).toString() + "\n")
                assertFalse(last.text.contains("<tool_call>"))
                assertEquals(chat, store.load().chats.first { it.id == id })
                last.image?.let { assertEquals(chat.seed, it.metadata.seed) }
            }
        }
        assertTrue(failures.toString(), failures.isEmpty())
        assertFalse(app.noBackupFilesDir.resolve("$MODEL/harness.json").exists())
    }

    @Test fun nativeLimitFailureAndRecovery() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<PocketMuseApp>()
        assumeTrue(app.packageName.endsWith(".installcheck"))
        val engine = ChatEngine(app)
        val ctx = Context("Answer in English.", JsonArray(emptyList()),
            listOf(TextMessage(Role.User, "List twenty animals.")), null, limit = 1)
        app.computeGate.run {
            assertEquals(Finish.Limit, engine.respond(ctx, StopSignal()).finish)
            val invalid = ctx.copy(turns = listOf(TextMessage(Role.Assistant, "invalid")))
            val failure = runCatching { engine.respond(invalid, StopSignal()) }.exceptionOrNull()
            assertTrue(failure.toString(), failure is IllegalStateException)
            assertEquals(Finish.Cancelled, engine.respond(ctx, StopSignal().apply { cancel() }).finish)
            assertEquals(Finish.Stop, engine.respond(ctx.copy(limit = 256, turns =
                listOf(TextMessage(Role.User, "What is two plus two? Reply with one digit."))), StopSignal()).finish)
        }
    }
}
