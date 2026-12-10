package com.example.pocketmusepp

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.core.view.drawToBitmap
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ko-rKR-w393dp-h852dp")
class ChatPaneTest {
    @get:Rule val compose = createComposeRule()

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun transcriptScrollsBehindModelControlsAndEndsAboveThem() {
        val app = ApplicationProvider.getApplicationContext<PocketMuseApp>()
        val paragraph = "해가 질 무렵 호숫가에 닿으면, 물결 위로 주황빛 노을이 천천히 번집니다."
        val reply = List(40) { paragraph }.joinToString("\n\n")
        val last = "이 풍경으로 그려 줘."
        val chat = Conversation("호숫가의 노을", listOf(ChatMessage("assistant", reply), ChatMessage("user", last)))
        ConversationStore(app.filesDir.resolve("conversations"), app.gallery).save(chat)
        val model = ChatViewModel(app, SavedStateHandle(mapOf("chat" to chat.id)))
        lateinit var root: android.view.View
        compose.setContent {
            root = LocalView.current
            PocketMuse(model) {}
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText(last).fetchSemanticsNodes().isNotEmpty() }
        fun bounds(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot
        val qwen = bounds("Qwen")
        val dream = bounds("DreamShaper 8")
        assertTrue(bounds(last).bottom <= qwen.top)

        compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText(last))).performScrollToIndex(0)
        val visibleReply = bounds(reply)
        assertTrue(visibleReply.top < qwen.top && visibleReply.bottom >= qwen.bottom)
        val gapX = ((qwen.right + dream.left) / 2).toInt()
        assertTrue(gapX > qwen.right && gapX < dream.left)
        val pixels = compose.runOnIdle { root.drawToBitmap() }
        assertTrue((qwen.top.toInt() until qwen.bottom.toInt()).any { y -> pixels.getPixel(gapX, y) == Panel.toArgb() })
        compose.onNodeWithText("DreamShaper 8").performTouchInput { click(center) }
        compose.onNodeWithText("이미지 모델").assertIsDisplayed()
    }

    @Test fun historyRequiresConfirmationForTheChosenChat() {
        val saved = Conversation("저장된 대화")
        val active = Conversation("진행 중")
        val state = mutableStateOf(SessionState(listOf(saved, active), ready = true, activeId = active.id))
        compose.setContent {
            History(state.value, saved.id, {}, onDelete = { id ->
                state.value = state.value.copy(chats = state.value.chats.filterNot { it.id == id })
            }, onSelect = { error("삭제 버튼으로 대화가 열렸습니다") })
        }
        val delete = compose.onNodeWithContentDescription("저장된 대화 대화 삭제")
        compose.onNodeWithContentDescription("진행 중 대화 삭제").assertIsNotEnabled()
        delete.performClick()
        compose.onNodeWithText("취소").performClick()
        delete.assertExists().performClick()
        compose.onNodeWithText("삭제").performClick()
        delete.assertDoesNotExist()
        compose.onNodeWithText("진행 중").assertExists()
    }

    @Test fun inputIsLockedAcrossChatsUntilStopCompletes() {
        val chat = Conversation("질문", listOf(ChatMessage("user", "질문"),
            ChatMessage("assistant", "받은 내용", ReplyStatus.generating)))
        val selected = mutableStateOf<Conversation?>(null)
        val state = mutableStateOf(SessionState(listOf(chat), ready = true, activeId = chat.id))
        var stops = 0
        val draft = mutableStateOf("")
        compose.setContent {
            ChatPane(selected.value, state.value, draft.value, { draft.value = it }, { false }, { stops++ }, {})
        }
        compose.onNodeWithText("다른 대화에서 답변을 생성하고 있어요").assertExists()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onNodeWithContentDescription("메시지 전송").assertIsNotEnabled()
        compose.runOnIdle { selected.value = chat }
        compose.onNodeWithText("받은 내용").assertExists()
        compose.onNodeWithContentDescription("생성 중지").performClick()
        assertEquals(1, stops)
        compose.runOnIdle { state.value = state.value.copy(stopping = true) }
        compose.onNodeWithText("생성을 멈추고 있어요").assertExists()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.runOnIdle {
            selected.value = chat.withReply(chat.messages.last().copy(status = ReplyStatus.stopped))
            state.value = state.value.copy(activeId = null, stopping = false)
        }
        compose.onNodeWithText("생성 중단됨").assertExists()
        compose.onNode(hasSetTextAction()).performTextInput("다음 질문")
        compose.onNodeWithContentDescription("메시지 전송").assertIsEnabled()
    }
}
