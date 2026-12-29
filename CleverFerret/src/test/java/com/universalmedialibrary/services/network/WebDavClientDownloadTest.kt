package com.universalmedialibrary.services.network

import android.content.Context
import com.google.common.truth.Truth.assertThat
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

class WebDavClientDownloadTest {

    @Test
    fun `downloadFile buffers payload before closing OkHttp response so caller can read full stream`() = runTest {
        val expectedPayload = """{"changes":[{"id":"item-1","progress":0.75}]}"""
        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(expectedPayload.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val webDavClient = WebDavClient(
            context = mockk<Context>(relaxed = true),
            okHttpClient = mockClient
        )
        webDavClient.initialize("https://dav.example.com/remote.php/dav/files/alice", "alice", "secret")

        val result = webDavClient.downloadFile("/CleverFerret/sync/journal.json")

        assertThat(result.isSuccess).isTrue()
        val content = result.getOrThrow().bufferedReader().use { it.readText() }
        assertThat(content).isEqualTo(expectedPayload)
    }

    @Test
    fun `downloadFile returns WebDavHttpException on 401 unauthorized`() = runTest {
        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(401)
                    .message("Unauthorized")
                    .body("Unauthorized".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()

        val webDavClient = WebDavClient(
            context = mockk<Context>(relaxed = true),
            okHttpClient = mockClient
        )
        webDavClient.initialize("https://dav.example.com/dav", "alice", "wrong")

        val result = webDavClient.downloadFile("/CleverFerret/sync/journal.json")

        assertThat(result.isFailure).isTrue()
        val error = result.exceptionOrNull()
        assertThat(error).isInstanceOf(WebDavHttpException::class.java)
        assertThat((error as WebDavHttpException).statusCode).isEqualTo(401)
    }
}
