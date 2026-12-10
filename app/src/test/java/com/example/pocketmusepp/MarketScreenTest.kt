package com.example.pocketmusepp

import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import com.example.pocketmusepp.auth.AuthState
import com.example.pocketmusepp.auth.CivitaiProfile
import com.example.pocketmusepp.catalog.*
import com.example.pocketmusepp.ui.MarketScreen
import com.example.pocketmusepp.ui.TextModelRow
import com.example.pocketmusepp.download.InstallRequest
import com.example.pocketmusepp.download.ModelInstall
import com.example.pocketmusepp.download.Stage
import com.example.pocketmusepp.download.TextModelState
import com.example.pocketmusepp.download.TextStage
import com.example.pocketmusepp.download.qwenBytes
import java.io.IOException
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
class MarketScreenTest {
    @get:Rule val compose = createComposeRule()

    private fun assertDownloadCircle(percent: Int, paused: Boolean = false) {
        val indicator = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo),
            useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode()
        val ring = indicator.boundsInRoot
        assertEquals(percent / 100f, indicator.config[SemanticsProperties.ProgressBarRangeInfo].current, 0.001f)
        assertEquals(ring.width, ring.height, 1f)
        if (paused) {
            compose.onNodeWithContentDescription("다운로드 이어받기").assertHasClickAction()
            return
        }
        val number = compose.onNodeWithText("$percent%", useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(ring.center.x, number.center.x, 1f)
        assertEquals(ring.center.y, number.center.y, 1f)
    }

