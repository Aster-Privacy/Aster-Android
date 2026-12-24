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
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.astermail.android.api.auth.AuthApiImpl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SignOutBearerTest {
    private lateinit var server: MockWebServer
    private val sent = CopyOnWriteArrayList<Pair<String, List<String>>>()
    private var logout_status = 200

    @Before
    fun setup() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty().substringBefore('?')
                val bearers = request.headers.values("Authorization")
                sent += path to bearers
                val status = when {
                    path == LOGOUT -> logout_status
                    bearers == listOf("Bearer expired") -> 401
                    else -> 200
                }
                val response = MockResponse()
                    .setResponseCode(status)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"user_id":"u1"}""")
                return if (status == 401) response.setHeader("WWW-Authenticate", "Bearer") else response
            }
        }
        server.start()
    }

    @After
    fun teardown() {
        server.shutdown()
    }

    private class SessionTokens(
        private var current: BearerTokens?,
        private val renewed: BearerTokens? = null,
    ) : TokenProvider {
        var renewals = 0

        override suspend fun load(): BearerTokens? = current
        override suspend fun refresh(): BearerTokens? {
            renewals++
            current = renewed
            return renewed
        }
        override suspend fun clear() {}
    }

    private fun auth_for(tokens: TokenProvider) = AuthApiImpl(
        ApiClient(
            base_url = server.url("/").toString().trimEnd('/'),
            token_provider = tokens,
            initial_csrf = "session-A:1799999999.sig",
            allow_cleartext_for_test = true,
        ),
    )

    private fun logout_bearers() = sent.filter { it.first == LOGOUT }.map { it.second }

    @Test
    fun sign_out_carries_the_access_token_once() = runBlocking {
        auth_for(SessionTokens(BearerTokens("first", "first-renewal"))).logout()

        assertEquals(listOf(listOf("Bearer first")), logout_bearers())
    }

    @Test
    fun each_session_signs_out_with_its_own_access_token() = runBlocking {
        val first = auth_for(SessionTokens(BearerTokens("first", "first-renewal")))
        val second = auth_for(SessionTokens(BearerTokens("second", "second-renewal")))
        first.me()
        second.logout()
        first.logout()

        assertEquals(listOf(listOf("Bearer second"), listOf("Bearer first")), logout_bearers())
    }

    @Test
    fun sign_out_after_a_renewal_carries_the_renewed_access_token() = runBlocking {
        val tokens = SessionTokens(
            BearerTokens("expired", "first-renewal"),
            BearerTokens("renewed", "second-renewal"),
        )
        val auth = auth_for(tokens)
        auth.me()
        auth.logout()

        assertEquals(1, tokens.renewals)
        assertEquals(listOf(listOf("Bearer renewed")), logout_bearers())
    }

    @Test
    fun a_refused_sign_out_is_sent_once_and_renews_nothing() = runBlocking {
        logout_status = 401
        val tokens = SessionTokens(
            BearerTokens("first", "first-renewal"),
            BearerTokens("renewed", "second-renewal"),
        )

        assertTrue(runCatching { auth_for(tokens).logout() }.isFailure)
        assertEquals(0, tokens.renewals)
        assertEquals(listOf(listOf("Bearer first")), logout_bearers())
    }

    @Test
    fun sign_out_without_a_session_sends_no_access_token() = runBlocking {
        auth_for(SessionTokens(null)).logout()

        assertEquals(listOf(emptyList<String>()), logout_bearers())
    }

    private companion object {
        const val LOGOUT = "/api/core/v1/auth/logout"
    }
}
