package com.example.pocketmusepp.download

import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class QwenTransferTest {
    @get:Rule val folder = TemporaryFolder()
    private val data = "test-model".toByteArray()
    private val file = QwenFile("llm.mnn", data.size.toLong(),
        MessageDigest.getInstance("SHA-256").digest(data).toHexString())

    private fun transfer(code: Int, bytes: ByteArray, range: String? = null, start: Long = 0,
        files: List<QwenFile> = listOf(file), progress: (Long) -> Unit = {}) {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("huggingface.co", request.url.host)
            assertTrue(request.url.encodedPath.endsWith("/resolve/$QWEN_REVISION/llm.mnn"))
            assertNull(request.header("Authorization"))
            assertEquals(if (start > 0) "bytes=$start-" else null, request.header("Range"))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("test")
                .code(code).apply { range?.let { header("Content-Range", it) } }.body(bytes.toResponseBody()).build()
        }.build()
        runBlocking { QwenTransfer(client, files).install(folder.root, progress) }
    }

    @Test fun resumesPartialFileAndPublishesOnlyAfterVerification() {
        val staging = folder.newFolder("partial")
        staging.resolve(file.name).writeBytes(data.take(3).toByteArray())
        transfer(206, data.drop(3).toByteArray(), "bytes 3-9/10", 3)
        assertArrayEquals(data, folder.root.resolve("$QWEN_REVISION/${file.name}").readBytes())
        assertFalse(staging.exists())
    }

    @Test fun restartsWhenServerIgnoresRange() {
        folder.newFolder("partial").resolve(file.name).writeText("old")
        transfer(200, data, start = 3)
        assertArrayEquals(data, folder.root.resolve("$QWEN_REVISION/${file.name}").readBytes())
    }

    @Test fun progressIncludesPartialBytesWhileRecheckingCompletedFiles() {
        val staging = folder.newFolder("partial")
        val first = file.copy(name = "config.json")
        staging.resolve(first.name).writeBytes(data)
        staging.resolve(file.name).writeBytes(data.take(3).toByteArray())
        val progress = mutableListOf<Long>()
        transfer(206, data.drop(3).toByteArray(), "bytes 3-9/10", 3, listOf(first, file)) { progress += it }
        assertTrue(progress.toString(), progress.all { it in 13L..20L })
        assertEquals(20L, progress.last())
    }

    @Test fun badHashAndUnexpectedRangeCannotBecomeInstalled() {
        assertThrows(DownloadFailure::class.java) { transfer(200, ByteArray(data.size)) }
        assertFalse(folder.root.resolve(QWEN_REVISION).exists())
        assertThrows(DownloadFailure::class.java) { transfer(206, data, "bytes 1-10/11") }
        assertFalse(folder.root.resolve(QWEN_REVISION).exists())
        transfer(200, data)
    }
}
