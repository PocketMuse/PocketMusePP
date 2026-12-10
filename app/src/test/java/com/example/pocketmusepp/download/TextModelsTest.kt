package com.example.pocketmusepp.download

import androidx.test.core.app.ApplicationProvider
import com.example.pocketmusepp.PocketMuseApp
import com.example.pocketmusepp.TextModel
import java.io.RandomAccessFile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TextModelsTest {
    @Test fun onlyPublishedFilesAreSelectableAndRemovalRestoresTheDefault() = runBlocking {
        withTimeout(10000) {
            val app = ApplicationProvider.getApplicationContext<PocketMuseApp>()
            val root = app.noBackupFilesDir.resolve(TextModel.TwoB.id)
            val partial = root.resolve("partial").apply { mkdirs() }
            // Sparse files stand in for the already verified package. This test never calls JNI.
            qwenFiles.forEach { part ->
                RandomAccessFile(partial.resolve(part.name), "rw").use { it.setLength(part.size) }
            }
            suspend fun restored() = TextModels(app, this).also { models ->
                models.state.first { it.stage != TextStage.Checking }
            }
            val paused = restored()
            assertEquals(TextStage.Paused, paused.state.value.stage)
            paused.select(TextModel.TwoB)
            assertEquals(TextModel.Bundled, paused.state.value.selected)
            assertTrue(partial.renameTo(root.resolve(QWEN_REVISION)))
            val ready = restored()
            assertTrue(ready.state.value.installed)
            ready.select(TextModel.TwoB)
            val selected = restored()
            assertEquals(TextModel.TwoB, selected.state.value.selected)
            selected.remove()
            selected.state.first { it.stage == TextStage.Missing }
            assertFalse(root.exists())
            assertEquals(TextModel.Bundled, restored().state.value.selected)
        }
        Unit
    }
}
