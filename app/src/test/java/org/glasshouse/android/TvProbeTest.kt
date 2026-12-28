package org.glasshouse.android

import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress

class TvProbeTest {

    private lateinit var server: HttpServer
    private lateinit var link: TvLink
    private val before = TvProbe.cookies
    private val sent = mutableListOf<String?>()
    private var password = true

    @Before fun start() {
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/api/") { x ->
            sent += x.requestHeaders.getFirst("Cookie")
            if (password) x.responseHeaders.add("X-Glasshouse-Sign-In", "1")
            x.sendResponseHeaders(401, -1)
            x.close()
        }
        server.start()
        link = TvLink("http://127.0.0.1:${server.address.port}", "")
    }

    @After fun stop() {
        server.stop(0)
        TvProbe.cookies = before
    }

    @Test fun `a TV with a password asks for a sign-in`() {
        TvProbe.cookies = { null }
        val status = TvProbe.status(link)
        assertTrue(status.signIn)
        assertEquals(Reach.SIGN_IN, status.toShown().reach)
        assertTrue(sent.all { it == null })
    }

    @Test fun `a missing token is not a sign-in`() {
        password = false
        TvProbe.cookies = { null }
        val status = TvProbe.status(link)
        assertFalse(status.signIn)
        assertEquals(Reach.ONLINE, status.toShown().reach)
    }

    @Test fun `the page's cookie for that TV goes with every request`() {
        TvProbe.cookies = { url -> if (url.startsWith(link.origin)) "glasshouse_signin=abc" else null }
        TvProbe.status(link)
        assertEquals(listOf("glasshouse_signin=abc", "glasshouse_signin=abc"), sent)
    }

    @Test
    fun `the volume is the sound system's where the server follows it`() {
        assertEquals(15, TvProbe.volumeOf(15, null))
        assertEquals(25, TvProbe.volumeOf(15, 25))
        // Followed and not yet known, or a receiver that only takes up and down: JSON's null, an object
        // of its own on Android and missing from these tests.
        val none = Any()
        assertEquals(null, TvProbe.volumeOf(15, none))
        assertEquals(null, TvProbe.volumeOf(none, null))
        assertEquals(null, TvProbe.volumeOf(null, null))
    }
}
