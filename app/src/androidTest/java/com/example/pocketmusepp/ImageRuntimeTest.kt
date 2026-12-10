package com.example.pocketmusepp

import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import com.example.pocketmusepp.download.BundledDreamShaper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import pocketmuse.harness.StopSignal

class ImageRuntimeTest {
    @Test fun fixedLcmGenerationEditAndCancel() {
        val app = ApplicationProvider.getApplicationContext<PocketMuseApp>()
        assumeTrue(app.packageName.endsWith(".installcheck"))
        val model = runBlocking(Dispatchers.IO) {
            app.computeGate.run { BundledDreamShaper.prepare(app, StopSignal()) }
        }
        val runtime = ImageRuntime(app)
        val events = mutableListOf<String>()
        fun checkImage(png: ByteArray) {
            val bitmap = checkNotNull(BitmapFactory.decodeByteArray(png, 0, png.size))
            assertEquals(512, bitmap.width)
            assertEquals(512, bitmap.height)
            bitmap.recycle()
        }
        fun run(source: ByteArray?, cancel: Boolean = false): ByteArray? {
            events.clear()
            val stop = StopSignal()
            return runtime.run(model, if (source == null) "a gray tabby cat" else "a golden tabby cat",
                4, UInt.MAX_VALUE, source, source?.let { 0.9 }, stop, ImageObserver(
                    { phase, done, total -> events += "$phase $done/$total" },
                    { png ->
                        checkImage(png)
                        events += "preview"
                        if (cancel) stop.cancel()
                    }))
        }
        fun verify() {
            assertTrue(events.contains("encoding 1/1"))
            assertTrue(events.contains("denoising 4/4"))
            assertEquals(4, events.count { it == "preview" })
            assertEquals("decoding 0/1", events.last())
        }
        val original = checkNotNull(run(null))
        checkImage(original)
        verify()
        val edited = checkNotNull(run(original))
        checkImage(edited)
        verify()
        assertFalse(original.contentEquals(edited))
        assertNull(run(null, cancel = true))
        assertEquals("preview", events.last())
    }
}
