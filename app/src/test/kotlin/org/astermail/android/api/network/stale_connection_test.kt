//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the GNU Affero General Public License as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// GNU Affero General Public License for more details.
//
// You should have received a copy of the GNU Affero General Public License
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//

package org.astermail.android.api.network

import io.ktor.client.plugins.auth.providers.BearerTokens
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.astermail.android.api.ApiClient
import org.astermail.android.api.TokenProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class stale_connection_test {

    private class silent_link_proxy(private val target_port: Int) {
        private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        private val links = CopyOnWriteArrayList<Pair<Socket, Socket>>()
        @Volatile
        private var silenced = emptySet<Socket>()
        val port: Int get() = server.localPort
        val accepted: Int get() = links.size

        init {
            Thread {
                while (!server.isClosed) {
                    val client = runCatching { server.accept() }.getOrNull() ?: break
                    val upstream = Socket(InetAddress.getLoopbackAddress(), target_port)
                    links.add(client to upstream)
                    pump(client, client.getInputStream(), upstream.getOutputStream())
                    pump(client, upstream.getInputStream(), client.getOutputStream())
                }
            }.apply { isDaemon = true }.start()
        }

        private fun pump(owner: Socket, input: InputStream, output: OutputStream) {
            Thread {
                val buffer = ByteArray(8192)
                runCatching {
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        if (owner in silenced) continue
                        output.write(buffer, 0, n)
                        output.flush()
                    }
                }
            }.apply { isDaemon = true }.start()
        }

        fun silence_existing_links() {
            silenced = links.map { it.first }.toSet()
        }

        fun close() {
            runCatching { server.close() }
            links.forEach { (a, b) ->
                runCatching { a.close() }
                runCatching { b.close() }
            }
        }
    }

    private lateinit var origin: MockWebServer
    private lateinit var proxy: silent_link_proxy

    @Before
    fun setup() {
        origin = MockWebServer()
        origin.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse =
                if (request.path == "/ws") {
                    MockResponse().withWebSocketUpgrade(object : WebSocketListener() {})
                } else {
                    MockResponse().setResponseCode(200).setBody("ok")
                }
        }
        origin.start()
        proxy = silent_link_proxy(origin.port)
    }

    @After
    fun teardown() {
        proxy.close()
        origin.shutdown()
    }

    private fun url(path: String) = "http://127.0.0.1:${proxy.port}$path"

    private fun short_timeout_client(pool: ConnectionPool) = OkHttpClient.Builder()
        .connectionPool(pool)
        .readTimeout(2, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    private fun fetch(client: OkHttpClient): String =
        client.newCall(Request.Builder().url(url("/api/mail/v1/messages")).build()).execute().use { it.body.string() }

    @Test
    fun a_silently_dropped_pooled_link_stalls_the_next_request() {
        val pool = ConnectionPool()
        val client = short_timeout_client(pool)
        assertEquals("ok", fetch(client))
        proxy.silence_existing_links()
        val started = System.nanoTime()
        try {
            fetch(client)
            fail("a request on a silently dropped link should not complete")
        } catch (_: java.io.IOException) {
        }
        val waited_ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
        assertTrue("stall lasted $waited_ms ms", waited_ms >= 1_500)
    }

    @Test
    fun returning_after_a_long_background_drops_the_dead_link_and_loads_at_once() {
        val pool = idle_connections.track(ConnectionPool())
        val client = short_timeout_client(pool)
        assertEquals("ok", fetch(client))
        assertEquals(1, pool.connectionCount())
        proxy.silence_existing_links()

        idle_connections.note_background(now_elapsed_ms = 1_000L)
        assertTrue(idle_connections.note_foreground(now_elapsed_ms = 1_000L + 30 * 60_000L))
        assertEquals(0, pool.connectionCount())

        val started = System.nanoTime()
        assertEquals("ok", fetch(client))
        val waited_ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
        assertTrue("reload took $waited_ms ms", waited_ms < 1_000)
        assertEquals(2, proxy.accepted)
    }

    @Test
    fun returning_does_not_wait_for_slow_teardown_on_the_calling_thread() {
        val pool = idle_connections.track(ConnectionPool())
        val client = short_timeout_client(pool).newBuilder()
            .addInterceptor(idle_connections.await_reset)
            .build()
        assertEquals("ok", fetch(client))
        proxy.silence_existing_links()
        val reset_queue = CopyOnWriteArrayList<Runnable>()
        idle_connections.note_background(now_elapsed_ms = 1_000L)
        assertTrue(idle_connections.note_foreground_async(1_000L + 30 * 60_000L) { reset_queue.add(it) })
        assertEquals("the caller tore the links down itself", 1, pool.connectionCount())

        Thread {
            Thread.sleep(80)
            reset_queue.forEach { it.run() }
        }.apply { isDaemon = true }.start()
        assertEquals("ok", fetch(client))
        assertEquals(2, proxy.accepted)
    }

    @Test
    fun a_stuck_teardown_only_delays_a_request_briefly() {
        val client = short_timeout_client(ConnectionPool()).newBuilder()
            .addInterceptor(idle_connections.await_reset)
            .build()
        val reset_queue = CopyOnWriteArrayList<Runnable>()
        idle_connections.note_background(now_elapsed_ms = 1_000L)
        assertTrue(idle_connections.note_foreground_async(1_000L + 30 * 60_000L) { reset_queue.add(it) })
        val started = System.nanoTime()
        assertEquals("ok", fetch(client))
        val waited_ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
        assertTrue("request waited $waited_ms ms", waited_ms in STALE_CONNECTION_RESET_WAIT_MS - 20..1_500)
        reset_queue.forEach { it.run() }
    }

    @Test
    fun a_refused_reset_does_not_hold_requests_back() {
        val client = short_timeout_client(ConnectionPool()).newBuilder()
            .addInterceptor(idle_connections.await_reset)
            .build()
        idle_connections.note_background(now_elapsed_ms = 1_000L)
        idle_connections.note_foreground_async(1_000L + 30 * 60_000L) {
            throw java.util.concurrent.RejectedExecutionException()
        }
        val started = System.nanoTime()
        assertEquals("ok", fetch(client))
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < STALE_CONNECTION_RESET_WAIT_MS)
    }

    @Test
    fun a_short_trip_to_the_background_keeps_the_warm_link() {
        val pool = idle_connections.track(ConnectionPool())
        val client = short_timeout_client(pool)
        assertEquals("ok", fetch(client))
        idle_connections.note_background(now_elapsed_ms = 10_000L)
        assertFalse(idle_connections.note_foreground(now_elapsed_ms = 15_000L))
        assertEquals(1, pool.connectionCount())
        assertEquals("ok", fetch(client))
        assertEquals(1, proxy.accepted)
    }

    @Test
    fun foreground_without_a_recorded_background_does_nothing() {
        assertFalse(stale_after_background(0L, 10 * 60_000L))
        assertFalse(stale_after_background(5_000L, 5_000L + STALE_CONNECTION_BACKGROUND_MS - 1))
        assertTrue(stale_after_background(5_000L, 5_000L + STALE_CONNECTION_BACKGROUND_MS))
    }

    @Test
    fun the_api_client_pool_is_dropped_on_return_so_the_inbox_loads_fast() = runBlocking {
        val client = ApiClient(
            base_url = "http://127.0.0.1:${proxy.port}",
            token_provider = object : TokenProvider {
                override suspend fun load(): BearerTokens? = BearerTokens("a", "r")
                override suspend fun refresh(): BearerTokens? = BearerTokens("a", "r")
                override suspend fun clear() {}
            },
            allow_cleartext_for_test = true,
        )
        try {
            assertEquals("ok", client.http.get(url("/api/mail/v1/messages")).bodyAsText())
            proxy.silence_existing_links()
            idle_connections.note_background(now_elapsed_ms = 1_000L)
            assertTrue(idle_connections.note_foreground(now_elapsed_ms = 1_000L + 45 * 60_000L))
            val started = System.nanoTime()
            assertEquals("ok", client.http.get(url("/api/mail/v1/messages")).bodyAsText())
            val waited_ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            assertTrue("inbox reload took $waited_ms ms", waited_ms < 1_000)
            assertEquals(2, proxy.accepted)
        } finally {
            client.close()
        }
    }

    @Test
    fun a_live_socket_on_a_dead_link_is_dropped_on_return_so_it_reconnects() {
        val opened = CountDownLatch(1)
        val failed = CountDownLatch(1)
        val client = OkHttpClient.Builder().readTimeout(0, TimeUnit.SECONDS).build()
        val socket = client.newWebSocket(
            Request.Builder().url(url("/ws")).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    opened.countDown()
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    failed.countDown()
                }
            },
        )
        idle_connections.track_socket(socket)
        assertTrue(opened.await(5, TimeUnit.SECONDS))
        proxy.silence_existing_links()
        idle_connections.note_background(now_elapsed_ms = 1_000L)
        assertTrue(idle_connections.note_foreground(now_elapsed_ms = 1_000L + 30 * 60_000L))
        assertTrue("live socket was not dropped", failed.await(1, TimeUnit.SECONDS))
    }

    @Test
    fun concurrent_resets_and_socket_closes_keep_the_registry_consistent() {
        val workers = Executors.newFixedThreadPool(4)
        val start = CountDownLatch(1)
        val cancellations = AtomicInteger()
        val socket = io.mockk.mockk<WebSocket>()
        io.mockk.every { socket.cancel() } answers {
            cancellations.incrementAndGet()
            Unit
        }
        try {
            val jobs = (0 until 4).map { worker ->
                workers.submit {
                    start.await()
                    repeat(500) {
                        if (worker < 2) {
                            idle_connections.track_socket(socket)
                            idle_connections.release_socket(socket)
                        } else {
                            idle_connections.drop_all()
                        }
                    }
                }
            }
            start.countDown()
            jobs.forEach { it.get(10, TimeUnit.SECONDS) }
            idle_connections.drop_all()
            val before = cancellations.get()
            idle_connections.track_socket(socket)
            idle_connections.drop_all()
            idle_connections.drop_all()
            assertEquals(before + 1, cancellations.get())
        } finally {
            workers.shutdownNow()
            idle_connections.release_socket(socket)
        }
    }

    @Test
    fun a_released_socket_is_left_alone() {
        val opened = CountDownLatch(1)
        val failed = CountDownLatch(1)
        val client = OkHttpClient.Builder().readTimeout(0, TimeUnit.SECONDS).build()
        val socket = client.newWebSocket(
            Request.Builder().url(url("/ws")).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    opened.countDown()
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    failed.countDown()
                }
            },
        )
        idle_connections.track_socket(socket)
        assertTrue(opened.await(5, TimeUnit.SECONDS))
        idle_connections.release_socket(socket)
        idle_connections.drop_all()
        assertFalse(failed.await(500, TimeUnit.MILLISECONDS))
        socket.cancel()
    }
}
