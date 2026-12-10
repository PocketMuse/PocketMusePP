package com.example.pocketmusepp.download

import java.nio.ByteBuffer
import java.nio.ByteOrder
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

internal class TransferTest {
    @get:Rule val folder = TemporaryFolder()
    private val header = """{"x":{"dtype":"F32","shape":[1],"data_offsets":[0,4]}}""".toByteArray()
    private val model = ByteBuffer.allocate(header.size + 12).order(ByteOrder.LITTLE_ENDIAN)
        .putLong(header.size.toLong()).put(header).putFloat(1f).array()
    private val hash = MessageDigest.getInstance("SHA-256").digest(model).toHexString()
    private var remoteId = 30
    private var originStatus = 302
    private var cdnStatus = 200
    private var bytes = model
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("ok")
        when {
            request.url.encodedPath.startsWith("/api/v1/") -> {
                assertEquals("Bearer test", request.header("Authorization"))
                response.code(200).body("""{"id":20,"modelId":10,"files":[{"id":$remoteId,
                    "name":"test.safetensors","type":"Model","metadata":{"format":"SafeTensor"},
                    "downloadUrl":"https://civitai.com/api/download/models/20?token=bad"}]}""".toResponseBody())
            }
            request.url.host == "civitai.com" -> {
                assertEquals("30", request.url.queryParameter("fileId"))
                assertNull(request.url.queryParameter("token"))
                response.code(originStatus).header("Location","https://cdn.example/model").body("".toResponseBody())
            }
            else -> {
                assertNull(request.header("Authorization"))
                response.code(cdnStatus).body(bytes.toResponseBody())
            }
        }.build()
    }.build()

    private fun transfer(expected: String? = hash) = runBlocking {
        val request = InstallRequest(10, 20, 30, "Model", "v1", 100, expected)
        CivitaiTransfer(client).download(request, "test", folder.newFile(), {}, {})
    }

    @Test fun pinsFileAndStripsCredentialsOnRedirect() {
        assertEquals(hash, transfer().sha256)
    }

    @Test fun onlyAnAuthenticatedOriginCanRejectTheCivitaiSession() {
        cdnStatus = 401
        assertEquals(DownloadError.Forbidden, assertThrows(DownloadFailure::class.java) { transfer() }.code)
        originStatus = 401
        assertEquals(DownloadError.AuthRequired, assertThrows(DownloadFailure::class.java) { transfer() }.code)
    }

    @Test fun rejectsWrongFileHashAndMalformedHeader() {
        remoteId = 99
        assertThrows(DownloadFailure::class.java) { transfer() }
        remoteId = 30
        assertThrows(DownloadFailure::class.java) { transfer("0".repeat(64)) }
        bytes = bytes.copyOf(bytes.size - 1)
        assertThrows(DownloadFailure::class.java) { transfer(null) }
    }
}
