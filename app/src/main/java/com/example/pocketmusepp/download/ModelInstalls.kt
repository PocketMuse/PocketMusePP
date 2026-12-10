package com.example.pocketmusepp.download

import android.content.Intent
import androidx.core.content.ContextCompat
import com.example.pocketmusepp.PocketMuseApp
import com.example.pocketmusepp.ImageRuntime
import com.example.pocketmusepp.AndroidImageEngine
import com.example.pocketmusepp.ImageSelection
import com.example.pocketmusepp.catalog.CivitaiApi
import java.io.File
import java.io.IOException
import org.json.JSONException
import org.json.JSONObject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal fun ModelInstall.lcmOutput(root: File): File? {
    if (stage != Stage.Ready || !request.lcm || outputFiles == null) return null
    val dir = root.resolve("models/$id/converted")
    return try {
        val registered = JSONObject(outputFiles)
        dir.takeIf {
            registered.getString("template") == TEMPLATE_ID && hasExpectedLayout(dir) &&
                outputSizes.all { (name, bytes) -> registered.getJSONObject(name).getLong("bytes") == bytes &&
                    registered.getJSONObject(name).getString("sha256").length == 64 }
        }
    } catch (_: JSONException) {
        null
    } catch (_: IOException) {
        null
    }
}

internal class ModelInstalls(
    private val app: PocketMuseApp,
    private val dao: InstallDao,
    private val scope: CoroutineScope
) {
    val items = dao.observe().map { list ->
        list.filterNot { it.request == BundledDreamShaper.legacyFixture }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())
    private val runtime = ImageRuntime(app)
    private val bundled = ImageSelection(BundledDreamShaper.NAME,
        AndroidImageEngine(runtime, BundledDreamShaper.ID) { stop -> BundledDreamShaper.prepare(app, stop) },
        BundledDreamShaper.ITERATIONS)
    val imageModels = items.map { installs ->
        listOf(bundled) + installs.mapNotNull { item ->
            item.lcmOutput(app.noBackupFilesDir) ?: return@mapNotNull null
            ImageSelection("${item.request.modelName} ${item.request.versionName}",
                AndroidImageEngine(runtime, item.id.toString()) { stop ->
                    val current = dao.get(item.id)
                    val output = current?.lcmOutput(app.noBackupFilesDir)
                    check(output != null && current.outputFiles == verifiedOutput(output, currentCoroutineContext().job) {
                        check(!stop.cancelled)
                    }) { "설치된 LCM 모델을 확인할 수 없어요. Market의 Library에서 확인해 주세요." }
                    output
                }, item.request.iterations)
        }
    }.flowOn(Dispatchers.IO).stateIn(scope, SharingStarted.WhileSubscribed(), listOf(bundled))

    private val runner = InstallRunner(app, dao)
    private val catalog by lazy { CivitaiApi() }
    private val thumbnailLock = Mutex()
    private val serial = Mutex()
    private var active: Pair<Long, Job>? = null

    fun enqueue(request: InstallRequest) = schedule {
        dao.insert(ModelInstall(request)) != -1L
    }

    fun retry(id: Long) = schedule { dao.retry(id) == 1 }

    suspend fun restoreThumbnails() = withContext(Dispatchers.IO) {
        thumbnailLock.withLock {
            for (item in dao.withoutThumbnail()) {
                if (item.request == BundledDreamShaper.legacyFixture) continue
                val url = item.request.thumbnailUrl ?: try {
                    catalog.thumbnail(item.request.modelVersionId, item.request.fileId)
                } catch (_: IOException) { null }
                if (url != null && item.saveThumbnail(app, url)) dao.markThumbnailSaved(item.id, url)
            }
        }
    }

    fun recover() {
        if (active == null) schedule { dao.unfinished().isNotEmpty() }
    }

    private fun schedule(prepare: () -> Boolean) {
        scope.launch {
            if (!withContext(Dispatchers.IO) { prepare() }) return@launch
            try {
                ContextCompat.startForegroundService(app, Intent(app, InstallService::class.java))
            } catch (_: IllegalStateException) {
                markInterrupted()
            } catch (_: SecurityException) {
                markInterrupted()
            }
        }
    }

    fun markInterrupted() {
        scope.launch(Dispatchers.IO) {
            serial.withLock {
                for (item in dao.unfinished()) {
                    if (item.stage.pending)
                        dao.advance(item.copy(stage = Stage.Failed, error = DownloadError.Interrupted))
                }
            }
        }
    }

    fun cancel(id: Long) {
        scope.launch {
            if (withContext(Dispatchers.IO) { dao.cancel(id) } == 1) {
                active?.takeIf { it.first == id }?.second?.cancel()
            }
        }
    }

    suspend fun drain(show: (ModelInstall) -> Unit) = serial.withLock {
        val pending = withContext(Dispatchers.IO) { dao.unfinished() }
        for (entry in pending) {
            coroutineScope {
                val task = launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                    val current = dao.get(entry.id) ?: return@launch
                    if (current.stage.pending || current.stage == Stage.Cancelling || current.cleanupPending)
                        runner.run(current, show)
                }
                active = entry.id to task
                try {
                    task.join()
                } finally {
                    active = null
                    withContext(NonCancellable + Dispatchers.IO) {
                        val item = dao.get(entry.id)
                        if (item?.stage == Stage.Cancelling) dao.update(item.copy(stage = Stage.Cancelled))
                    }
                }
            }
        }
    }
}
