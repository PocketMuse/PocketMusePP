package com.example.pocketmusepp

import android.app.Application
import com.example.pocketmusepp.download.BundledDreamShaper
import com.example.pocketmusepp.download.TextStage
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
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
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import kotlinx.coroutines.CancellationException
import pocketmuse.harness.*

internal data class ImageFrame(val header: String, val phase: String, val preview: ByteArray? = null)

internal fun imageHeader(name: String, steps: Int, mode: Mode) =
    "$name · LCM · $steps Steps" + if (mode == Mode.Img2Img) " · 수정" else ""

internal data class SessionState(
    val chats: List<Conversation> = emptyList(),
    val ready: Boolean = false,
    val activeId: String? = null,
    val stopping: Boolean = false,
    val deleting: Set<String> = emptySet(),
    val notice: String? = null,
    val frame: ImageFrame? = null,
)

internal class ChatViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {
    private val pocketMuse = app as PocketMuseApp
    val session = pocketMuse.session
    val textModels = pocketMuse.textModels
    val gallery = pocketMuse.gallery.state.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    fun refreshGallery() = pocketMuse.gallery.refresh()

    fun deleteImage(id: String, onFailure: () -> Unit) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { pocketMuse.gallery.delete(id) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                refreshGallery()
                onFailure()
            }
        }
    }

    val imageModels get() = pocketMuse.installs.imageModels
    val useHarness = saved.getStateFlow("useHarness", false)
    val imageModelId = saved.getStateFlow<String?>("imageModel", null)

    fun enableHarness(enabled: Boolean) { saved["useHarness"] = enabled && BuildConfig.DEBUG }
    fun chooseImage(id: String) { saved["imageModel"] = id }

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
        val useQ = BuildConfig.DEBUG && useHarness.value
        val image = if (useQ) imageModels.value.selectedImage(imageModelId.value) else null
        val current = textModels.state.value
        if (current.stage == TextStage.Checking) return false
        val id = session.send(selected.value, text, useQ, image, current.selected) ?: return false
        editDraft("")
        select(id)
        return true
    }
}

internal fun List<ImageSelection>.selectedImage(id: String?): ImageSelection =
    find { it.engine.modelId == id } ?: first { it.engine.modelId == BundledDreamShaper.ID }

