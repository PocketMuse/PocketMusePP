package com.example.pocketmusepp

import pocketmuse.harness.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.Executors

@OptIn(ExperimentalCoroutinesApi::class)
class ChatSessionTest {
    @get:Rule val temp = TemporaryFolder()
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private lateinit var store: ConversationStore
    private val gallery = TestGallery()

    @Before fun setup() {
        Dispatchers.setMain(main)
        store = ConversationStore(temp.root, gallery)
    }

    @After fun tearDown() {
        Dispatchers.resetMain()
        main.close()
    }

    @Test fun switchingModelsPreservesHistoryAndSnapshotsEachTurn() = runBlocking {
        withTimeout(10000) {
            withContext(main) {
                val calls = mutableListOf<TextModel>()
                val session = ChatSession(store, harness = { model ->
                    ChatHarness(LanguageEngine { ctx, _ ->
                        calls += model
                        Reply(if (ctx.stage == Stage.Router) "CHAT" else "third", Finish.Stop)
                    }, config = HarnessConfig.Q)
                }) { model, payload, _ -> flow {
                    if (model == TextModel.TwoB) assertEquals("first", JSONArray(payload).getJSONObject(1).getString("text"))
                    calls += model
                    emit(GenerationEvent.Text(if (model == TextModel.Bundled) "first" else "second"))
                    emit(GenerationEvent.End(false))
                } }
                session.state.first { it.ready }
                val id = checkNotNull(session.send(null, "one"))
                session.state.first { it.activeId == null }
                session.send(id, "two", model = TextModel.TwoB)
                assertNull(session.send(id, "overlap"))
                session.state.first { it.activeId == null }
                session.send(id, "three", useQ = true, model = TextModel.TwoB)
                session.state.first { it.activeId == null }
                session.send(id, "four")
                session.state.first { it.activeId == null }
                val replies = store.load().chats.single().messages.filter { it.role == "assistant" }
                assertEquals(listOf("first", "second", "third", "first"), replies.map { it.text })
                assertEquals(listOf(MODEL, TextModel.TwoB.id, TextModel.TwoB.id, MODEL), replies.map { it.modelId })
                assertEquals(listOf(TextModel.Bundled, TextModel.TwoB, TextModel.TwoB, TextModel.TwoB, TextModel.Bundled), calls)
            }
        }
    }

    @Test fun locksAllChatsUntilWorkerReturnsAndPersistsThePartialReply() = runBlocking {
        withTimeout(10000) {
            withContext(main) {
                val releaseWorker = CompletableDeferred<Unit>()
                val session = ChatSession(store) { _, _, stop -> flow {
                    emit(GenerationEvent.Text("부분 응답"))
                    releaseWorker.await()
                    emit(GenerationEvent.End(stop.cancelled))
                } }
                session.state.first { it.ready }
                assertNull(session.send(null, "   "))
                val id = session.send(null, "첫 질문\n두 번째 줄")!!
                session.state.first { it.chats.first().messages.last().text == "부분 응답" }
                assertNull(session.send(null, "새 대화"))
                session.stop()
                assertTrue(session.state.value.stopping)
                assertNull(session.send(id, "중지 처리 중"))
                releaseWorker.complete(Unit)
                session.state.first { it.activeId == null }
                val chat = store.load().chats.single()
                assertEquals(id, chat.id)
                assertEquals("첫 질문 두 번째 줄", chat.title)
                assertEquals(ReplyStatus.stopped, chat.messages.last().status)
                assertEquals("부분 응답", chat.messages.last().text)
                val next = session.send(id, "이어서")!!
                session.state.first { it.activeId == null }
                assertEquals(id, next)
                assertEquals(4, store.load().chats.single().messages.size)
            }
        }
    }

