package su.kidoz.jetaprog.plugins.python

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PyPiMetadataClientTest {
    @Test
    fun parsesPyPiJsonSortsVersionsAndComparesNumericParts() {
        val parsed =
            parsePyPiJson(
                """{"info":{"name":"Demo","version":"1.2.0","summary":"Demo lib"},"releases":{"1.0":{},"1.10.0":{},"1.2.0":{},"2.0.0":{}}}""",
            )
        assertNotNull(parsed)
        assertEquals("Demo", parsed.name)
        assertEquals("1.2.0", parsed.latestVersion)
        assertEquals(listOf("2.0.0", "1.10.0", "1.2.0", "1.0"), parsed.versions)
    }

    @Test
    fun fetchesAndCachesOverHttpAndReturnsNullOn404() =
        runBlocking {
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val hits = AtomicInteger(0)
            server.createContext("/pypi/") { exchange ->
                val path = exchange.requestURI.path
                if (path == "/pypi/httpx/json") {
                    val body =
                        """{"info":{"name":"httpx","version":"0.28.1","summary":"A next generation HTTP client"},"releases":{"0.28.1":{},"0.28.0":{},"0.27.0":{}}}"""
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    val bytes = body.toByteArray()
                    exchange.sendResponseHeaders(200, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                    hits.incrementAndGet()
                } else {
                    exchange.sendResponseHeaders(404, -1)
                    exchange.close()
                }
            }
            server.start()
            try {
                val port = server.address.port
                val client = PyPiMetadataClient(baseUrl = "http://127.0.0.1:$port/pypi")
                val first = client.info("httpx")
                assertNotNull(first)
                assertEquals("0.28.1", first.latestVersion)
                assertEquals("A next generation HTTP client", first.summary)
                assertEquals(listOf("0.28.1", "0.28.0", "0.27.0"), first.versions)
                client.info("httpx")
                assertEquals(1, hits.get(), "Second info() call must be served from cache")

                assertNull(client.info("missing-package"))
                assertNull(client.info("../../etc/passwd"), "Invalid package names must never be requested")
            } finally {
                server.stop(0)
            }
        }
}
