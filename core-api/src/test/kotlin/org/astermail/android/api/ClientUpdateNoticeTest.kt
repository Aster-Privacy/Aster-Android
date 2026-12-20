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

import com.sun.net.httpserver.HttpServer
import io.ktor.client.plugins.auth.providers.BearerTokens
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ClientUpdateNoticeTest {

    private lateinit var client: ApiClient

    @Before
    fun setup() {
        ClientUpdateNotice.dismiss()
        val token_provider = object : TokenProvider {
            override suspend fun load(): BearerTokens? = null
            override suspend fun refresh(): BearerTokens? = null
            override suspend fun clear() {}
        }
        client = ApiClient(
            base_url = "http://127.0.0.1:1",
            token_provider = token_provider,
            allow_cleartext_for_test = true,
        )
    }

    @After
    fun reset() {
        client.close()
        ClientUpdateNotice.dismiss()
    }

    @Test
    fun only_the_api_origin_receives_the_level_and_update_responses_keep_the_session() = runBlocking {
        val api = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val other = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val base = "http://127.0.0.1:${api.address.port}"
        val outside = "http://127.0.0.1:${other.address.port}/other"
        val provider = object : TokenProvider {
            override suspend fun load(): BearerTokens? = null
            override suspend fun refresh(): BearerTokens? = error("Unexpected refresh")
            override suspend fun clear() = error("Unexpected sign-out")
        }
        val local = ApiClient(base_url = base, token_provider = provider, allow_cleartext_for_test = true)
        try {
            for (server in listOf(api, other)) {
                server.createContext("/") { exchange ->
                    val path = exchange.requestURI.path
                    val body = when (path) {
                        "/update" -> """{"code":"CLIENT_UPGRADE_REQUIRED"}"""
                        else -> exchange.requestHeaders[CLIENT_LEVEL_HEADER]?.joinToString() ?: "absent"
                    }.toByteArray()
                    if (path == "/redirect") exchange.responseHeaders.add("Location", outside)
                    val status = when (path) {
                        "/update" -> 426
                        "/redirect" -> 302
                        else -> 200
                    }
                    exchange.sendResponseHeaders(status, body.size.toLong())
                    exchange.responseBody.use { it.write(body) }
                }
                server.start()
            }
            assertEquals("1", local.http.get("$base/core/v1/auth/login").bodyAsText())
            assertEquals("1", local.http.get("$base/guard/v1/devices").bodyAsText())
            assertEquals("absent", local.http.get(outside).bodyAsText())
            assertEquals("absent", local.http.get("$base/redirect").bodyAsText())
            val response = local.http.get("$base/update")
            assertEquals(426, response.status.value)
            assertTrue(ClientUpdateNotice.required.value)
            assertTrue(response.bodyAsText().contains(CLIENT_UPDATE_REQUIRED_CODE))
        } finally {
            local.close()
            api.stop(0)
            other.stop(0)
        }
    }

    @Test
    fun an_upgrade_reply_raises_the_update_prompt() {
        val err = client.map_http_status(426, """{"code":"CLIENT_UPGRADE_REQUIRED","error":"old client"}""")

        assertTrue(err is ApiError.UpgradeRequired)
        assertTrue(ClientUpdateNotice.required.value)
    }

    @Test
    fun dismissing_clears_the_prompt_until_the_next_reply() {
        client.map_http_status(426, """{"code":"CLIENT_UPGRADE_REQUIRED"}""")
        ClientUpdateNotice.dismiss()
        assertFalse(ClientUpdateNotice.required.value)

        client.map_http_status(426, "")
        assertTrue(ClientUpdateNotice.required.value)
    }

    @Test
    fun other_errors_never_raise_the_prompt() {
        client.map_http_status(403, """{"code":"CLIENT_UPGRADE_REQUIRED"}""")
        client.map_http_status(409, """{"code":"VAULT_LEVEL2_NOT_ADMITTED"}""")
        client.map_http_status(426, """{"code":"SOMETHING_ELSE"}""")

        assertFalse(ClientUpdateNotice.required.value)
    }

    @Test
    fun every_request_declares_vault_level_two() {
        assertEquals("2", VAULT_LEVEL)
    }
}