    @Test fun processDeathRecoveryKeepsLastCheckpointAndOtherChats() {
        val partial = Conversation("질문", listOf(ChatMessage("user", "질문"),
            ChatMessage("assistant", "저장된 내용", ReplyStatus.generating)))
        store.save(partial)
        val done = Conversation("완료", listOf(ChatMessage("user", "완료"),
            ChatMessage("assistant", "답", ReplyStatus.completed)))
        store.save(done)
        val bad = temp.newFolder("broken")
        File(bad, "conversation.json").writeText("{")
        val history = store.load()
        assertEquals(1, history.unreadable)
        assertEquals(done, history.chats.single { it.id == done.id })
        val last = history.chats.single { it.id == partial.id }.messages.last()
        assertEquals(ReplyStatus.interrupted, last.status)
        assertEquals("저장된 내용", last.text)
        assertEquals(history, store.load())
    }

    @Test fun failedRecoveryWriteStillShowsReadablePartialReply() {
        val chat = Conversation("질문", listOf(ChatMessage("assistant", "부분 응답", ReplyStatus.generating)))
        store.save(chat)
        val tempFile = File(temp.root, "${chat.id}/conversation.tmp")
        assertTrue(tempFile.mkdir())
        val result = store.load()
        assertEquals(0, result.unreadable)
        assertEquals(1, result.unsavedRecoveries)
        assertEquals(ReplyStatus.interrupted, result.chats.single().messages.last().status)
        assertEquals("부분 응답", result.chats.single().messages.last().text)
        assertTrue(tempFile.delete())
        assertEquals(result.chats, store.load().chats)
    }

    @Test fun modelReadsLiteralTagsInExistingHistoryWithoutTreatingThemAsAttachments() {
        val chat = Conversation("HTML", listOf(
            ChatMessage("user", "Explain <img> and <audio>"),
            ChatMessage("assistant", "Use <video>.", ReplyStatus.completed),
            ChatMessage("user", "What about <b>?"),
        ))
        store.save(chat)
        val restored = store.load().chats.single()
        assertEquals(chat, restored)
        val turns = JSONArray(store.inferencePayload(restored))
        assertEquals("Explain &lt;img&gt; and &lt;audio&gt;", turns.getJSONObject(0).getString("text"))
        assertEquals("Use &lt;video&gt;.", turns.getJSONObject(1).getString("text"))
        assertEquals("What about <b>?", turns.getJSONObject(2).getString("text"))
    }

    @Test fun stalledStreamFlushesVisibleTextBeforeTheNextEvent() = runBlocking {
        withContext(main) {
            val finish = CompletableDeferred<Unit>()
            val session = ChatSession(store) { _, _, _ -> flow {
                emit(GenerationEvent.Text("한 조각"))
                finish.await()
                emit(GenerationEvent.End(false))
            } }
            session.state.first { it.ready }
            val id = session.send(null, "질문")!!
            val file = File(temp.root, "$id/conversation.json")
            session.state.first { it.chats.singleOrNull()?.messages?.last()?.text == "한 조각" }
            try {
                withTimeout(3000) {
                    while (JSONObject(file.readText()).getJSONArray("messages").getJSONObject(1)
                            .getString("text") != "한 조각") delay(25)
                }
            } finally {
                finish.complete(Unit)
                session.state.first { it.activeId == null }
            }
            assertEquals(ReplyStatus.completed, store.load().chats.single().messages.last().status)
        }
    }

    @Test fun deletingAnIdleChatRemovesOnlyItsFilesWhileAnotherReplyRuns() = runBlocking {
        withTimeout(10000) {
            withContext(main) {
                val old = Conversation("삭제 대상")
                store.save(old)
                val dir = File(temp.root, old.id)
                File(dir, "attachments").mkdirs()
                File(dir, "attachments/photo.jpg").writeText("fixture")
                val finish = CompletableDeferred<Unit>()
                val session = ChatSession(store) { _, _, _ -> flow {
                    finish.await()
                    emit(GenerationEvent.End(false))
                } }
                session.state.first { it.ready }
                val active = session.send(null, "현재 질문")!!
                session.delete(active)
                session.delete(old.id)
                assertNull(session.send(old.id, "추가 질문"))
                session.state.first { it.deleting.isEmpty() && it.chats.none { chat -> chat.id == old.id } }
                assertFalse(dir.exists())
                assertTrue(File(temp.root, ".deleted").listFiles().orEmpty().isEmpty())
                finish.complete(Unit)
                session.state.first { it.activeId == null }
                assertEquals(active, store.load().chats.single().id)
            }
        }
    }

