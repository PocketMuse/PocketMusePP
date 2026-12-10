package com.example.pocketmusepp.download

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.pocketmusepp.PocketMuseApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
internal class InstallTest {
    @get:Rule val folder = TemporaryFolder()
    private val db by lazy {
        Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), InstallDatabase::class.java).build()
    }
    private val dao get() = db.installs()
    private val request = InstallRequest(1, 2, 3, "A", "B", 100, null)

    @After fun close() = db.close()

    @Test fun duplicateConfirmationAndCancellationAreDurable() = runBlocking {
        withContext(Dispatchers.IO) {
            val id = dao.insert(ModelInstall(request))
            assertEquals(-1L, dao.insert(ModelInstall(request.copy(iterations = 0))))
            val queued = dao.unfinished().single()
            assertEquals(10, queued.request.iterations)
            assertTrue(queued.request.lcm)
            assertFalse(queued.request.keepSource)
            assertEquals(1, dao.cancel(id))
            assertFalse(dao.advance(queued.copy(stage = Stage.Converting)))
            assertEquals(Stage.Cancelled, dao.get(id)?.stage)
            assertEquals(1, dao.retry(id))
            assertTrue(dao.advance(queued.copy(stage = Stage.Downloading)))
            assertEquals(1, dao.cancel(id))
            assertFalse(dao.advance(queued.copy(stage = Stage.Converting)))
            assertEquals(Stage.Cancelling, dao.get(id)?.stage)
        }
    }

    @Test fun successfulRegistrationPrecedesOptionalCleanup() = runBlocking {
        withContext(Dispatchers.IO) {
            for (keep in listOf(false, true)) {
                val item = ModelInstall(request.copy(fileId = if (keep) 4 else 3, keepSource = keep))
                val id = dao.insert(item)
                val source = folder.newFile()
                val ready = item.copy(id = id, stage = Stage.Ready, outputFiles = "{}", cleanupPending = !keep)
                dao.update(ready)
                finishCleanup(dao, ready, source)
                assertEquals(keep, source.exists())
                assertFalse(dao.get(id)!!.cleanupPending)
                assertEquals(Stage.Ready, dao.get(id)!!.stage)
            }
        }
    }

    @Test fun missingPublishedOutputOnRestartNeverDeletesTheSource() = runBlocking {
        withContext(Dispatchers.IO) {
            val app = ApplicationProvider.getApplicationContext<PocketMuseApp>()
            val item = ModelInstall(request, stage = Stage.Ready, outputFiles = "{}", cleanupPending = true)
            val id = dao.insert(item)
            val dir = app.noBackupFilesDir.resolve("models/$id")
            dir.mkdirs()
            val source = dir.resolve("checkpoint.safetensors")
            source.writeText("retained")
            InstallRunner(app, dao).run(item.copy(id = id)) {}
            assertEquals("retained", source.readText())
            assertEquals(Stage.Failed, dao.get(id)!!.stage)
            assertEquals(DownloadError.Output, dao.get(id)!!.error)
        }
    }
}
