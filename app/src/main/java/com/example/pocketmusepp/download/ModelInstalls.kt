package com.example.pocketmusepp.download

import android.content.Intent
import androidx.core.content.ContextCompat
import com.example.pocketmusepp.PocketMuseApp
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class ModelInstalls(
    private val app: PocketMuseApp,
    private val dao: InstallDao,
    private val scope: CoroutineScope
) {
    val items = dao.observe().stateIn(scope, SharingStarted.Eagerly, emptyList())
    private val runner = InstallRunner(app, dao)
    private val serial = Mutex()
    private var active: Pair<Long, Job>? = null

    fun enqueue(request: InstallRequest) = schedule {
        dao.insert(ModelInstall(request)) != -1L
    }

    fun retry(id: Long) = schedule { dao.retry(id) == 1 }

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
