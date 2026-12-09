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

package org.astermail.android.api

import io.ktor.client.plugins.auth.providers.BearerTokens
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.astermail.android.api.mail.MailApiImpl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ThreadNewestPageApiTest {
    private lateinit var server: MockWebServer
    private val total = 9366

    @Before
    fun setup() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                val limit = url.queryParameter("limit")?.toInt() ?: 100
                val newest_first = url.queryParameter("newest_first") == "true"
                val range = if (newest_first) {
                    val before = url.queryParameter("before")?.removePrefix("c")?.toInt() ?: (total + 1)
                    ((before - limit).coerceAtLeast(1) until before)
                } else {
                    val after = url.queryParameter("cursor")?.removePrefix("c")?.toInt() ?: 0
                    ((after + 1)..(after + limit).coerceAtMost(total))
                }
                val has_more = if (newest_first) range.first > 1 else range.last < total
                val cursor = if (newest_first) "c${range.first}" else "c${range.last}"
                val messages = range.joinToString(",") { """{"id":"m_$it","item_type":"received"}""" }
                val body = """{"thread":{"thread_token":"tok","message_count":$total},""" +
                    """"messages":[$messages],"has_more":$has_more,"next_cursor":"$cursor"}"""
                return MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)
            }
        }
        server.start()
    }

    @After
    fun teardown() {
        server.shutdown()
    }

    private fun build_api(): MailApiImpl = MailApiImpl(
        ApiClient(
            base_url = server.url("/").toString().trimEnd('/'),
            token_provider = object : TokenProvider {
                override suspend fun load(): BearerTokens? = BearerTokens("access", "refresh")
                override suspend fun refresh(): BearerTokens? = BearerTokens("access", "refresh")
                override suspend fun clear() {}
            },
            initial_csrf = "session-A:1799999999.signature",
            allow_cleartext_for_test = true,
        ),
    )

    @Test
    fun opening_a_long_thread_sends_one_newest_first_request() = runBlocking {
        val page = build_api().get_thread_page("tok", 50)

        assertEquals(1, server.requestCount)
        val url = server.takeRequest().requestUrl!!
        assertTrue(url.encodedPath.endsWith("/messages/threads/tok/messages"))
        assertEquals("true", url.queryParameter("newest_first"))
        assertEquals("50", url.queryParameter("limit"))
        assertNull(url.queryParameter("before"))
        assertNull(url.queryParameter("cursor"))
        assertEquals(50, page.messages.size)
        assertEquals("m_9317", page.messages.first().id)
        assertEquals("m_9366", page.messages.last().id)
        assertEquals("c9317", page.next_cursor)
        assertTrue(page.has_more)
    }

    @Test
    fun loading_older_sends_the_before_cursor() = runBlocking {
        val page = build_api().get_thread_page("tok", 50, before = "c9317")

        val url = server.takeRequest().requestUrl!!
        assertEquals("c9317", url.queryParameter("before"))
        assertEquals("true", url.queryParameter("newest_first"))
        assertEquals("50", url.queryParameter("limit"))
        assertEquals("m_9267", page.messages.first().id)
        assertEquals("m_9316", page.messages.last().id)
    }

    @Test
    fun newer_pages_for_an_oldest_first_backend_use_the_legacy_cursor() = runBlocking {
        build_api().get_thread_page("tok", 50, after = "c50")

        val url = server.takeRequest().requestUrl!!
        assertEquals("c50", url.queryParameter("cursor"))
        assertNull(url.queryParameter("newest_first"))
        assertNull(url.queryParameter("before"))
    }

    @Test
    fun limit_is_capped_at_the_server_maximum() = runBlocking {
        build_api().get_thread_page("tok", 5000)

        assertEquals("100", server.takeRequest().requestUrl!!.queryParameter("limit"))
    }
}
