package com.example.pocketmusepp

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.pocketmusepp.auth.AuthState
import com.example.pocketmusepp.auth.CivitaiProfile
import com.example.pocketmusepp.catalog.*
import com.example.pocketmusepp.ui.MarketScreen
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
                onRetryAuth = {}, onDisconnect = { account = AuthState.Disconnected() }, onBundledDetails = {})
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
