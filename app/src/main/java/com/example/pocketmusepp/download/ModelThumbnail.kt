package com.example.pocketmusepp.download

import android.content.Context
import android.graphics.Bitmap
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.size.Scale
import coil3.toBitmap
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import kotlinx.coroutines.withTimeoutOrNull

internal fun ModelInstall.thumbnailFile(context: Context) =
    context.noBackupFilesDir.resolve("models/$id/thumbnail.png")

/** Stores a small copy beside the installed model so clearing the image cache won't remove its artwork. */
internal suspend fun ModelInstall.saveThumbnail(context: Context, url: String? = request.thumbnailUrl): Boolean {
    if (url == null) return false
    val imageRequest = ImageRequest.Builder(context).data(url).size(256).scale(Scale.FIT)
        .precision(Precision.EXACT).allowHardware(false).build()
    val result = withTimeoutOrNull(5_000) { SingletonImageLoader.get(context).execute(imageRequest) }
        as? SuccessResult ?: return false
    val target = thumbnailFile(context)
    val partial = File(target.parentFile, "thumbnail.part")
    return try {
        if (!partial.outputStream().use { result.image.toBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) })
            return false
        Files.move(partial.toPath(), target.toPath(), ATOMIC_MOVE)
        true
    } catch (_: IOException) {
        false
    } finally {
        partial.delete()
    }
}
