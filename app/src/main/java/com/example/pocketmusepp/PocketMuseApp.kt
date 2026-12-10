package com.example.pocketmusepp

import android.app.Application
import com.example.pocketmusepp.auth.AppAuthRemote
import com.example.pocketmusepp.auth.AuthManager
import com.example.pocketmusepp.auth.KeystoreSessionStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import net.openid.appauth.internal.AppAuthLogging

class PocketMuseApp : Application() {
    internal val session by lazy {
        ChatSession(ConversationStore(File(filesDir, "conversations")), ChatEngine(this)::generate)
    }
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val authManager by lazy {
        AuthManager(
            appScope,
            KeystoreSessionStore(this),
            AppAuthRemote(this)
        )
    }
    override fun onCreate() {
        super.onCreate()
        AppAuthLogging.disable()
    }
}