    @Test fun modelReceivesOrderedHistoryAndConversationLocalImages() {
        val chat = Conversation("이미지", listOf(ChatMessage("user", "사진", attachments = listOf("attachments/a.png")),
            ChatMessage("assistant", "보여요", ReplyStatus.completed), ChatMessage("user", "무슨 색이야?")))
        val image = File(temp.root, "${chat.id}/attachments/a.png")
        image.parentFile!!.mkdirs()
        image.writeBytes(byteArrayOf(1))
        store.save(chat)
        val turns = JSONArray(store.inferencePayload(store.load().chats.single()))
        assertEquals(listOf("user", "assistant", "user"), List(turns.length()) { turns.getJSONObject(it).getString("role") })
        assertEquals(image.canonicalPath, turns.getJSONObject(0).getJSONArray("images").getString(0))
        assertEquals("무슨 색이야?", turns.getJSONObject(2).getString("text"))
        assertThrows(IllegalArgumentException::class.java) {
            store.inferencePayload(chat.copy(messages = listOf(ChatMessage("user", "x", attachments = listOf("../other.png")))))
        }
    }

    @Test fun generationFailureUnlocksInputAndPersistsTheError() = runBlocking {
        withTimeout(10000) {
            withContext(main) {
                val session = ChatSession(store) { _, _, _ -> flow { error("모델 오류") } }
                session.state.first { it.ready }
                assertNotNull(session.send(null, "질문"))
                session.state.first { it.activeId == null }
                val last = store.load().chats.single().messages.last()
                assertEquals(ReplyStatus.failed, last.status)
                assertEquals("모델 오류", last.error)
            }
        }
    }

    @Test fun qStopsDuringEitherLanguageStageAndRejectsUnselectedImages() = runBlocking {
        withTimeout(10000) {
            withContext(main) {
                for (stage in listOf(Stage.Router, Stage.Generate, null)) {
                    val entered = CompletableDeferred<Unit>()
                    val release = CompletableDeferred<Unit>()
                    val language = LanguageEngine { ctx, _ ->
                        if (ctx.stage == stage) {
                            entered.complete(Unit)
                            release.await()
                        }
                        Reply(if (ctx.stage == Stage.Router) "GENERATE" else
                            "<tool_call><function=generate_image><parameter=prompt>red boat</parameter>" +
                                "<parameter=steps>4</parameter></function></tool_call>", Finish.Stop)
                    }
                    val session = ChatSession(store, harness = { ChatHarness(language, config = HarnessConfig.Q) }) { _, _, _ ->
                        error("unexpected streaming")
                    }
                    session.state.first { it.ready }
                    val id = checkNotNull(session.send(null, "draw", true))
                    if (stage != null) {
                        entered.await()
                        session.stop()
                        assertTrue(session.state.value.stopping)
                        assertNull(session.send(id, "overlap"))
                        release.complete(Unit)
                    }
                    val reply = session.state.first { it.activeId == null }.chats.first { it.id == id }.messages.last()
                    assertEquals(if (stage == null) ReplyStatus.failed else ReplyStatus.stopped, reply.status)
                    if (stage == null) assertTrue(reply.error!!.contains("Market"))
                    assertNull(reply.image)
                    assertEquals("", reply.text)
                }
            }
        }
    }

