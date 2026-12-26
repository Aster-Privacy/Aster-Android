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

package org.astermail.android.api.ratchet

import io.ktor.client.plugins.auth.providers.BearerTokens
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.astermail.android.api.ApiClient
import org.astermail.android.api.TokenProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ConversationStateFetchTest {
    private lateinit var server: MockWebServer

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun teardown() {
        server.shutdown()
    }

    private fun serve(response: () -> MockResponse) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = response()
        }
    }

    private fun json(body: String): MockResponse =
        MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)

    private fun api(): RatchetApiImpl {
        val token_provider = object : TokenProvider {
            override suspend fun load(): BearerTokens? = BearerTokens("access", "refresh")
            override suspend fun refresh(): BearerTokens? = BearerTokens("access", "refresh")
            override suspend fun clear() {}
        }
        return RatchetApiImpl(
            ApiClient(
                base_url = server.url("/").toString().trimEnd('/'),
                token_provider = token_provider,
                allow_cleartext_for_test = true,
            ),
        )
    }

    private fun assert_status_is_reported(status: Int) = runBlocking {
        val outcome = runCatching { api().fetch_state("Y29udg==") }
        val failure = outcome.exceptionOrNull()
        assertTrue("expected a failure but got $outcome", failure is RatchetStateFetchException)
        assertEquals(status, (failure as RatchetStateFetchException).status)
    }

    @Test
    fun not_found_is_reported_as_absent() = runBlocking {
        serve { MockResponse().setResponseCode(404).setBody("{}") }
        assertNull(api().fetch_state("Y29udg=="))
    }

    @Test
    fun stored_state_is_returned() = runBlocking {
        serve {
            json(
                """{"id":"1","conversation_id":"Y29udg==","encrypted_state":"YQ==","state_nonce":"Yg==","state_version":7}""",
            )
        }
        assertEquals(7, api().fetch_state("Y29udg==")?.state_version)
    }

    @Test
    fun other_statuses_are_reported_as_failures() {
        for (status in listOf(400, 401, 403, 429, 500, 502, 503)) {
            serve { MockResponse().setResponseCode(status).setBody("{}") }
            assert_status_is_reported(status)
        }
    }

    @Test
    fun an_incomplete_success_body_is_reported_as_a_failure() {
        serve { json("""{"other":1}""") }
        assert_status_is_reported(200)
    }

    @Test
    fun a_success_body_of_another_type_is_reported_as_a_failure() {
        serve { MockResponse().setResponseCode(200).setHeader("Content-Type", "text/html").setBody("<html></html>") }
        assert_status_is_reported(200)
    }

    @Test
    fun a_dropped_connection_is_reported_as_a_failure() = runBlocking {
        serve { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START) }
        assertTrue(runCatching { api().fetch_state("Y29udg==") }.isFailure)
    }
}
