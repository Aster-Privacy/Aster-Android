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
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class LaneKeyLookupTest {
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

    private fun api(): RatchetApiImpl {
        val token_provider = object : TokenProvider {
            override suspend fun load(): BearerTokens? = BearerTokens("access", "refresh")
            override suspend fun refresh(): BearerTokens? = BearerTokens("access", "refresh")
            override suspend fun clear() {}
        }
        val client = ApiClient(
            base_url = server.url("/").toString().trimEnd('/'),
            token_provider = token_provider,
            allow_cleartext_for_test = true,
        )
        return RatchetApiImpl(client)
    }

    private fun assert_lookup_throws(api: RatchetApiImpl) = runBlocking {
        val outcome = runCatching { api.fetch_lane_key("identity", "bob@example.com") }
        if (outcome.isSuccess) fail("lookup returned ${outcome.getOrNull()} instead of failing")
    }

    @Test
    fun server_error_is_not_reported_as_absent() {
        serve { MockResponse().setResponseCode(500).setBody("{}") }
        assert_lookup_throws(api())
    }

    @Test
    fun unavailable_service_is_not_reported_as_absent() {
        serve { MockResponse().setResponseCode(503).setBody("{}") }
        assert_lookup_throws(api())
    }

    @Test
    fun dropped_connection_is_not_reported_as_absent() {
        serve { MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START) }
        assert_lookup_throws(api())
    }

    @Test
    fun unreadable_success_body_is_not_reported_as_absent() {
        serve {
            MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody("{\"other\":1}")
        }
        assert_lookup_throws(api())
    }

    @Test
    fun empty_record_is_reported_as_absent() = runBlocking {
        serve {
            MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody("{\"record\":null}")
        }
        val outcome = runCatching { api().fetch_lane_key("identity", "bob@example.com") }
        assertTrue(outcome.isSuccess)
        assertNull(outcome.getOrNull())
    }

    @Test
    fun blank_record_is_reported_as_absent() = runBlocking {
        serve {
            MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody("{\"record\":\"\"}")
        }
        val outcome = runCatching { api().fetch_lane_key("identity", "bob@example.com") }
        assertTrue(outcome.isSuccess)
        assertNull(outcome.getOrNull())
    }

    @Test
    fun not_found_is_reported_as_absent() = runBlocking {
        serve { MockResponse().setResponseCode(404).setBody("{}") }
        assertNull(api().fetch_lane_key("identity", "bob@example.com"))
    }

    @Test
    fun lookup_sends_identity_and_recipient_address() = runBlocking {
        serve {
            MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody("{\"record\":\"abc\"}")
        }
        api().fetch_lane_key("a+b/c=", " Bob.Smith+tag@Example.com ")
        val request = server.takeRequest()
        val url = request.requestUrl!!
        assertEquals("/api/crypto/v1/ratchet/lane-key", url.encodedPath)
        assertEquals("a+b/c=", url.queryParameter("identity"))
        assertEquals("bob.smith+tag@example.com", url.queryParameter("email"))
        assertTrue(request.path!!.contains("&email=bob.smith%2Btag%40example.com"))
    }

    @Test
    fun stored_record_is_returned() = runBlocking {
        serve {
            MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody("{\"record\":\"abc\"}")
        }
        assertEquals("abc", api().fetch_lane_key("identity", "bob@example.com"))
    }
}