    @Test fun textTabGroupsDownloadsByStageAndShowsPartialProgress() {
        val catalog = MarketViewModel(CatalogRepository { ModelsResponse(emptyList(), PageMetadata()) })
        var state by mutableStateOf(TextModelState(TextStage.Missing))
        var downloads = 0
        compose.setContent {
            MarketScreen(catalog, AuthState.Disconnected(), {}, {}, {}, {}, emptyList(),
                onInstall = {}, onCancel = {}, onRetry = {}, textModels = state, canRemoveText = false,
                onDownloadText = {
                    downloads++
                    state = TextModelState(TextStage.Downloading, bytes = (qwenBytes + 1) / 2)
                },
                onPauseText = { state = state.copy(stage = TextStage.Paused) }, onRemoveText = {})
        }
        compose.onNodeWithText("Text").performClick()
        compose.onNodeWithText("다운로드 가능").assertIsDisplayed()
        compose.onNodeWithText("Hugging Face", substring = true, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("설치 작업").assertDoesNotExist()
        compose.onNodeWithContentDescription("Qwen3.5 2B 다운로드").assertHasClickAction().performClick()
        compose.onNodeWithText("다운로드 가능").assertDoesNotExist()
        compose.onNodeWithText("설치 작업").assertIsDisplayed()
        compose.onNodeWithText("다운로드 중", substring = true).assertDoesNotExist()
        compose.onNodeWithText("일시 중지").assertDoesNotExist()
        compose.onNodeWithText("50%").assertIsDisplayed()
        assertDownloadCircle(50)
        compose.onNodeWithText("Library").performClick()
        assertDownloadCircle(50)
        compose.onNodeWithText("Text").performClick()
        compose.onNodeWithContentDescription("다운로드 일시 중지").performClick()
        assertDownloadCircle(50, paused = true)
        compose.onNodeWithText("삭제").assertIsNotEnabled()
        compose.onNodeWithContentDescription("다운로드 이어받기").performClick()
        assertEquals(2, downloads)
        compose.runOnIdle { state = TextModelState(TextStage.Ready, TextModel.TwoB, qwenBytes) }
        compose.onNodeWithText("설치 작업").assertDoesNotExist()
        compose.onNodeWithText("설치됨", substring = true).assertIsDisplayed()
        compose.onNodeWithText("사용 중", substring = true).assertDoesNotExist()
        compose.onNodeWithText("삭제").assertIsNotEnabled()
    }

    @Test fun textTabOffersRetryWithoutPartialFilesAndShowsVerificationAtFullSize() {
        val catalog = MarketViewModel(CatalogRepository { ModelsResponse(emptyList(), PageMetadata()) })
        var state by mutableStateOf(TextModelState(TextStage.Failed, error = "저장 공간이 부족합니다."))
        compose.setContent {
            MarketScreen(catalog, AuthState.Disconnected(), {}, {}, {}, {}, emptyList(),
                onInstall = {}, onCancel = {}, onRetry = {}, textModels = state, canRemoveText = true,
                onDownloadText = { state = TextModelState(TextStage.Downloading, bytes = qwenBytes) },
                onPauseText = {}, onRemoveText = {})
        }
        compose.onNodeWithText("Text").performClick()
        compose.onNodeWithText("저장 공간이 부족합니다.").assertIsDisplayed()
        compose.onNodeWithText("다시 시도").performClick()
        compose.onNodeWithText("저장 공간이 부족합니다.").assertDoesNotExist()
        compose.onNodeWithText("파일 검증 중").assertIsDisplayed()
        assertDownloadCircle(100)
        compose.onNodeWithText("설치됨", substring = true).assertDoesNotExist()
        compose.runOnIdle { state = TextModelState(TextStage.Failed, error = "파일을 삭제할 수 없어요.") }
        compose.onNodeWithText("작업 실패").assertIsDisplayed()
        compose.onNodeWithText("파일을 삭제할 수 없어요.").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "ko-rKR-w320dp-h640dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun pausedTextModelKeepsItsFullNameBesideTheThumbnailOnNarrowScreens() {
        compose.setContent {
            Box(Modifier.padding(horizontal = 16.dp)) {
                TextModelRow(TextModelState(TextStage.Paused, bytes = qwenBytes / 2),
                    canRemove = true, download = {}, pause = {}, remove = {})
            }
        }
        val layout = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(TextModel.TwoB.label, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
        val title = layout.single()
        assertTrue("size=${title.size} lines=${title.lineCount} width=${title.didOverflowWidth} height=${title.didOverflowHeight}",
            !title.hasVisualOverflow)
        compose.onNodeWithContentDescription("다운로드 이어받기").assertIsDisplayed()
        compose.onNodeWithText("삭제").assertIsDisplayed()
    }

    @Test fun libraryGroupsInstalledModelsAndKeepsJobsSeparate() {
        val request = InstallRequest(11, 21, 31, "DreamShaper", "v8", 1024, null)
        val ready = ModelInstall(request, id = 1, stage = Stage.Ready)
        val failed = ModelInstall(request.copy(modelName = "Sketch", fileId = 32), id = 2, stage = Stage.Failed)
        var retryId: Long? = null
        val catalog = MarketViewModel(CatalogRepository { ModelsResponse(emptyList(), PageMetadata()) })
        compose.setContent {
            MarketScreen(catalog, AuthState.Disconnected(), {}, {}, {}, {}, listOf(failed, ready),
                onInstall = {}, onCancel = {}, onRetry = { retryId = it.id },
                textModels = TextModelState(TextStage.Ready, TextModel.TwoB), canRemoveText = true,
                onDownloadText = {}, onPauseText = {}, onRemoveText = {})
        }
        compose.onNodeWithText("Library").performClick()
        val rows = listOf("텍스트 모델", TextModel.Bundled.label, TextModel.TwoB.label,
            "이미지 모델", "DreamShaper 8", "DreamShaper", "설치 작업", "Sketch")
        val positions = rows.map { compose.onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top }
        assertTrue(positions.zipWithNext().all { (first, second) -> first < second })
        val names = listOf(TextModel.Bundled.label, TextModel.TwoB.label, "DreamShaper 8", "DreamShaper", "Sketch")
        val thumbnails = compose.onAllNodesWithTag("model-thumbnail", useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(names.size, thumbnails.size)
        compose.onAllNodesWithText("Civitai", substring = true, useUnmergedTree = true).assertCountEquals(2)
        names.zip(thumbnails).forEach { (name, thumbnail) ->
            val title = compose.onNodeWithText(name, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue(thumbnail.boundsInRoot.right <= title.left)
            assertTrue(thumbnail.boundsInRoot.top < title.bottom && title.top < thumbnail.boundsInRoot.bottom)
        }
        compose.onNode(hasText(TextModel.Bundled.label) and hasText("default")).assertIsDisplayed()
        compose.onNode(hasText("DreamShaper 8") and hasText("default")).assertIsDisplayed()
        compose.onNode(hasText("DreamShaper") and hasText("default")).assertDoesNotExist()
        compose.onAllNodesWithText("설치됨", substring = true).assertCountEquals(2)
        compose.onNodeWithText("사용 중", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Sketch").performClick()
        compose.onNodeWithText("다시 시도").performClick()
        assertEquals(2L, retryId)
    }

    @Test fun libraryShowsDefaultAndOpensImageMarketWhenEmpty() {
        val catalog = MarketViewModel(CatalogRepository { ModelsResponse(emptyList(), PageMetadata()) })
        var details = 0
        compose.setContent {
            MarketScreen(catalog, AuthState.Disconnected(), {}, {}, {}, { details++ }, emptyList(),
                onInstall = {}, onCancel = {}, onRetry = {}, textModels = TextModelState(TextStage.Missing),
                canRemoveText = true, onDownloadText = {}, onPauseText = {}, onRemoveText = {})
        }
        compose.onNodeWithText("Library").performClick()
        compose.onNode(hasText(TextModel.Bundled.label) and hasText("default")).performClick()
        compose.onNode(hasText("DreamShaper 8") and hasText("앱에 포함된 모델")).assertIsDisplayed()
        assertEquals(1, details)
        compose.onNodeWithText("설치됨").assertDoesNotExist()
        compose.onNodeWithText(TextModel.TwoB.label).assertDoesNotExist()
        compose.onNodeWithText("설치 작업").assertDoesNotExist()
        compose.onNodeWithText("이미지 모델 둘러보기").performClick()
        compose.onNodeWithText("Image").assertIsSelected()
        compose.onNodeWithText("Text").performClick()
        compose.onNode(hasText(TextModel.Bundled.label) and hasText("default")).assertIsDisplayed()
    }

    @Test fun resumedTextModelMovesFromJobsToInstalledModels() {
        val catalog = MarketViewModel(CatalogRepository { ModelsResponse(emptyList(), PageMetadata()) })
        var state by mutableStateOf(TextModelState(TextStage.Paused, bytes = 1024))
        compose.setContent {
            MarketScreen(catalog, AuthState.Disconnected(), {}, {}, {}, {}, emptyList(),
                onInstall = {}, onCancel = {}, onRetry = {}, textModels = state, canRemoveText = true,
                onDownloadText = { state = TextModelState(TextStage.Ready) }, onPauseText = {}, onRemoveText = {})
        }
        compose.onNodeWithText("Library").performClick()
        fun top(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.top
        assertTrue(top("설치 작업") < top(TextModel.TwoB.label))
        compose.onNodeWithContentDescription("다운로드 이어받기").performClick()
        compose.onNodeWithText("설치 작업").assertDoesNotExist()
        assertTrue(top(TextModel.TwoB.label) < top("이미지 모델"))
        compose.onNodeWithText("삭제").performClick()
        compose.onNodeWithText("Qwen3.5 2B를 삭제할까요?").assertIsDisplayed()
    }

    @Test fun onlyFinalConfirmationSubmitsTheSelectedOptions() {
        val file = FileDto(31, "model.safetensors", "Model", 128.0, "https://civitai.com/file",
            metadata = FileMetadata("SafeTensor", "pruned", "fp16"))
        val preview = "https://image.civitai.com/preview.jpg"
        val version = VersionDto(21, "v1", "SD 1.5", "Standard", "2026-01-01T00:00:00Z",
            files = listOf(file), images = listOf(ImageDto(preview, "image")))
        val model = ModelDto(11, "테스트 모델", "Checkpoint", "Public", modelVersions = listOf(version))
        val catalog = MarketViewModel(CatalogRepository { ModelsResponse(listOf(model), PageMetadata()) })
        val installs = mutableListOf<InstallRequest>()
        compose.setContent {
            MarketScreen(catalog, AuthState.Connected(CivitaiProfile("1", "muse"), true),
                {}, {}, {}, {}, emptyList(), onInstall = { installs.add(it) }, onCancel = {}, onRetry = {},
                textModels = TextModelState(), canRemoveText = true, onDownloadText = {}, onPauseText = {}, onRemoveText = {})
        }
        compose.onNodeWithText("테스트 모델").performClick()
        val hqq = compose.onNodeWithContentDescription("HQQ 보정 횟수")
        hqq.assertDoesNotExist()
        compose.onNodeWithText("변환 후 원본 보관").assertDoesNotExist()
        compose.onNodeWithText("고급 옵션").performClick()
        hqq.assertRangeInfoEquals(androidx.compose.ui.semantics.ProgressBarRangeInfo(10f, 0f..20f, 3))
        compose.onNodeWithText("LCM LoRA 적용").assertIsOn()
        compose.onNodeWithText("변환 후 원본 보관").assertIsOff()
        compose.onNodeWithContentDescription("닫기").performClick()
        assertEquals(0, installs.size)
        compose.onNodeWithText("테스트 모델").performClick()
        compose.onNodeWithText("고급 옵션").performClick()
        hqq.performSemanticsAction(SemanticsActions.SetProgress) { it(5f) }
        compose.onNodeWithText("LCM LoRA 적용").performClick()
        compose.onNodeWithText("변환 후 원본 보관").performClick()
        compose.onNodeWithText("고급 옵션").performClick()
        hqq.assertDoesNotExist()
        compose.onNodeWithText("다운로드  ·  약 ", substring = true).performScrollTo().performClick()
        assertEquals(InstallRequest(11, 21, 31, "테스트 모델", "v1", 131072, null, 5, false, true, preview), installs.single())
    }

    @Test fun signedOutCatalogRetriesIndependentlyOfConnectingAndDisconnecting() {
        var requests = 0
        val version = VersionDto(21, "v1", "SD 1.5", "Standard", "2026-01-01T00:00:00Z",
            files = listOf(FileDto(31, "model.safetensors", "Model", 128.0, "https://civitai.com/file",
                metadata = FileMetadata("SafeTensor", "pruned", "fp16"))))
        val model = ModelDto(11, "테스트 체크포인트", "Checkpoint", "Public", modelVersions = listOf(version))
        val catalog = MarketViewModel(CatalogRepository {
            if (++requests == 1) throw IOException()
            ModelsResponse(listOf(model), PageMetadata())
        })
        compose.setContent {
            var account by remember { mutableStateOf<AuthState>(AuthState.Disconnected()) }
            MarketScreen(catalog, account,
                onConnect = { account = AuthState.Connected(CivitaiProfile("123", "muse")) },
                onRetryAuth = {}, onDisconnect = { account = AuthState.Disconnected() }, onBundledDetails = {},
                installs = emptyList(), onInstall = {}, onCancel = {}, onRetry = {},
                textModels = TextModelState(), canRemoveText = true, onDownloadText = {}, onPauseText = {}, onRemoveText = {})
        }
        compose.onNodeWithText("다시 시도").performClick()
        compose.onNodeWithText("테스트 체크포인트").assertIsDisplayed()
        compose.onNodeWithText("Civitai 연결").performClick()
        compose.onNodeWithText("@muse").performClick()
        compose.onNodeWithText("연결 해제").performClick()
        compose.onNodeWithText("Civitai 연결").assertIsDisplayed()
        compose.onNodeWithText("테스트 체크포인트").assertIsDisplayed()
        assertEquals(2, requests)
    }
}
