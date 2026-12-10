package com.example.pocketmusepp.download

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.decode.BitmapFactoryDecoder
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
import org.robolectric.annotation.GraphicsMode
import org.json.JSONObject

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

    @Test fun previousInstallsSurviveAddingThumbnails() = runBlocking {
        withContext(Dispatchers.IO) {
            val app = ApplicationProvider.getApplicationContext<PocketMuseApp>()
            val dbName = "thumbnail-migration.db"
            val schema = InstallTest::class.java.getResourceAsStream("/com.example.pocketmusepp.download.InstallDatabase/1.json")!!
                .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
            val table = schema.getJSONArray("entities").getJSONObject(0)
            app.openOrCreateDatabase(dbName, 0, null).use { old ->
                fun create(sql: String) = old.execSQL(sql.replace("\${TABLE_NAME}", "installs"))
                create(table.getString("createSql"))
                create(table.getJSONArray("indices").getJSONObject(0).getString("createSql"))
                old.execSQL("""INSERT INTO installs (id, stage, bytes, cleanupPending, modelId, modelVersionId,
                    fileId, modelName, versionName, estimatedBytes, iterations, lcm, keepSource)
                    VALUES (7, 'Ready', 0, 0, 1, 2, 3, 'A', 'B', 100, 10, 1, 0)""")
                old.version = 1
            }
            val migrated = Room.databaseBuilder(app, InstallDatabase::class.java, dbName).build()
            try {
                val installs = migrated.installs()
                val original = ModelInstall(request, id = 7, stage = Stage.Ready)
                assertEquals(original, installs.withoutThumbnail().single())
                val url = "https://example.test/preview"
                installs.markThumbnailSaved(7, url)
                assertEquals(original.copy(request = request.copy(thumbnailUrl = url), hasThumbnail = true), installs.get(7))
                assertTrue(installs.withoutThumbnail().isEmpty())
            } finally {
                migrated.close()
            }
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @OptIn(DelicateCoilApi::class)
    @Test fun thumbnailRemainsReadableWithoutItsSourceAndMissingArtworkIsOptional() = runBlocking {
        withContext(Dispatchers.IO) {
            val app = ApplicationProvider.getApplicationContext<PocketMuseApp>()
            // Robolectric's native ImageDecoder cannot decode a FileSource on Windows.
            val loader = ImageLoader.Builder(app).components { add(BitmapFactoryDecoder.Factory()) }.build()
            SingletonImageLoader.setUnsafe(loader)
            val source = folder.newFile("preview.png")
            source.outputStream().use {
                Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/preview.png") { exchange ->
                exchange.responseHeaders.add("Content-Type", "image/png")
                exchange.sendResponseHeaders(200, source.length())
                exchange.responseBody.use { it.write(source.readBytes()) }
            }
            server.start()
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val item = ModelInstall(request.copy(thumbnailUrl = "$baseUrl/preview.png"), id = 34)
            val file = item.thumbnailFile(app)
            file.parentFile!!.mkdirs()
            try {
                assertTrue(item.saveThumbnail(app))
                assertFalse(item.saveThumbnail(app, "$baseUrl/absent"))
            } finally {
                server.stop(0)
                SingletonImageLoader.reset()
                loader.shutdown()
            }
            assertTrue(source.delete())
            val saved = BitmapFactory.decodeFile(file.absolutePath)
            assertTrue(saved.width in 1..256 && saved.height in 1..256)
            assertFalse(item.copy(request = request).saveThumbnail(app))
        }
    }

    @Test fun onlyRegisteredLcmWithMatchingFilesIsSelectable() {
        val root = folder.root
        val dir = root.resolve("models/7/converted")
        assertTrue(dir.mkdirs())
        val manifest = org.json.JSONObject().put("template", TEMPLATE_ID)
        for ((name, size) in outputSizes) {
            java.io.RandomAccessFile(dir.resolve(name), "rw").use { it.setLength(size) }
            manifest.put(name, org.json.JSONObject().put("bytes", size).put("sha256", "a".repeat(64)))
        }
        val item = ModelInstall(request, 7, Stage.Ready, outputFiles = manifest.toString())
        assertNull(item.lcmOutput(root))
        dir.resolve("template.sha256").writeText(TEMPLATE_ID)
        assertEquals(dir, item.lcmOutput(root))
        for (stage in Stage.entries - Stage.Ready) assertNull(item.copy(stage = stage).lcmOutput(root))
        assertNull(item.copy(request = request.copy(lcm = false)).lcmOutput(root))
        assertNull(item.copy(outputFiles = "{}").lcmOutput(root))
        dir.resolve("unet.mnn").delete()
        assertNull(item.lcmOutput(root))
    }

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
