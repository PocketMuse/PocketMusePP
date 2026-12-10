package com.example.pocketmusepp.download

import androidx.room.*
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

internal val outputSizes = mapOf(
    "text_encoder.mnn" to 246509140L,
    "unet.mnn" to 885095992L,
    "vae_decoder.mnn" to 132659232L
)
internal val OUTPUT_BYTES = outputSizes.values.sum()
internal val iterationChoices = 0..20 step 5

@Serializable
internal data class InstallRequest(
    val modelId: Long, val modelVersionId: Long, val fileId: Long,
    val modelName: String, val versionName: String, val estimatedBytes: Long,
    val sha256: String?, val iterations: Int = 10, val lcm: Boolean = true,
    val keepSource: Boolean = false, val thumbnailUrl: String? = null
) {
    init {
        require(modelId > 0 && modelVersionId > 0 && fileId > 0 && iterations in iterationChoices)
    }
}

internal enum class Stage(val label: String) {
    Queued("대기 중"), Downloading("다운로드 중"), Verifying("파일 검증 중"),
    Converting("HQQ 양자화 중"), Registering("모델 등록 중"), Ready("설치됨"),
    Cancelling("취소 중"), Cancelled("취소됨"), Failed("실패");

    val pending get() = when (this) {
        Queued, Downloading, Verifying, Converting, Registering -> true
        else -> false
    }
}

internal enum class DownloadError(val message: String) {
    AuthRequired("Civitai에 다시 연결해 주세요."), Forbidden("파일 접근 권한이 없습니다."),
    NotFound("파일을 찾을 수 없습니다."), RateLimited("잠시 후 다시 시도해 주세요."),
    Server("서버에서 파일을 받지 못했습니다."), Network("네트워크 연결을 확인해 주세요."),
    InvalidMetadata("파일 정보가 올바르지 않습니다."), InvalidLength("파일 크기가 일치하지 않습니다."),
    InvalidHash("파일 해시가 일치하지 않습니다."), InvalidCheckpoint("체크포인트 형식이 올바르지 않습니다."),
    NoSpace("저장 공간이 부족합니다."), FileWrite("모델 파일을 읽거나 쓸 수 없습니다."),
    Conversion("모델을 변환할 수 없습니다."), Output("변환 결과를 확인할 수 없습니다."),
    Interrupted("작업이 중단됐습니다. 다시 시도해 주세요.")
}

internal class DownloadFailure(val code: DownloadError, cause: Throwable? = null) : IOException(code.name, cause)

@Entity(tableName = "installs", indices = [Index(value = ["modelVersionId", "fileId"], unique = true)])
internal data class ModelInstall(
    @Embedded val request: InstallRequest,
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val stage: Stage = Stage.Queued,
    val bytes: Long = 0,
    val total: Long? = null,
    val sourceHash: String? = null,
    val sourceBytes: Long? = null,
    val outputFiles: String? = null,
    val cleanupPending: Boolean = false,
    val error: DownloadError? = null,
    @ColumnInfo(defaultValue = "0") val hasThumbnail: Boolean = false
)

@Dao
internal interface InstallDao {
    @Query("SELECT * FROM installs ORDER BY id")
    fun observe(): Flow<List<ModelInstall>>

    @Query("SELECT * FROM installs WHERE id = :id")
    fun get(id: Long): ModelInstall?

    @Query("SELECT * FROM installs WHERE stage NOT IN ('Failed','Cancelled','Ready') OR cleanupPending ORDER BY id")
    fun unfinished(): List<ModelInstall>

    @Query("SELECT * FROM installs WHERE stage = 'Ready' AND NOT cleanupPending AND NOT hasThumbnail")
    fun withoutThumbnail(): List<ModelInstall>

    @Query("UPDATE installs SET thumbnailUrl = :url, hasThumbnail = 1 WHERE id = :id AND stage = 'Ready'")
    fun markThumbnailSaved(id: Long, url: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(item: ModelInstall): Long

    @Update
    fun update(item: ModelInstall)

    @Query("UPDATE installs SET stage = CASE WHEN stage = 'Queued' THEN 'Cancelled' ELSE 'Cancelling' END WHERE id = :id AND stage IN ('Queued','Downloading','Verifying','Converting')")
    fun cancel(id: Long): Int

    @Query("UPDATE installs SET stage = 'Queued', bytes = 0, total = NULL, error = NULL WHERE id = :id AND stage IN ('Failed','Cancelled')")
    fun retry(id: Long): Int

    @Transaction
    fun advance(item: ModelInstall): Boolean {
        if (get(item.id)?.stage?.pending != true) return false
        update(item)
        return true
    }
}

@Database(entities = [ModelInstall::class], version = 2, autoMigrations = [AutoMigration(from = 1, to = 2)])
internal abstract class InstallDatabase : RoomDatabase() {
    abstract fun installs(): InstallDao
}
