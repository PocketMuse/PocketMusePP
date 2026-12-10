package com.example.pocketmusepp

import android.content.Intent
import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore.Images.Media
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import pocketmuse.harness.ImageMetadata
import pocketmuse.harness.Mode

class GalleryDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun publishesUnmodifiedPngAndReconcilesBothDeletionPaths() {
        val app = compose.activity.application as PocketMuseApp
        assumeTrue(app.packageName.endsWith(".installcheck"))
        val id = UUID.randomUUID().toString()
        val second = UUID.randomUUID().toString()
        val ref = ImageRef(ImageMetadata(1, "7", "red boat", UInt.MAX_VALUE, 6, null, Mode.Txt2Img), "Test 8")
        val png = ByteArrayOutputStream().use { out ->
            Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).apply {
                eraseColor(android.graphics.Color.BLUE)
                compress(Bitmap.CompressFormat.PNG, 100, out)
                recycle()
            }
            out.toByteArray()
        }
        fun savedPhoto(id: String) = runBlocking {
            withTimeout(5000) { app.gallery.state.first().images.single { it.id == id } }
        }
        fun waitForPhoto(id: String, visible: Boolean) {
            compose.waitUntil(10000) {
                compose.onAllNodesWithTag("photo-$id").fetchSemanticsNodes().isNotEmpty() == visible
            }
        }
        try {
            app.gallery.publish(id, ref, 15, png)
            val photo = savedPhoto(id)
            assertEquals(15, photo.hqqIterations)
            assertEquals(4294967295L, photo.seed)
            assertEquals("red boat", photo.prompt)
            assertEquals("LCM", photo.sampler)
            val uri = Uri.parse(photo.uri)
            val share = shareImage(photo)
            assertEquals(Intent.ACTION_SEND, share.action)
            assertEquals(uri, share.clipData!!.getItemAt(0).uri)
            assertTrue(share.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
            assertFalse(share.hasExtra(Intent.EXTRA_TEXT))
            app.contentResolver.query(uri, arrayOf(Media.RELATIVE_PATH, Media.IS_PENDING, Media.MIME_TYPE),
                null, null, null)!!.use {
                assertTrue(it.moveToFirst())
                assertEquals("Pictures/PocketMuse/", it.getString(0))
                assertEquals(0, it.getInt(1))
                assertEquals("image/png", it.getString(2))
            }
            assertArrayEquals(png, app.gallery.read(id))
            val resolver = app.contentResolver
            fun setFlag(column: String, enabled: Boolean) {
                val values = ContentValues().apply { put(column, if (enabled) 1 else 0) }
                assertEquals(1, resolver.update(uri, values, null, null))
            }
            val flags = mutableListOf(Media.IS_PENDING)
            if (android.os.Build.VERSION.SDK_INT >= 30) flags += Media.IS_TRASHED
            for (flag in flags) {
                setFlag(flag, true)
                try {
                    assertTrue(runBlocking { app.gallery.state.first().images.none { it.id == id } })
                    assertNull(app.gallery.read(id))
                } finally {
                    setFlag(flag, false)
                }
                assertEquals(photo, savedPhoto(id))
            }
            compose.onNodeWithText("Gallery").performClick()
            waitForPhoto(id, true)
            compose.onNodeWithTag("photo-$id").performClick()
            compose.onNodeWithText("red boat").assertDoesNotExist()
            compose.onNodeWithContentDescription("생성 정보").performClick()
            compose.onNodeWithText("red boat").assertExists()
            compose.onNodeWithContentDescription("정보 닫기").performClick()
            compose.onNodeWithContentDescription("이미지 삭제").performClick()
            compose.onNodeWithText("삭제").performClick()
            waitForPhoto(id, false)
            app.contentResolver.query(uri, arrayOf(Media._ID), null, null, null)!!.use {
                assertEquals(0, it.count)
            }
            app.gallery.publish(second, ref, 10, png)
            waitForPhoto(second, true)
            val secondUri = Uri.parse(savedPhoto(second).uri)
            app.contentResolver.openOutputStream(secondUri, "wa")!!.use { it.write(0) }
            assertNull(app.gallery.read(second))
            val changed = png.clone().also { it[0] = 0 }
            app.contentResolver.openOutputStream(secondUri, "wt")!!.use { it.write(changed) }
            assertNull(app.gallery.read(second))
            app.contentResolver.openOutputStream(secondUri, "wt")!!.use { it.write(byteArrayOf(1, 2)) }
            assertNull(app.gallery.read(second))
            assertEquals(1, app.contentResolver.delete(secondUri, null, null))
            waitForPhoto(second, false)
            assertNull(app.gallery.read(second))
        } finally {
            app.gallery.delete(id)
            app.gallery.delete(second)
        }
    }
}
