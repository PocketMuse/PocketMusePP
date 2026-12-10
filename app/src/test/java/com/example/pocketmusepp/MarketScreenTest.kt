package com.example.pocketmusepp

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.pocketmusepp.auth.AuthState
import com.example.pocketmusepp.auth.CivitaiProfile
import com.example.pocketmusepp.catalog.*
import com.example.pocketmusepp.ui.MarketScreen
import com.example.pocketmusepp.download.InstallRequest
import com.example.pocketmusepp.download.TextModelState
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ko-rKR-w393dp-h852dp")
class MarketScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun onlyFinalConfirmationSubmitsTheSelectedOptions() {
        val file = FileDto(31, "model.safetensors", "Model", 128.0, "https://civitai.com/file",
            metadata = FileMetadata("SafeTensor", "pruned", "fp16"))
        val version = VersionDto(21, "v1", "SD 1.5", "Standard", "2026-01-01T00:00:00Z", files = listOf(file))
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
        assertEquals(InstallRequest(11, 21, 31, "테스트 모델", "v1", 131072, null, 5, false, true), installs.single())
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
