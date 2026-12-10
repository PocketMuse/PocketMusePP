package com.example.pocketmusepp.auth

import net.openid.appauth.TokenResponse
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CivitaiScopeTest {
    @Test fun appAuthReceivesCivitaiBitmaskAsAnArrayString() {
        val request = CivitaiOAuth.exchangeRequest(BrowserResult.Code("state", "code", "a".repeat(64)))
        fun scope(json: String) = TokenResponse.Builder(request).fromResponseJsonString(
            """{"access_token":"synthetic","token_type":"Bearer","expires_in":3600,"scope":$json}"""
        ).build().scope

        assertEquals("""["5"]""", scope("""["5"]"""))
        assertTrue(grantsModelsRead(scope("""["5"]""")))
        assertFalse(grantsModelsRead(scope("""["1"]""")))
        assertTrue(grantsModelsRead(scope(""""5"""")))
        assertTrue(grantsModelsRead(scope(""""UserRead ModelsRead"""")))
    }

    @Test fun malformedOrMissingPermissionDoesNotAuthorizeDownloads() {
        for (scope in listOf(null, "", "1", "-1", "+5", """["+5"]""", "ModelsReadExtra", "[]", """["1","5"]""", "[broken")) {
            assertFalse(scope, grantsModelsRead(scope))
        }
    }
}
