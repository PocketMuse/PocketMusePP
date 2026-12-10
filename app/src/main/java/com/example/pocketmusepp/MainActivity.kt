package com.example.pocketmusepp

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.browser.auth.AuthTabIntent
import androidx.browser.customtabs.CustomTabsClient
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.pocketmusepp.auth.BrowserResult
import com.example.pocketmusepp.auth.CivitaiOAuth
import com.example.pocketmusepp.catalog.MarketViewModel
import com.example.pocketmusepp.ui.MarketScreen
import androidx.compose.runtime.getValue
import net.openid.appauth.AuthorizationService

class MainActivity : ComponentActivity() {
    private val app get() = application as PocketMuseApp
    private val auth get() = app.authManager
    private val market by viewModels<MarketViewModel> { MarketViewModel.Factory }
    private var browserService: AuthorizationService? = null
    private var authTabVerifier: String? = null
    private val authTab = AuthTabIntent.registerActivityResultLauncher(this) { result ->
        val verifier = authTabVerifier
        authTabVerifier = null
        val state = auth.pendingAuthorizationState
        if (verifier != null && state != null) {
            auth.finishAuthorization(CivitaiOAuth.authTabResult(result.resultCode, result.resultUri, state, verifier))
        }
    }
    private val browser = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        releaseBrowserService()
        auth.pendingAuthorizationState?.let { expectedState ->
            auth.finishAuthorization(CivitaiOAuth.browserResult(result, expectedState))
        }
    }

    private val chat: ChatViewModel by viewModels()
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) chat.session.stop()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        auth.restoreAuthorization(savedInstanceState?.getString(AUTHORIZATION_STATE))
        authTabVerifier = savedInstanceState?.getString(AUTH_TAB_VERIFIER)
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent {
            PocketMuse(chat) { onBundledDetails ->
                val account by auth.state.collectAsStateWithLifecycle()
                MarketScreen(market, account, ::connectCivitai, auth::retrySession, auth::disconnect, onBundledDetails)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(this, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStop() {
        if (!isChangingConfigurations) chat.session.stop()
        unregisterReceiver(screenOff)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        auth.onForeground()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(AUTHORIZATION_STATE, auth.pendingAuthorizationState)
        outState.putString(AUTH_TAB_VERIFIER, authTabVerifier)
    }

    override fun onDestroy() {
        releaseBrowserService()
        super.onDestroy()
    }

    private fun connectCivitai() {
        val request = CivitaiOAuth.authorizationRequest()
        if (!auth.beginAuthorization(checkNotNull(request.state))) return
        try {
            val provider = CustomTabsClient.getPackageName(this, null)
            if (provider != null && CustomTabsClient.isAuthTabSupported(this, provider)) {
                authTabVerifier = checkNotNull(request.codeVerifier)
                val tab = AuthTabIntent.Builder().build()
                tab.intent.setPackage(provider)
                tab.launch(authTab, request.toUri(), checkNotNull(request.redirectUri.host),
                    checkNotNull(request.redirectUri.path))
            } else {
                val service = AuthorizationService(this).also { browserService = it }
                browser.launch(service.getAuthorizationRequestIntent(request))
            }
        } catch (_: ActivityNotFoundException) {
            authTabVerifier = null
            releaseBrowserService()
            auth.finishAuthorization(BrowserResult.Failed)
        }
    }

    private fun releaseBrowserService() {
        browserService?.dispose()
        browserService = null
    }

    private companion object {
        const val AUTHORIZATION_STATE = "civitai.authorizationState"
        const val AUTH_TAB_VERIFIER = "civitai.authTabVerifier"
    }
}
