package com.example.pocketmusepp

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean

internal data class SessionState(
    val chats: List<Conversation> = emptyList(),
    val ready: Boolean = false,
    val activeId: String? = null,
    val stopping: Boolean = false,
    val deleting: Set<String> = emptySet(),
    val notice: String? = null,
)

class PocketMuseApp : Application() {
    internal val session by lazy {
        ChatSession(ConversationStore(File(filesDir, "conversations")), ChatEngine(this)::generate)
    }
}

internal class ChatViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {
    val session = (app as PocketMuseApp).session
    val selected = saved.getStateFlow<String?>("chat", null)
    val draft = saved.getStateFlow("draft", "")
    private val inactiveDrafts = mutableMapOf<String?, String>()

    fun editDraft(text: String) { saved["draft"] = text }

    fun select(id: String?) {
        if (id == selected.value) return
        if (draft.value.isNotEmpty()) inactiveDrafts[selected.value] = draft.value
        saved["chat"] = id
        editDraft(inactiveDrafts.remove(id).orEmpty())
    }

    fun delete(id: String) = session.delete(id) {
        inactiveDrafts.remove(id)
        if (selected.value == id) {
            editDraft("")
            select(null)
        }
    }

    fun send(text: String): Boolean {
        val id = session.send(selected.value, text) ?: return false
        editDraft("")
        select(id)
        return true
    }
}

// The application owns the one active inference and its writer. Activities only observe it.
internal class ChatSession(
    private val store: ConversationStore,
    private val generate: (String, AtomicBoolean) -> Flow<GenerationEvent>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutable = MutableStateFlow(SessionState())
    val state = mutable.asStateFlow()
    private var cancellation: AtomicBoolean? = null

    init {
        scope.launch {
            val history = withContext(Dispatchers.IO) { store.load() }
            mutable.value = SessionState(history.chats, ready = true,
                notice = listOfNotNull(
                    "일부 대화 기록을 열 수 없어요.".takeIf { history.unreadable > 0 },
                    "대화를 복원했지만 중단 상태를 저장할 수 없어요.".takeIf { history.unsavedRecoveries > 0 },
                ).joinToString(" ").ifEmpty { null })
        }
    }

    fun stop() {
        cancellation?.let {
            it.set(true)
            mutable.update { state -> state.copy(stopping = true) }
        }
    }

    fun dismissNotice() = mutable.update { it.copy(notice = null) }

    fun delete(id: String, onDeleted: () -> Unit = {}) {
        val current = state.value
        if (id == current.activeId || id in current.deleting || current.chats.none { it.id == id }) return
        mutable.update { it.copy(deleting = it.deleting + id) }
        scope.launch {
            try {
                withContext(Dispatchers.IO) { store.delete(id) }
                mutable.update { state -> state.copy(chats = state.chats.filterNot { it.id == id }) }
                onDeleted()
            } catch (_: Exception) {
                mutable.update { it.copy(notice = "대화를 삭제할 수 없어요. 다시 시도해 주세요.") }
            } finally {
                mutable.update { it.copy(deleting = it.deleting - id) }
            }
        }
    }

    fun send(selected: String?, draft: String): String? {
        val text = draft.trim()
        if (text.isEmpty() || !state.value.ready || cancellation != null || selected in state.value.deleting) return null
        val previous = state.value.chats.find { it.id == selected } ?: Conversation(titleFrom(text))
        val prompt = previous.copy(messages = previous.messages + ChatMessage("user", text))
        var reply = ChatMessage("assistant", "", ReplyStatus.generating)
        var chat = prompt.copy(messages = prompt.messages + reply, updatedAt = Instant.now())
        val stop = AtomicBoolean()
        cancellation = stop
        mutable.update { it.copy(activeId = chat.id, stopping = false, notice = null) }
        publish(chat)
        scope.launch {
            try {
                save(chat)
                val payload = withContext(Dispatchers.IO) { store.inferencePayload(prompt) }
                val stopped = streamReply(payload, stop) { fragment ->
                    reply = reply.copy(text = reply.text + fragment)
                    chat = chat.withReply(reply)
                    publish(chat)
                    chat
                }
                reply = reply.copy(status = if (stopped) ReplyStatus.stopped else ReplyStatus.completed)
            } catch (e: Exception) {
                reply = reply.copy(status = ReplyStatus.failed, error = e.localizedMessage)
            } catch (e: LinkageError) {
                reply = reply.copy(status = ReplyStatus.failed, error = "이 기기에서 모델 엔진을 열 수 없어요.")
            } finally {
                chat = chat.withReply(reply)
                publish(chat)
                try {
                    save(chat)
                } catch (_: Exception) {
                    mutable.update { it.copy(notice = "대화를 저장할 수 없어요. 기기의 저장 공간을 확인해 주세요.") }
                }
                cancellation = null
                mutable.update { it.copy(activeId = null, stopping = false) }
            }
        }
        return chat.id
    }

    private fun publish(chat: Conversation) {
        mutable.update { state -> state.copy(chats = listOf(chat) + state.chats.filterNot { it.id == chat.id }) }
    }

    private suspend fun streamReply(payload: String, stop: AtomicBoolean,
        append: (String) -> Conversation): Boolean = coroutineScope {
        val pending = Channel<Conversation>(Channel.CONFLATED)
        val writer = launch {
            for (first in pending) {
                delay(500)
                save(pending.tryReceive().getOrNull() ?: first)
            }
        }
        var stopped = false
        try {
            generate(payload, stop).collect { event ->
                when (event) {
                    is GenerationEvent.Text -> pending.trySend(append(event.fragment)).getOrThrow()
                    is GenerationEvent.End -> stopped = event.stopped
                }
            }
        } finally {
            // The scope joins even an in-flight file write before the caller saves the terminal state.
            writer.cancel()
        }
        stopped
    }

    private suspend fun save(chat: Conversation) = withContext(Dispatchers.IO) { store.save(chat) }
}
