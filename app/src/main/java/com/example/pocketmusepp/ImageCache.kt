package com.example.pocketmusepp

import pocketmuse.harness.ImageMetadata
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.MessageDigest
import java.util.UUID

internal data class CachedImage(val metadata: ImageMetadata, val modelName: String, val sha256: String)

internal class ImageCache(private val root: File) {
    private fun directory(chat: String) = root.resolve(UUID.fromString(chat).toString())
    fun file(chat: String, message: String) = directory(chat).resolve("${UUID.fromString(message)}.png")

    fun publish(chat: String, message: String, metadata: ImageMetadata, name: String, png: ByteArray): CachedImage {
        require(png.isNotEmpty())
        val target = file(chat, message)
        Files.createDirectories(target.parentFile!!.toPath())
        val temp = target.resolveSibling("${target.name}.tmp")
        try {
            temp.writeBytes(png)
            check(temp.length() == png.size.toLong())
            Files.move(temp.toPath(), target.toPath(), ATOMIC_MOVE)
            return CachedImage(metadata, name, digest(png))
        } finally {
            temp.delete()
        }
    }

    fun read(chat: String, message: String, ref: CachedImage): ByteArray? = try {
        file(chat, message).readBytes().takeIf { digest(it) == ref.sha256 }
    } catch (_: IOException) {
        null
    }

    fun delete(chat: String) {
        if (!directory(chat).deleteRecursively()) throw IOException("이미지 캐시를 정리할 수 없어요.")
    }

    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
}
