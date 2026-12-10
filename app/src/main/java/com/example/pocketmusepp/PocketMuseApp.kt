package com.example.pocketmusepp

import android.app.Application
import androidx.room.Room
import com.example.pocketmusepp.download.InstallDatabase
import com.example.pocketmusepp.download.ModelInstalls
import com.example.pocketmusepp.auth.AppAuthRemote
import com.example.pocketmusepp.auth.AuthManager
import com.example.pocketmusepp.auth.KeystoreSessionStore
import pocketmuse.harness.ChatHarness
import pocketmuse.harness.HarnessConfig
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import net.openid.appauth.internal.AppAuthLogging

class PocketMuseApp : Application() {
    internal val installDatabase by lazy {
        Room.databaseBuilder(this, InstallDatabase::class.java, "model-installs.db").build()
    }
    internal val installs by lazy { ModelInstalls(this, installDatabase.installs(), appScope) }
    internal val computeGate = ComputeGate()
    internal val imageCache by lazy { ImageCache(cacheDir.resolve("chat-images")) }
    internal val session by lazy {
        val engine = ChatEngine(this)
        val harness = ChatHarness(engine, config = HarnessConfig.Q)
        ChatSession(ConversationStore(File(filesDir, "conversations"), imageCache), computeGate, harness, engine::generate)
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
