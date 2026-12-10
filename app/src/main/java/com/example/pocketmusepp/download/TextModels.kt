package com.example.pocketmusepp.download

import android.content.Context
import android.content.Intent
import android.os.storage.StorageManager
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.example.pocketmusepp.PocketMuseApp
import com.example.pocketmusepp.TextModel
import com.example.pocketmusepp.hasQwenPackage
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal enum class TextStage { Checking, Missing, Queued, Downloading, Pausing, Paused, Ready, Removing, Failed }

internal data class TextModelState(
    val stage: TextStage = TextStage.Checking,
    val selected: TextModel = TextModel.Bundled,
    val bytes: Long = 0,
    val error: String? = null,
) {
    val installed get() = stage == TextStage.Ready
    val percent get() = (100 * bytes / qwenBytes).toInt()
}

/** Main-thread actions own the selection and job. Only verified directories are selectable. */
internal class TextModels(private val app: PocketMuseApp, private val scope: CoroutineScope) {
    private val root get() = app.noBackupFilesDir.resolve(TextModel.TwoB.id)
    private val preferences by lazy { app.getSharedPreferences("text-model", Context.MODE_PRIVATE) }
    private val mutable = MutableStateFlow(TextModelState())
    val state = mutable.asStateFlow()
    private var active: Job? = null

    init {
        scope.launch { mutable.value = inspect() }
    }

    private suspend fun inspect(error: String? = null) = withContext(Dispatchers.IO) {
        val installed = root.resolve(QWEN_REVISION)
        val partial = root.resolve("partial")
        val selected = preferences.getString("selected", null)
        if (installed.hasQwenPackage()) {
            val model = if (selected == TextModel.TwoB.id) TextModel.TwoB else TextModel.Bundled
            return@withContext TextModelState(TextStage.Ready, model, qwenBytes, error)
        }
        if (selected == TextModel.TwoB.id) preferences.edit { remove("selected") }
        val bytes = partial.partialBytes()
        val problem = error ?: "모델 파일이 손상됐어요.".takeIf { installed.exists() }
        val stage = when {
            problem != null -> TextStage.Failed
            bytes > 0 -> TextStage.Paused
            else -> TextStage.Missing
        }
        TextModelState(stage, bytes = bytes, error = problem)
    }

    fun select(model: TextModel) {
        if (!state.value.installed) return
        mutable.update { it.copy(selected = model) }
        preferences.edit { putString("selected", model.id) }
    }

    fun enqueue() {
        if (state.value.stage !in listOf(TextStage.Missing, TextStage.Paused, TextStage.Failed)) return
        mutable.update { it.copy(stage = TextStage.Queued, error = null) }
        try {
            ContextCompat.startForegroundService(app, Intent(app, InstallService::class.java))
        } catch (_: IllegalStateException) {
            interrupted()
        } catch (_: SecurityException) {
            interrupted()
        }
    }

    fun interrupted() {
        if (state.value.stage == TextStage.Queued)
            mutable.update { it.copy(stage = TextStage.Failed, error = DownloadError.Interrupted.message) }
    }

    fun pause() {
        when (state.value.stage) {
            TextStage.Queued -> mutable.update { it.copy(stage = TextStage.Paused) }
            TextStage.Downloading -> {
                mutable.update { it.copy(stage = TextStage.Pausing) }
                active?.cancel()
            }
            else -> Unit
        }
    }

    suspend fun drain(notify: (Int) -> Unit) = coroutineScope {
        if (state.value.stage != TextStage.Queued) return@coroutineScope
        mutable.update { it.copy(stage = TextStage.Downloading) }
        var failure: String? = null
        val task = launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            try {
                val installed = root.resolve(QWEN_REVISION)
                if (installed.hasQwenPackage()) return@launch
                if (installed.exists() && !installed.deleteRecursively()) throw DownloadFailure(DownloadError.FileWrite)
                val storage = app.getSystemService(StorageManager::class.java)
                val available = storage.getAllocatableBytes(storage.getUuidForPath(app.noBackupFilesDir))
                if (available < qwenBytes - root.resolve("partial").partialBytes())
                    throw DownloadFailure(DownloadError.NoSpace)
                QwenTransfer().install(root) { bytes ->
                    mutable.update { it.copy(bytes = bytes) }
                    notify(state.value.percent)
                }
            } catch (e: IOException) {
                ensureActive()
                failure = (e as? DownloadFailure)?.code?.takeUnless { it == DownloadError.Forbidden }
                    ?.message ?: "Hugging Face에서 파일을 받지 못했어요."
            }
        }
        active = task
        try {
            task.join()
        } finally {
            // Service shutdown can cancel the first join while the HTTP call still owns the file.
            withContext(NonCancellable) {
                task.join()
                active = null
                val result = inspect(failure)
                mutable.value = if (state.value.stage == TextStage.Pausing && result.stage == TextStage.Missing) {
                    result.copy(stage = TextStage.Paused)
                } else result
            }
        }
    }

    fun remove() {
        if (state.value.stage !in listOf(TextStage.Ready, TextStage.Paused, TextStage.Failed)) return
        if (app.session.state.value.activeId != null) return
        select(TextModel.Bundled)
        mutable.value = TextModelState(TextStage.Removing)
        scope.launch {
            val removed = withContext(Dispatchers.IO) {
                root.deleteRecursively() && app.cacheDir.resolve(TextModel.TwoB.id).deleteRecursively()
            }
            mutable.value = inspect("파일을 삭제할 수 없어요.".takeUnless { removed })
        }
    }
}
