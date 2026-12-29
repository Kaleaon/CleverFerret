package com.universalmedialibrary.services.metadata

import com.universalmedialibrary.data.repository.APIKeyRepository
import com.universalmedialibrary.services.network.PerProviderRateLimiter
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.mock
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class CentralizedMetadataApiClientTest {

    private lateinit var apiKeyRepository: APIKeyRepository
    private lateinit var client: CentralizedMetadataApiClient

    @Before
    fun setUp() {
        apiKeyRepository = mock(APIKeyRepository::class.java)
        client = CentralizedMetadataApiClient(apiKeyRepository)
    }

    @Test
    fun testUserAgentConstant() {
        assertTrue(CentralizedMetadataApiClient.USER_AGENT.contains("CleverFerret"))
    }

    @Test
    fun testApiClientsInitialized() {
        assertNotNull(client.googleBooksApi)
        assertNotNull(client.openLibraryApi)
        assertNotNull(client.tmdbApi)
        assertNotNull(client.omdbApi)
        assertNotNull(client.musicBrainzApi)
    }

    @Test
    fun testOfflineInterceptorBlocksRequestWithoutTouchingServer() {
        val offlineFlow = MutableStateFlow(true)
        val policy = MetadataNetworkPolicy.fromFlows(
            offlineOnlyModeFlow = offlineFlow,
            autoFetchMetadataFlow = MutableStateFlow(true)
        )
        val guardedClient = CentralizedMetadataApiClient(
            apiKeyRepository = apiKeyRepository,
            perProviderRateLimiter = PerProviderRateLimiter(),
            metadataNetworkPolicy = policy
        )

        val requestCount = AtomicInteger(0)
        ServerSocket(0).use { serverSocket ->
            val port = serverSocket.localPort
            val serverThread = thread(start = true) {
                try {
                    serverSocket.soTimeout = 1000
                    serverSocket.accept().use {
                        requestCount.incrementAndGet()
                    }
                } catch (_: Exception) {
                    // Expected timeout when no request hits the server
                }
            }

            try {
                guardedClient.executeGet("http://127.0.0.1:$port/books")
                fail("Expected OfflineModeBlockedException when offline-only mode is enabled")
            } catch (e: OfflineModeBlockedException) {
                assertTrue(e.message?.contains("Offline-only mode") == true)
            }

            serverThread.join(1500)
            assertEquals(0, requestCount.get())
        }
    }

    @Test
    fun testOfflineInterceptorAllowsRequestWhenOfflineModeDisabled() {
        val offlineFlow = MutableStateFlow(false)
        val policy = MetadataNetworkPolicy.fromFlows(
            offlineOnlyModeFlow = offlineFlow,
            autoFetchMetadataFlow = MutableStateFlow(true)
        )
        val guardedClient = CentralizedMetadataApiClient(
            apiKeyRepository = apiKeyRepository,
            perProviderRateLimiter = PerProviderRateLimiter(),
            metadataNetworkPolicy = policy
        )

        ServerSocket(0).use { serverSocket ->
            val port = serverSocket.localPort
            val serverThread = thread(start = true) {
                serverSocket.soTimeout = 3000
                serverSocket.accept().use { socket ->
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                    while (true) {
                        val line = reader.readLine()
                        if (line.isNullOrEmpty()) break
                    }
                    val body = """{"status":"ok"}"""
                    val response = "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: application/json\r\n" +
                        "Content-Length: ${body.toByteArray().size}\r\n" +
                        "Connection: close\r\n\r\n" +
                        body
                    socket.getOutputStream().write(response.toByteArray())
                    socket.getOutputStream().flush()
                }
            }

            val body = guardedClient.executeGet("http://127.0.0.1:$port/books", acceptHeader = "application/json")
            serverThread.join(3000)
            assertEquals("""{"status":"ok"}""", body)
        }
    }
}