    @Test fun qCommitsOnlyFinishedImagesAndKeepsTheGateDuringCancellation() = runBlocking {
        withTimeout(15000) {
            withContext(main) {
                val gate = ComputeGate()
                val returning = CompletableDeferred<Unit>()
                val stages = mutableListOf<Stage>()
                var action = "GENERATE"
                var calls = 0
                var inLanguage = false
                val language = LanguageEngine { ctx, _ ->
                    inLanguage = true
                    stages += ctx.stage
                    try {
                        val text = when (ctx.stage) {
                            Stage.Router -> action
                            Stage.Chat -> "hello"
                            Stage.Clarify -> "missing"
                            Stage.Edit -> "<tool_call><function=edit_image><parameter=prompt>blue sky</parameter>" +
                                "<parameter=steps>6</parameter><parameter=strength>0.85</parameter></function></tool_call>"
                            else -> "<tool_call><function=generate_image><parameter=prompt>red boat</parameter>" +
                                "<parameter=steps>4</parameter></function></tool_call>"
                        }
                        Reply(text, Finish.Stop)
                    } finally { inLanguage = false }
                }
                val selected = ImageSelection("DreamShaper 8", object : ImageEngine {
                    override val modelId = "7"
                    override suspend fun generate(request: ImageRequest, stop: StopSignal,
                        report: suspend (ImageUpdate) -> Unit): ImageData {
                        check(!inLanguage)
                        calls++
                        if (calls == 2) check(request.source!!.contentEquals(byteArrayOf(1)))
                        if (calls == 3) error("decoder error")
                        if (calls == 4) {
                            report(ImageUpdate.Preview(byteArrayOf(9)))
                            report(ImageUpdate.Progress("decoding", 0, 1))
                            returning.await()
                            report(ImageUpdate.Preview(byteArrayOf(10)))
                        }
                        return ImageData { byteArrayOf(calls.toByte()) }
                    }
                }, 10)
                val session = ChatSession(store, gate, { ChatHarness(language, config = HarnessConfig.Q) }) { _, _, _ ->
                    error("streaming path")
                }
                session.state.first { it.ready }
                val id = checkNotNull(session.send(null, "draw", true, selected))
                suspend fun done() = session.state.first { it.activeId == null }.chats.first { it.id == id }
                val first = done()
                assertArrayEquals(byteArrayOf(1), store.gallery.read(first.messages.last().id))
                assertEquals(listOf(Stage.Router, Stage.Generate), stages)
                assertEquals(first.seed, first.messages.last().image!!.metadata.seed)
                assertEquals("", first.messages.last().text)
                action = "EDIT"
                session.send(id, "edit", true, selected)
                val edited = done()
                val ref = edited.messages.last().image!!
                assertEquals(0.85, ref.metadata.strength)
                assertEquals(Mode.Img2Img, ref.metadata.mode)
                assertEquals(first.seed, ref.metadata.seed)
                assertEquals(2, edited.messages.count { it.image != null })
                session.send(id, "failed edit", true, selected)
                assertEquals(ReplyStatus.failed, done().messages.last().status)
                session.send(id, "cancel edit", true, selected)
                val frame = session.state.first { it.frame?.phase == "VAE 최종 디코딩 중" }.frame!!
                assertArrayEquals(byteArrayOf(9), frame.preview)
                session.stop()
                val converter = launch(start = CoroutineStart.UNDISPATCHED) { gate.run { check(returning.isCompleted) } }
                assertFalse(converter.isCompleted)
                assertNull(session.send(null, "duplicate"))
                returning.complete(Unit)
                assertEquals(ReplyStatus.stopped, done().messages.last().status)
                converter.join()
                assertNull(session.state.value.frame)
                assertEquals(ref.metadata, store.snapshot(store.load().chats.single()).latestImage!!.metadata)
                action = "CHAT"
                session.send(id, "hello", true, selected)
                assertEquals("hello", done().messages.last().text)
                assertEquals(2, gallery.images.size)
                assertNotNull(gallery.images.remove(edited.messages.last().id))
                action = "EDIT"
                session.send(id, "lost", true, selected)
                assertEquals("missing", done().messages.last().text)
                assertEquals(Stage.Clarify, stages.last())
                session.send(null, "other conversation", true, selected)
                val other = session.state.first { it.activeId == null }.chats.first { it.id != id }
                assertEquals("missing", other.messages.last().text)
                assertNull(store.snapshot(other).latestImage)
                assertEquals(4, calls)
                store.delete(id)
                assertArrayEquals(byteArrayOf(1), gallery.read(first.messages.last().id))
                assertFalse(store.load().chats.any { c -> c.messages.any { it.text.contains("<tool_call>") } })
            }
        }
    }
}
