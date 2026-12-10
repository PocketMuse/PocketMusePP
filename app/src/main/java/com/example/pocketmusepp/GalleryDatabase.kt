package com.example.pocketmusepp

import androidx.room.*
import pocketmuse.harness.ImageMetadata

internal data class ImageRef(val metadata: ImageMetadata, val modelName: String)

/** The assistant message UUID identifies the same image in chat and in the independent gallery. */
internal interface GalleryStorage {
    fun publish(id: String, ref: ImageRef, iterations: Int, png: ByteArray)
    fun read(id: String): ByteArray?
}

@Entity(tableName = "gallery_images", indices = [Index(value = ["uri"], unique = true)])
internal data class GalleryImage(
    @PrimaryKey val id: String,
    val uri: String,
    val sha256: String,
    val createdAt: Long,
    val modelName: String,
    val modelId: String,
    val prompt: String,
    val seed: Long,
    val steps: Int,
    val mode: String,
    val strength: Double?,
    val hqqIterations: Int,
    val sampler: String,
    val guidance: Double,
    val baseModel: String,
    val lora: String,
    val quantization: String,
    val width: Int,
    val height: Int,
    val byteCount: Int,
)

@Dao
internal interface GalleryDao {
    @Query("SELECT * FROM gallery_images ORDER BY createdAt DESC, id")
    fun all(): List<GalleryImage>

    @Query("SELECT * FROM gallery_images WHERE id = :id")
    fun get(id: String): GalleryImage?

    @Insert
    fun insert(image: GalleryImage)

    @Query("DELETE FROM gallery_images WHERE id = :id")
    fun remove(id: String)
}

@Database(entities = [GalleryImage::class], version = 1)
internal abstract class GalleryDatabase : RoomDatabase() {
    abstract fun images(): GalleryDao
}
