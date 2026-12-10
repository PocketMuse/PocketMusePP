package com.example.pocketmusepp

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.pocketmusepp.catalog.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ko-rKR-w393dp-h852dp")
class PocketMuseTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Before fun useOfflineCatalog() {
        compose.activityRule.scenario.onActivity { activity ->
            val factory = viewModelFactory {
                initializer { MarketViewModel(CatalogRepository { ModelsResponse(emptyList(), PageMetadata()) }) }
            }
            ViewModelProvider(activity, factory)[MarketViewModel::class.java]
        }
    }

    @Test fun unsentDraftSurvivesTabChangeAndRotation() {
        compose.onNode(hasSetTextAction()).performTextInput("보낼 내용")
        compose.onNodeWithText("Market").performClick()
        compose.onNodeWithText("Text").performClick()
        compose.onNodeWithText("내 모델").assertIsDisplayed()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("Chat").performClick()
        compose.onNode(hasSetTextAction() and hasText("보낼 내용")).assertIsDisplayed()
    }

    @Test fun switchingConversationsRestoresEachDraft() {
        compose.runOnIdle {
            val model = ChatViewModel(compose.activity.application, androidx.lifecycle.SavedStateHandle())
            model.editDraft("새 대화 초안")
            model.select("first")
            model.editDraft("첫 대화 초안")
            model.select("second")
            org.junit.Assert.assertEquals("", model.draft.value)
            model.select("first")
            org.junit.Assert.assertEquals("첫 대화 초안", model.draft.value)
            model.select(null)
            org.junit.Assert.assertEquals("새 대화 초안", model.draft.value)
        }
    }

    @Test fun initialChatDrawerAndBundledModelAreReachable() {
        compose.onNodeWithText("무엇이든 이야기해 보세요").assertIsDisplayed()
        compose.onNodeWithContentDescription("대화 기록 열기").performClick()
        compose.onNodeWithText("새 채팅").assertIsDisplayed().performClick()
        compose.onNodeWithText("Qwen").performClick()
        compose.onNodeWithText("채팅 모델 선택").assertDoesNotExist()
        val option = compose.onNode(hasText("Qwen3.5 0.8B") and hasText("default"))
        option.assertIsDisplayed().assertIsSelected().performClick()
        option.assertDoesNotExist()
        compose.onNodeWithText("Market").performClick()
        compose.onNodeWithText("Text").performClick()
        compose.onNodeWithText("Qwen3.5 0.8B").assertIsDisplayed().performClick()
        compose.onNodeWithText("확인").performClick()
        compose.onNodeWithText("Gallery").performClick()
        compose.onNodeWithText("아직 저장된 이미지가 없어요").assertIsDisplayed()
        compose.onNodeWithText("Chat").performClick()
        compose.onNodeWithContentDescription("메시지 전송").assertIsNotEnabled()
    }
}
