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

package org.astermail.android.notifications

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class OtherAccountLinksTest {

    private val server = MockWebServer()
    private val client = OkHttpClient()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sockets = ConcurrentHashMap<String, WebSocket>()
    private val signed_in = LinkedBlockingQueue<String>()
    private val closed = LinkedBlockingQueue<String>()
    private val changes = LinkedBlockingQueue<String>()
    private val tokens = ConcurrentHashMap(mapOf("b" to "token-b", "c" to "token-c"))
    private val refreshed = LinkedBlockingQueue<String>()

    private val session = object : other_account_tokens {
        override fun access_token(account_id: String): String? = tokens[account_id]
        override suspend fun refresh(account_id: String): Boolean {
            tokens[account_id] = "token-$account_id"
            refreshed.add(account_id)
            return true
        }
    }

    private fun server_side() = object : WebSocketListener() {
        private var token = ""
        override fun onMessage(webSocket: WebSocket, text: String) {
            token = JSONObject(text).optString("token")
            if (!token.startsWith("token-")) {
                webSocket.send("""{"type":"auth_error","message":"expired"}""")
                return
            }
            sockets[token] = webSocket
            webSocket.send("""{"type":"auth_success"}""")
            signed_in.add(token)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            closed.add(token)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, null)
            closed.add(token)
        }
    }

    private lateinit var links: other_account_links

    @Before
    fun set_up() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().withWebSocketUpgrade(server_side())
        }
        server.start()
        links = other_account_links(
            scope = scope,
            client = client,
            url = server.url("/ws").toString(),
            session = session,
            on_change = { changes.add(it) },
            min_wait_ms = 50L,
            max_wait_ms = 100L,
        )
    }

    @After
    fun tear_down() {
        scope.cancel()
        client.dispatcher.executorService.shutdown()
        runCatching { server.shutdown() }
    }

    private fun <T> LinkedBlockingQueue<T>.next(): T? = poll(5, TimeUnit.SECONDS)

    private fun announce(token: String, item_id: String) {
        sockets.getValue(token).send("""{"type":"new_mail","mail_item_id":"$item_id"}""")
    }

    @Test
    fun new_mail_wakes_the_account_it_belongs_to() {
        links.sync(listOf("b", "c"))
        assertEquals(setOf("token-b", "token-c"), setOf(signed_in.next(), signed_in.next()))
        assertEquals(setOf("b", "c"), setOf(changes.next(), changes.next()))

        announce("token-c", "item-1")
        assertEquals("c", changes.next())

        announce("token-b", "item-2")
        assertEquals("b", changes.next())
    }

    @Test
    fun a_burst_of_wakes_becomes_a_few_checks() = runTest {
        val checks = mutableListOf<Set<String>>()
        val wakes = account_wakes { checks.add(it) }
        val job = launch { wakes.run() }

        repeat(50) { wakes.add(if (it % 2 == 0) "b" else "c") }
        advanceTimeBy(4_000L)
        assertEquals(listOf(setOf("b", "c")), checks)

        repeat(50) { wakes.add("b") }
        advanceTimeBy(20_000L)
        assertEquals(listOf(setOf("b", "c"), setOf("b")), checks)
        job.cancel()
    }

    @Test
    fun an_expired_session_is_renewed_and_the_link_opens_again() {
        tokens["b"] = "old"
        links.sync(listOf("b"))

        assertEquals("b", refreshed.next())
        assertEquals("token-b", signed_in.next())
    }

    @Test
    fun a_dropped_link_opens_again() {
        links.sync(listOf("b"))
        assertEquals("token-b", signed_in.next())

        sockets.getValue("token-b").close(1001, null)

        assertEquals("token-b", signed_in.next())
    }

    @Test
    fun an_account_that_is_no_longer_in_the_list_is_closed() {
        links.sync(listOf("b"))
        assertEquals("token-b", signed_in.next())

        links.sync(emptyList())

        assertNotNull(closed.next())
        assertNull(signed_in.poll(500, TimeUnit.MILLISECONDS))
    }

    @Test
    fun a_revoked_session_is_not_opened_again() {
        links.sync(listOf("b"))
        assertEquals("token-b", signed_in.next())

        sockets.getValue("token-b").send("""{"type":"session_revoked"}""")

        assertNull(signed_in.poll(500, TimeUnit.MILLISECONDS))
    }
}
