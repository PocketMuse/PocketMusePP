package com.example.pocketmusepp

import android.app.Application
import androidx.room.Room
import com.example.pocketmusepp.download.InstallDatabase
import com.example.pocketmusepp.download.ModelInstalls
import com.example.pocketmusepp.download.TextModels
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
    internal val textModels by lazy { TextModels(this, appScope) }
    internal val computeGate = ComputeGate()
    internal val gallery by lazy {
        val db = Room.databaseBuilder(this, GalleryDatabase::class.java, "gallery.db").build()
        GalleryRepository(contentResolver, db.images())
    }
    internal val session by lazy {
        val engines = TextModel.entries.associateWith { ChatEngine(this, it) }
        val harnesses = engines.mapValues { ChatHarness(it.value, config = HarnessConfig.Q) }
        ChatSession(ConversationStore(File(filesDir, "conversations"), gallery), computeGate, harnesses::getValue) {
            model, payload, stop -> engines.getValue(model).generate(payload, stop)
        }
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