// The application owns the one active inference and its writer. Activities only observe it.
internal class ChatSession(
    private val store: ConversationStore,
    private val gate: ComputeGate = ComputeGate(),
    private val harness: ((TextModel) -> ChatHarness)? = null,
    private val generate: (TextModel, String, StopSignal) -> Flow<GenerationEvent>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutable = MutableStateFlow(SessionState())
    val state = mutable.asStateFlow()
    private var cancellation: StopSignal? = null

    init {
        scope.launch {
            val history = withContext(Dispatchers.IO) { store.load() }
            mutable.value = SessionState(history.chats, ready = true,
                notice = listOfNotNull(
                    "일부 대화 기록을 열 수 없어요.".takeIf { history.unreadable > 0 },
                    "대화를 복원했지만 변경 사항을 저장할 수 없어요.".takeIf { history.unsavedRecoveries > 0 },
                ).joinToString(" ").ifEmpty { null })
        }
    }

    fun stop() {
        cancellation?.let {
            mutable.update { state -> state.copy(stopping = true) }
            it.cancel()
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

    fun send(selected: String?, draft: String, useQ: Boolean = false, image: ImageSelection? = null,
        model: TextModel = TextModel.Bundled): String? {
        require(!useQ || BuildConfig.DEBUG && harness != null)
        val text = draft.trim()
        if (text.isEmpty() || !state.value.ready || cancellation != null || selected in state.value.deleting) return null
        val previous = state.value.chats.find { it.id == selected } ?: Conversation(titleFrom(text))
        val prompt = previous.copy(messages = previous.messages + ChatMessage("user", text))
        var reply = ChatMessage("assistant", "", ReplyStatus.generating, modelId = model.id)
        var chat = prompt.copy(messages = prompt.messages + reply, updatedAt = Instant.now())
        val stop = StopSignal()
        cancellation = stop
        mutable.update { it.copy(activeId = chat.id, stopping = false, notice = null) }
        publish(chat)
        scope.launch {
            try {
                save(chat)
                reply = gate.run(stop) {
                    if (useQ) harnessReply(checkNotNull(harness)(model), previous, text, reply, image, stop)
                    else {
                        val payload = withContext(Dispatchers.IO) { store.inferencePayload(prompt) }
                        val stopped = streamReply(model, payload, stop) { fragment ->
                            reply = reply.copy(text = reply.text + fragment)
                            chat = chat.withReply(reply)
                            publish(chat)
                            chat
                        }
                        reply.copy(status = if (stopped) ReplyStatus.stopped else ReplyStatus.completed)
                    }
                }
            } catch (e: CancellationException) {
                reply = reply.copy(status = ReplyStatus.stopped)
            } catch (e: Exception) {
                reply = reply.copy(status = ReplyStatus.failed, error = e.localizedMessage)
            } catch (e: LinkageError) {
                reply = reply.copy(status = ReplyStatus.failed, error = "이 기기에서 모델 엔진을 열 수 없어요.")
            } finally {
                chat = chat.withReply(reply)
                publish(chat)
                mutable.update { it.copy(frame = null) }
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

    private suspend fun harnessReply(engine: ChatHarness, previous: Conversation, text: String, pending: ChatMessage,
        image: ImageSelection?, stop: StopSignal): ChatMessage {
        val history = withContext(Dispatchers.IO) { store.snapshot(previous) }
        var result = pending
        var finishedImage: ImageMessage? = null
        var imageRequested = false
        engine.execute(history, text, stop, image?.engine).collect { event ->
            when (event) {
                RequestStarted -> Unit
                is TextDelta -> result = result.copy(text = event.text)
                is ToolCallStarted -> {
                    imageRequested = true
                    if (image != null) mutable.update { it.copy(frame = ImageFrame(
                        imageHeader(image.name, event.request.steps, event.request.mode), "모델 확인 중")) }
                }
                is ImageProgress -> if (!stop.cancelled) {
                    val p = event.progress
                    val label = when (p.phase) {
                        "encoding" -> "CLIP 인코딩 · ${p.completed}/${p.total}"
                        "denoising" -> "UNet 추론 · ${p.completed}/${p.total}"
                        "decoding" -> "VAE 최종 디코딩 중"
                        else -> p.phase
                    }
                    mutable.update { it.copy(frame = it.frame?.copy(phase = label)) }
                }
                is ImagePreview -> if (!stop.cancelled) {
                    mutable.update { it.copy(frame = it.frame?.copy(preview = event.png)) }
                }
                is ImageCompleted -> finishedImage = event.message
                Completed -> result = result.copy(status = ReplyStatus.completed)
                Cancelled -> result = pending.copy(status = ReplyStatus.stopped)
                is Failed -> result = pending.copy(status = ReplyStatus.failed,
                    error = if (imageRequested && image == null) "Market에서 LCM 모델을 설치하고 채팅에서 선택해 주세요."
                    else event.reason)
            }
        }
        check(result.status != ReplyStatus.generating)
        val output = finishedImage
        if (result.status == ReplyStatus.completed && output != null) {
            val selected = checkNotNull(image)
            val ref = ImageRef(output.metadata, selected.name)
            withContext(Dispatchers.IO) {
                store.gallery.publish(pending.id, ref, selected.hqqIterations,
                    checkNotNull(output.data.read()) { "최종 이미지를 읽을 수 없어요." })
            }
            result = result.copy(image = ref, modelId = output.metadata.modelId)
        }
        return result
    }

    private fun publish(chat: Conversation) {
        mutable.update { state -> state.copy(chats = listOf(chat) + state.chats.filterNot { it.id == chat.id }) }
    }

    private suspend fun streamReply(model: TextModel, payload: String, stop: StopSignal,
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
            generate(model, payload, stop).collect { event ->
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
