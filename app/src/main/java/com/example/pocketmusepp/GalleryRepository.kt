package com.example.pocketmusepp

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.database.ContentObserver
import androidx.core.net.toUri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.MediaStore.Images.Media
import java.io.IOException
import java.io.DataInputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*

internal data class GalleryState(val images: List<GalleryImage> = emptyList(), val error: Boolean = false) {
    val byId = images.associateBy { it.id }
}

internal class GalleryRepository(private val resolver: ContentResolver, private val dao: GalleryDao) : GalleryStorage {
    private val collection = Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    private val changes = MutableStateFlow(0L)

    val state = callbackFlow {
        val observer = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) { trySend(Unit) }
        }
        resolver.registerContentObserver(Media.EXTERNAL_CONTENT_URI, true, observer)
        trySend(Unit)
        awaitClose { resolver.unregisterContentObserver(observer) }
    }.conflate().combine(changes) { _, _ ->
        try {
            GalleryState(visibleImages())
        } catch (_: Exception) {
            GalleryState(error = true)
        }
    }.flowOn(Dispatchers.IO)

    fun refresh() = changes.update { it + 1 }

    // Serialize reconciliation with publication so an observer never discards an in-flight row.
    @Synchronized
    override fun publish(id: String, ref: ImageRef, iterations: Int, png: ByteArray) {
        require(png.isNotEmpty())
        val now = Instant.now()
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").format(now.atZone(ZoneId.systemDefault()))
        val values = ContentValues().apply {
            put(Media.DISPLAY_NAME, "PM_${stamp}_${id.take(8)}.png")
            put(Media.MIME_TYPE, "image/png")
            put(Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/PocketMuse/")
            put(Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("사진을 저장할 수 없어요.")
        var registered = false
        try {
            val output = resolver.openOutputStream(uri) ?: throw IOException("사진 파일을 열 수 없어요.")
            output.use { it.write(png) }
            val m = ref.metadata
            dao.insert(GalleryImage(id, uri.toString(), digest(png), now.toEpochMilli(), ref.modelName,
                m.modelId, m.prompt, m.seed.toLong(), m.steps, m.mode.name, m.strength, iterations,
                "LCM", 1.0, "SD 1.5", "LCM SD 1.5 × 1.0", "HQQ W8 B128", 512, 512, png.size))
            registered = true
            check(resolver.update(uri, ContentValues().apply { put(Media.IS_PENDING, 0) }, null, null) == 1)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            if (registered) runCatching { dao.remove(id) }
            throw IOException("기기 갤러리에 이미지를 저장할 수 없어요.", e)
        }
        refresh()
    }

    override fun read(id: String): ByteArray? {
        val image = dao.get(id) ?: return null
        return try {
            if (image !in available(listOf(image))) return null
            resolver.openInputStream(image.uri.toUri())?.use { input ->
                val bytes = ByteArray(image.byteCount)
                DataInputStream(input).readFully(bytes)
                bytes.takeIf { input.read() == -1 && digest(it) == image.sha256 }
            }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    @Synchronized
    fun delete(id: String) {
        val image = dao.get(id) ?: return
        if (resolver.delete(image.uri.toUri(), null, null) != 1) throw IOException("이미지를 삭제할 수 없어요.")
        dao.remove(id)
        refresh()
    }

    @Synchronized
    private fun visibleImages() = dao.all().chunked(400).flatMap { available(it, reconcile = true) }

    // Hidden rows still own their metadata while a photo is being edited or is in the trash.
    private fun available(images: List<GalleryImage>, reconcile: Boolean = false): List<GalleryImage> {
        val ids = images.associateBy { ContentUris.parseId(it.uri.toUri()) }
        val args = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${Media._ID} IN (${ids.keys.joinToString()})")
            if (Build.VERSION.SDK_INT >= 30) {
                putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
            }
        }
        val projection = if (Build.VERSION.SDK_INT >= 30) arrayOf(Media._ID, Media.IS_PENDING, Media.IS_TRASHED)
            else arrayOf(Media._ID, Media.IS_PENDING)
        val source = if (Build.VERSION.SDK_INT >= 30) collection else MediaStore.setIncludePending(collection)
        val found = mutableMapOf<Long, Boolean>()
        val cursor = resolver.query(source, projection, args, null) ?: throw IOException("사진 조회 실패")
        cursor.use {
            while (it.moveToNext()) {
                found[it.getLong(0)] = it.getInt(1) == 0 && (it.columnCount == 2 || it.getInt(2) == 0)
            }
        }
        if (reconcile && Environment.getExternalStorageState() == Environment.MEDIA_MOUNTED) {
            for ((mediaId, image) in ids) {
                if (mediaId !in found) dao.remove(image.id)
            }
        }
        return ids.mapNotNull { (mediaId, image) -> image.takeIf { found[mediaId] == true } }
    }

    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
}
