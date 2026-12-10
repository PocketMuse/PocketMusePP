package com.example.pocketmusepp

import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.core.view.drawToBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.compose.AsyncImagePreviewHandler
import coil3.compose.LocalAsyncImagePreviewHandler
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.RuntimeEnvironment
import java.io.ByteArrayOutputStream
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

    @OptIn(ExperimentalCoilApi::class)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun progressStaysInsidePreviewAndDisappearsWithoutMovingThePhoto() {
        val png = ByteArrayOutputStream().use { out ->
            Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply {
                eraseColor(android.graphics.Color.WHITE)
                compress(Bitmap.CompressFormat.PNG, 100, out)
                recycle()
            }
            out.toByteArray()
        }
        val pending = ChatMessage("assistant", "", ReplyStatus.generating, id = photo.id)
        val original = BitmapFactory.decodeByteArray(png, 0, png.size).asImage()
        val loader = AsyncImagePreviewHandler { original }
        val chat = Conversation("그림", listOf(pending))
        val frame = mutableStateOf<ImageFrame?>(ImageFrame("DreamShaper 8 · LCM · 6 Steps", "모델 확인 중"))
        val completed = pending.copy(status = ReplyStatus.completed, image = ImageRef(
            pocketmuse.harness.ImageMetadata(2, "7", photo.prompt, 1u, 6, null, pocketmuse.harness.Mode.Txt2Img),
            photo.modelName))
        lateinit var root: android.view.View
        compose.setContent {
            root = LocalView.current
            val current = if (frame.value == null) chat.withReply(completed) else chat
            CompositionLocalProvider(LocalInspectionMode provides true, LocalAsyncImagePreviewHandler provides loader) {
                ChatPane(current, SessionState(ready = true, activeId = frame.value?.let { chat.id }, frame = frame.value),
                    "", {}, { false }, {}, {}, gallery = GalleryState(listOf(photo)))
            }
        }
        compose.onNodeWithText("모델 확인 중").assertIsDisplayed()
        compose.onNodeWithText("답변 준비 중…").assertDoesNotExist()
        compose.runOnIdle { frame.value = frame.value!!.copy(phase = "UNet 추론 · 3/6", preview = png) }
        compose.waitUntil(5000) {
            compose.onAllNodesWithContentDescription("생성 중 미리보기").fetchSemanticsNodes().isNotEmpty()
        }
        val preview = compose.onNodeWithContentDescription("생성 중 미리보기")
        val bounds = preview.fetchSemanticsNode().boundsInRoot
        val label = compose.onNodeWithText("UNet 추론 · 3/6").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(bounds.contains(label.topLeft) && bounds.contains(label.bottomRight))
        fun Bitmap.brightness(y: Float) = android.graphics.Color.red(getPixel(bounds.center.x.toInt(), y.toInt()))
        val pixels = compose.runOnIdle { root.drawToBitmap() }
        val middle = pixels.brightness(bounds.center.y)
        val bottom = pixels.brightness(bounds.bottom - 2)
        assertTrue("middle=$middle bottom=$bottom", bottom in 1 until middle && middle < 255)
        compose.runOnIdle { frame.value = frame.value!!.copy(phase = "VAE 최종 디코딩 중") }
        compose.onNodeWithText("UNet 추론 · 3/6").assertDoesNotExist()
        compose.onNodeWithText("VAE 최종 디코딩 중").assertIsDisplayed()
        compose.runOnIdle { frame.value = null }
        compose.onNodeWithText("VAE 최종 디코딩 중").assertDoesNotExist()
        assertEquals(bounds, compose.onNodeWithContentDescription("생성 이미지").fetchSemanticsNode().boundsInRoot)
        val finished = compose.runOnIdle { root.drawToBitmap() }
        assertEquals(255, finished.brightness(bounds.center.y))
        assertEquals(255, finished.brightness(bounds.bottom - 2))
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
