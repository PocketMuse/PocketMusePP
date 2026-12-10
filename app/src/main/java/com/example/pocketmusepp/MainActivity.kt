package com.example.pocketmusepp

import android.Manifest
import android.os.Build
import android.content.pm.PackageManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.widget.Toast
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.pocketmusepp.auth.AuthState
import com.example.pocketmusepp.download.InstallRequest
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import com.example.pocketmusepp.auth.BrowserResult
import com.example.pocketmusepp.auth.CivitaiOAuth
import com.example.pocketmusepp.catalog.MarketViewModel
import com.example.pocketmusepp.ui.MarketScreen
import androidx.compose.runtime.getValue
import net.openid.appauth.AuthorizationService

@Serializable
private data class PendingInstall(val request: InstallRequest, val retryId: Long? = null)

class MainActivity : ComponentActivity() {
    private var pendingInstall: PendingInstall? = null
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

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
            finishBrowserAuthorization(CivitaiOAuth.authTabResult(result.resultCode, result.resultUri, state, verifier))
        }
    }
    private val browser = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        releaseBrowserService()
        auth.pendingAuthorizationState?.let { expectedState ->
            finishBrowserAuthorization(CivitaiOAuth.browserResult(result, expectedState))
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
        pendingInstall = savedInstanceState?.getString(PENDING_INSTALL)?.let { Json.decodeFromString(it) }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                auth.state.collect { state ->
                    val pending = pendingInstall ?: return@collect
                    if (state == AuthState.Connecting || state == AuthState.Initializing) return@collect
                    pendingInstall = null
                    if (state is AuthState.Connected && state.modelsRead) {
                        startInstall(pending)
                    } else {
                        val message = when (state) {
                            is AuthState.Connected -> R.string.download_permission_missing
                            is AuthState.Disconnected -> R.string.download_login_cancelled
                            else -> R.string.download_login_failed
                        }
                        Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent {
            PocketMuse(chat) { onBundledDetails ->
                val account by auth.state.collectAsStateWithLifecycle()
                val installs by app.installs.items.collectAsStateWithLifecycle()
                val textModels by app.textModels.state.collectAsStateWithLifecycle()
                val session by chat.session.state.collectAsStateWithLifecycle()
                MarketScreen(market, account, { connectCivitai() }, auth::retrySession, auth::disconnect, onBundledDetails,
                    textModels = textModels, canRemoveText = session.activeId == null,
                    onDownloadText = {
                        app.textModels.enqueue()
                        requestNotifications()
                    },
                    onPauseText = app.textModels::pause, onRemoveText = app.textModels::remove,
                    installs = installs,
                    restoreThumbnails = app.installs::restoreThumbnails,
                    onInstall = { requestInstall(PendingInstall(it)) },
                    onCancel = app.installs::cancel,
                    onRetry = {
                        val pending = PendingInstall(it.request, it.id)
                        if (it.sourceHash != null) startInstall(pending) else requestInstall(pending)
                    })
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
        app.installs.recover()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(AUTHORIZATION_STATE, auth.pendingAuthorizationState)
        outState.putString(AUTH_TAB_VERIFIER, authTabVerifier)
        pendingInstall?.let { outState.putString(PENDING_INSTALL, Json.encodeToString(it)) }
    }

    override fun onDestroy() {
        releaseBrowserService()
        super.onDestroy()
    }

    private fun finishBrowserAuthorization(result: BrowserResult) {
        if (result == BrowserResult.Canceled && pendingInstall != null) {
            pendingInstall = null
            Toast.makeText(this, R.string.download_login_cancelled, Toast.LENGTH_LONG).show()
        }
        auth.finishAuthorization(result)
    }

    private fun requestInstall(pending: PendingInstall) {
        if ((auth.state.value as? AuthState.Connected)?.modelsRead == true) {
            startInstall(pending)
        } else {
            connectCivitai(pending)
        }
    }

    private fun startInstall(pending: PendingInstall) {
        if (pending.retryId == null) app.installs.enqueue(pending.request) else app.installs.retry(pending.retryId)
        requestNotifications()
    }

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun connectCivitai(pending: PendingInstall? = null) {
        val request = CivitaiOAuth.authorizationRequest()
        if (!auth.beginAuthorization(checkNotNull(request.state))) {
            if (pending != null) Toast.makeText(this, R.string.download_login_failed, Toast.LENGTH_LONG).show()
            return
        }
        pendingInstall = pending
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
        const val PENDING_INSTALL = "market.pendingInstall"
        const val AUTHORIZATION_STATE = "civitai.authorizationState"
        const val AUTH_TAB_VERIFIER = "civitai.authTabVerifier"
    }
}
