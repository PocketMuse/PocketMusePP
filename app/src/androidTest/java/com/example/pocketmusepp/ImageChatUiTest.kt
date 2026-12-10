package com.example.pocketmusepp

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.After
import org.junit.Rule
import org.junit.Test
import pocketmuse.harness.*

class ImageChatUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val generated = mutableListOf<String>()

    @After fun cleanUpGeneratedPhotos() {
        val app = compose.activity.application as PocketMuseApp
        generated.forEach { app.gallery.delete(it) }
    }

    @Test fun selectGenerateRecreateInspectAndStop() {
        val app = compose.activity.application as PocketMuseApp
        val model = runBlocking { fixtureModel(app) }
        fun imageIds() = runBlocking { app.gallery.state.first().images.map { it.id }.toSet() }
        val before = imageIds()
        val session = app.session
        compose.onNodeWithText("이미지 · 꺼짐").performClick()
        compose.onNodeWithText("Q 자동 실행 (실험)").performClick()
        val option = hasTestTag("image-model-${model.engine.modelId}") and hasText(model.name)
        compose.waitUntil(10000) { compose.onAllNodes(option).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(option).performClick()
        fun start(): String {
            val prompt = "Draw a watercolor of one red sailboat on a quiet lake at sunrise."
            compose.onNode(hasSetTextAction()).performTextInput(prompt)
            compose.onNode(hasSetTextAction() and hasText(prompt)).assertIsDisplayed()
            compose.onNodeWithContentDescription("메시지 전송").assertIsEnabled().performClick()
            val id = compose.runOnIdle { checkNotNull(session.state.value.activeId) }
            generated += session.state.value.chats.first { it.id == id }.messages.last().id
            compose.waitUntil(120000) { session.state.value.let { it.frame?.preview != null || it.activeId == null } }
            val state = session.state.value
            assertEquals(state.chats.first().messages.last().error, id, state.activeId)
            compose.waitUntil(10000) {
                compose.onAllNodesWithContentDescription("생성 중 미리보기").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("생성 중 미리보기").assertIsDisplayed()
            assertFalse(state.chats.first().messages.last().id in imageIds())
            return id
        }
        val first = start()
        compose.activityRule.scenario.recreate()
        assertEquals(first, session.state.value.activeId)
        compose.waitUntil(180000) { session.state.value.activeId == null }
        val chat = session.state.value.chats.single { it.id == first }
        val image = checkNotNull(chat.messages.last().image)
        val photoId = chat.messages.last().id
        assertEquals(before + photoId, imageIds())
        compose.onNodeWithText(imageHeader(model.name, image.metadata.steps, image.metadata.mode)).assertIsDisplayed()
        compose.waitUntil(10000) {
            compose.onAllNodesWithContentDescription("생성 이미지").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("생성 이미지").assertIsDisplayed()
        compose.onNodeWithContentDescription("생성 중 미리보기").assertDoesNotExist()
        compose.onNodeWithContentDescription("생성 이미지").performClick()
        compose.onNodeWithContentDescription("생성 정보").performClick()
        compose.onNodeWithText(image.metadata.prompt).assertExists()
        compose.onNodeWithContentDescription("정보 닫기").performClick()
        compose.onNodeWithContentDescription("사진 닫기").performClick()

        // Force only the test router, exercising real visual prefill separately from route quality.
        runBlocking {
            val engine = ChatEngine(app)
            val harness = ChatHarness(LanguageEngine { ctx, stop ->
                if (ctx.stage == Stage.Router) Reply("VISION", Finish.Stop) else {
                    check(ctx.stage == Stage.Vision && ctx.image != null)
                    engine.respond(ctx, stop)
                }
            }, config = HarnessConfig.Q)
            val input = ConversationStore(app.filesDir.resolve("conversations"), app.gallery).snapshot(chat)
            val events = app.computeGate.run { harness.execute(input, "What is visible? Answer briefly.").toList() }
            assertEquals(events.toString(), Completed, events.last())
            assertTrue(events.filterIsInstance<TextDelta>().single().text.isNotBlank())
        }
        compose.onNodeWithContentDescription("대화 기록 열기").performClick()
        compose.onNodeWithText("새 채팅").performClick()
        compose.onNodeWithContentDescription("생성 이미지").assertDoesNotExist()
        val second = start()
        assertNotEquals(first, second)
        compose.onNodeWithContentDescription("생성 중지").performClick()
        compose.waitUntil(30000) { session.state.value.activeId == null }
        val stopped = session.state.value.chats.single { it.id == second }
        assertEquals(ReplyStatus.stopped, stopped.messages.last().status)
        assertNull(stopped.messages.last().image)
        assertEquals(before + photoId, imageIds())
        assertNull(session.state.value.frame)
        assertEquals(chat, session.state.value.chats.single { it.id == first })
        compose.onNodeWithContentDescription("대화 기록 열기").performClick()
        compose.onNodeWithTag("history-$first").performClick()
        compose.waitUntil(10000) {
            compose.onAllNodesWithContentDescription("생성 이미지").fetchSemanticsNodes().isNotEmpty()
        }
        app.gallery.delete(photoId)
        compose.waitUntil(10000) {
            compose.onAllNodesWithText("기기에서 이미지를 찾을 수 없어요.").fetchSemanticsNodes().isNotEmpty()
        }
    }
}
