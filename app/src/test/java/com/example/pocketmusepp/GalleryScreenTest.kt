package com.example.pocketmusepp

import android.content.ClipboardManager
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.RuntimeEnvironment
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ko-rKR-w393dp-h852dp")
class GalleryScreenTest {
    @get:Rule val compose = createComposeRule()
    private val photo = GalleryImage("photo", "content://media/external_primary/images/media/1",
        "sha", 123456789, "DreamShaper 8", "7", "blue sky", UInt.MAX_VALUE.toLong(), 6,
        "Img2Img", 0.85, 10, "LCM", 1.0, "SD 1.5", "LCM SD 1.5 × 1.0", "HQQ W8 B128", 512, 512, 30)

    @Test fun opensPhotoBeforeShowingDetailsAndRequiresDeleteConfirmation() {
        var deleted: String? = null
        compose.setContent {
            var open by remember { mutableStateOf(false) }
            GalleryScreen(GalleryState(listOf(photo)), {}, { open = true })
            if (open) ImageViewer(photo, { open = false }, { deleted = it })
        }
        compose.onNodeWithTag("photo-photo").performClick()
        compose.onNodeWithText(photo.prompt).assertDoesNotExist()
        compose.onNodeWithContentDescription("생성 정보").performClick()
        compose.onNodeWithText("DreamShaper 8").assertExists()
        compose.onNodeWithText("blue sky").assertExists()
        compose.onNodeWithText("4294967295").assertExists()
        compose.onNodeWithText("0.85").assertExists()
        val clipboard = RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java)
        compose.onAllNodesWithText("복사")[0].performClick()
        assertEquals(photo.prompt, clipboard.primaryClip!!.getItemAt(0).text.toString())
        compose.onAllNodesWithText("복사")[1].performScrollTo().performClick()
        assertEquals("4294967295", clipboard.primaryClip!!.getItemAt(0).text.toString())
        compose.onNodeWithContentDescription("정보 닫기").performClick()
        compose.onNodeWithContentDescription("이미지 삭제").performClick()
        compose.onNodeWithText("취소").performClick()
        assertNull(deleted)
        compose.onNodeWithContentDescription("이미지 삭제").performClick()
        compose.onNodeWithText("삭제").performClick()
        compose.runOnIdle { assertEquals(photo.id, deleted) }
    }

    @Test fun groupsByLocalDayAndWrapsAfterThreeColumns() {
        val day = LocalDate.now()
        val images = (0..4).map { index ->
            val date = if (index == 4) day.minusDays(1) else day
            photo.copy(id = index.toString(), createdAt = date.atStartOfDay(ZoneId.systemDefault())
                .toInstant().toEpochMilli())
        }
        compose.setContent { GalleryScreen(GalleryState(images), {}, {}) }
        compose.onNodeWithText("오늘").assertIsDisplayed()
        compose.onNodeWithText("어제").assertIsDisplayed()
        val bounds = images.map { compose.onNodeWithTag("photo-${it.id}").fetchSemanticsNode().boundsInRoot }
        assertEquals(bounds[0].top, bounds[2].top)
        assertTrue(bounds[2].left > bounds[1].left)
        assertTrue(bounds[3].top > bounds[2].top)
        assertTrue(bounds[4].top > bounds[3].top)
    }

    @Test fun externalDeletionMakesChatImageUnavailable() {
        val ref = ImageRef(pocketmuse.harness.ImageMetadata(2, "7", "boat", 1u, 4, null,
            pocketmuse.harness.Mode.Txt2Img), "DreamShaper 8")
        val chat = Conversation("그림", listOf(ChatMessage("assistant", "", ReplyStatus.completed,
            id = photo.id, image = ref)))
        val photos = mutableStateOf(GalleryState(listOf(photo)))
        var opened: String? = null
        compose.setContent {
            ChatPane(chat, SessionState(ready = true), "", {}, { false }, {}, {},
                gallery = photos.value, onImage = { opened = it })
        }
        compose.onNodeWithContentDescription("생성 이미지").performClick()
        assertEquals(photo.id, opened)
        compose.runOnIdle { photos.value = GalleryState(error = true) }
        compose.onNodeWithText("갤러리를 불러올 수 없어요.").assertExists()
        compose.runOnIdle { photos.value = GalleryState() }
        compose.onNodeWithText("기기에서 이미지를 찾을 수 없어요.").assertExists()
        compose.onNodeWithContentDescription("생성 이미지").assertDoesNotExist()
    }
}
