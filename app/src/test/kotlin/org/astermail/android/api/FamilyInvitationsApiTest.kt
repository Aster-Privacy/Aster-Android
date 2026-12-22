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
import org.astermail.android.api.family.FamilyAccountChanged
import org.astermail.android.api.family.FamilyApiImpl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FamilyInvitationsApiTest {
    private lateinit var server: MockWebServer
    private val family_calls = mutableListOf<RecordedRequest>()
    private var status = 200
    private var body = "{}"

    @Before
    fun setup() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val answer = MockResponse().setHeader("Content-Type", "application/json")
                if (request.path?.contains("/family/") != true) return answer.setBody("""{"csrf_token":"csrf-value"}""")
                synchronized(family_calls) { family_calls += request }
                return answer.setResponseCode(status).setBody(body)
            }
        }
        server.start()
    }

    @After
    fun teardown() {
        server.shutdown()
    }

    private fun api(): FamilyApiImpl {
        val session = object : TokenProvider {
            override suspend fun load(): BearerTokens? = BearerTokens("access", "refresh")
            override suspend fun refresh(): BearerTokens? = null
            override suspend fun clear() {}
        }
        return FamilyApiImpl(
            ApiClient(
                base_url = server.url("/").toString().trimEnd('/'),
                token_provider = session,
                allow_cleartext_for_test = true,
            ),
        )
    }

    private fun failure(code: Int, text: String): Throwable? {
        status = code
        body = text
        return runBlocking { runCatching { api().accept_invitation("abc", false) { true } }.exceptionOrNull() }
    }

    @Test
    fun reads_the_list_with_missing_fields() = runBlocking {
        body = """{"invitations":[{"state":"ready","id":"abc","account_address":"me@example.org",
            "require_two_factor":true,"needs_confirmation":true,"open_link":false,"shares_main_address":true,
            "replaces_plan":{"name":"Star","billing":"google_play"},"later_field":1}]}"""
        val invitation = api().list_invitations().invitations.single()
        assertEquals("google_play", invitation.replaces_plan?.billing)
        assertNull(invitation.owner_name)
        assertEquals("/api/payments/v1/family/invitations", family_calls.single().path)
    }

    @Test
    fun accepting_sends_the_choice_and_nothing_else() = runBlocking {
        body = """{"family_group_id":"g","plan_code":"family","allocated_storage_bytes":5}"""
        assertEquals(5L, api().accept_invitation("abc", true) { true }.allocated_storage_bytes)
        val sent = family_calls.single()
        assertEquals("POST", sent.method)
        assertEquals("/api/payments/v1/family/invitations/abc/accept", sent.path)
        assertEquals("""{"confirmed":true}""", sent.body.readUtf8())
    }

    @Test
    fun an_unconfirmed_join_still_says_so() = runBlocking {
        body = """{"family_group_id":"g","plan_code":"family","allocated_storage_bytes":0}"""
        api().join_with_link("invite-link-for-tests", false) { true }
        val sent = family_calls.single()
        assertEquals("/api/payments/v1/family/join", sent.path)
        assertTrue(sent.body.readUtf8().contains("\"confirmed\":false"))
    }

    @Test
    fun nothing_is_sent_after_the_account_changed() = runBlocking {
        val thrown = runCatching { api().accept_invitation("abc", false) { false } }.exceptionOrNull()
        assertTrue(thrown is FamilyAccountChanged)
        assertTrue(family_calls.isEmpty())
    }

    @Test
    fun error_codes_reach_the_app() {
        listOf(
            410 to "FAMILY_INVITE_GONE",
            403 to "FAMILY_ACCOUNT_NOT_ELIGIBLE",
            409 to "FAMILY_ALREADY_MEMBER",
            409 to "FAMILY_FULL",
            409 to "FAMILY_CONFIRMATION_REQUIRED",
        ).forEach { (http, code) ->
            assertEquals(code, api_error_code(failure(http, """{"error":"text","code":"$code"}""")!!))
        }
    }

    @Test
    fun a_server_fault_is_not_a_final_answer() {
        assertTrue(failure(503, "") is ApiError.ServerError)
    }
}
