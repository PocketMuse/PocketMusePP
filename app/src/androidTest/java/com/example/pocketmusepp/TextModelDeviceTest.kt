package com.example.pocketmusepp

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.example.pocketmusepp.download.TextStage
import com.example.pocketmusepp.download.TextModelState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Opt in only on an unmetered connection in the isolated installcheck build. */
class TextModelDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun downloadPauseAndResume() {
        val app = compose.activity.application as PocketMuseApp
        assumeTrue(app.packageName.endsWith(".installcheck") &&
            InstrumentationRegistry.getArguments().getString("qwenDownload") == "true")
        val models = app.textModels
        fun awaitStage(condition: (TextModelState) -> Boolean) = runBlocking {
            withTimeout(900000) { models.state.first { condition(it) || it.stage == TextStage.Failed } }
        }
        val initial = awaitStage { it.stage != TextStage.Checking }
        assertFalse(initial.installed)
        compose.runOnIdle { models.enqueue() }
        val first = awaitStage { it.installed || it.stage == TextStage.Downloading && it.bytes > 12_000_000 }
        assertNull(first.error)
        if (!first.installed) {
            compose.runOnIdle { models.pause() }
            val paused = awaitStage { it.installed || it.stage == TextStage.Paused }
            assertNull(paused.error)
            assertTrue(paused.bytes > 0)
            if (!paused.installed) compose.runOnIdle { models.enqueue() }
        }
        val result = awaitStage { it.installed }
        assertTrue(result.error, result.installed)
    }

    @Test fun switchDuringGenerationAndRestoreHistory() {
        val app = compose.activity.application as PocketMuseApp
        assumeTrue(app.packageName.endsWith(".installcheck") &&
            InstrumentationRegistry.getArguments().getString("qwenSwitch") == "true")
        val models = app.textModels
        compose.waitUntil(10000) { models.state.value.stage != TextStage.Checking && app.session.state.value.ready }
        assertTrue(models.state.value.installed)
        compose.runOnIdle { models.select(TextModel.Bundled) }
        compose.onNodeWithText("Qwen").performClick()
        compose.onNodeWithText(TextModel.TwoB.label).performClick()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("Qwen 2B").assertIsDisplayed()
        fun send(prompt: String) {
            compose.onNode(hasSetTextAction()).performTextInput(prompt)
            compose.onNodeWithContentDescription("메시지 전송").performClick()
        }
        fun completed(model: TextModel): Conversation {
            compose.waitUntil(180000) { app.session.state.value.activeId == null }
            val chat = app.session.state.value.chats.first()
            val reply = chat.messages.last()
            assertEquals(reply.error, ReplyStatus.completed, reply.status)
            assertTrue(reply.text.isNotBlank())
            assertEquals(model.id, reply.modelId)
            return chat
        }
        send("What is 2 + 3? Answer with only the number.")
        assertNotNull(app.session.state.value.activeId)
        compose.onNodeWithText("Qwen 2B").performClick()
        compose.onNodeWithText(TextModel.Bundled.label).performClick()
        assertEquals(TextModel.Bundled, models.state.value.selected)
        val first = completed(TextModel.TwoB)
        send("What is that number plus one? Answer with only the number.")
        val next = completed(TextModel.Bundled)
        assertEquals(first.id, next.id)
        assertEquals(first.messages, next.messages.dropLast(2))
        val stored = ConversationStore(app.filesDir.resolve("conversations"), app.gallery).load()
        assertEquals(next, stored.chats.single { it.id == first.id })
    }
}
