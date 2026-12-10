package com.example.pocketmusepp

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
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

    @Before fun setup() {
        Dispatchers.setMain(main)
        store = ConversationStore(temp.root)
    }

    @After fun tearDown() {
        Dispatchers.resetMain()
        main.close()
    }

    @Test fun locksAllChatsUntilWorkerReturnsAndPersistsThePartialReply() = runBlocking {
        withTimeout(10000) {
            withContext(main) {
                val releaseWorker = CompletableDeferred<Unit>()
                val session = ChatSession(store) { _, stop -> flow {
                    emit(GenerationEvent.Text("부분 응답"))
                    releaseWorker.await()
                    emit(GenerationEvent.End(stop.get()))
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

    @Test fun deletingAnIdleChatRemovesOnlyItsFilesWhileAnotherReplyRuns() = runBlocking {
        withTimeout(10000) {
            withContext(main) {
                val old = Conversation("삭제 대상")
                store.save(old)
                val dir = File(temp.root, old.id)
                File(dir, "attachments").mkdirs()
                File(dir, "attachments/photo.jpg").writeText("fixture")
                val finish = CompletableDeferred<Unit>()
                val session = ChatSession(store) { _, _ -> flow {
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
                val session = ChatSession(store) { _, _ -> flow { error("모델 오류") } }
                session.state.first { it.ready }
                assertNotNull(session.send(null, "질문"))
                session.state.first { it.activeId == null }
                val last = store.load().chats.single().messages.last()
                assertEquals(ReplyStatus.failed, last.status)
                assertEquals("모델 오류", last.error)
            }
        }
    }
}
