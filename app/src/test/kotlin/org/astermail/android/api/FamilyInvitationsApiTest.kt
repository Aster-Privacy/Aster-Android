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
import org.astermail.android.api.family.FamilyRetentionRule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun a_join_that_named_no_plan_leaves_the_confirmation_out() = runBlocking {
        body = """{"family_group_id":"g","plan_code":"family","allocated_storage_bytes":0}"""
        api().join_with_link("invite-link-for-tests", null) { true }
        assertEquals("""{"token":"invite-link-for-tests"}""", family_calls.single().body.readUtf8())
    }

    @Test
    fun accepting_with_a_rule_sends_its_version() = runBlocking {
        body = """{"family_group_id":"g","plan_code":"family","allocated_storage_bytes":5}"""
        api().accept_invitation("abc", true, 3) { true }
        assertEquals("""{"confirmed":true,"accepted_rule_version":3}""", family_calls.single().body.readUtf8())
    }

    @Test
    fun joining_with_a_rule_sends_its_version() = runBlocking {
        body = """{"family_group_id":"g","plan_code":"family","allocated_storage_bytes":0}"""
        api().join_with_link("invite-link-for-tests", true, 3) { true }
        assertTrue(family_calls.single().body.readUtf8().contains("\"accepted_rule_version\":3"))
    }

    @Test
    fun the_plans_key_is_read_and_sent_with_both_calls() = runBlocking {
        body = """{"invitations":[{"state":"ready","id":"abc","account_address":"me@example.org",
            "ending_plans_key":"plans-key"},{"state":"full","id":"def","account_address":"me@example.org",
            "ending_plans_key":null},{"state":"ready","id":"ghi","account_address":"me@example.org"}]}"""
        val keys = api().list_invitations().invitations.map { it.ending_plans_key }
        assertEquals(listOf("plans-key", null, null), keys)
        body = """{"family_group_id":"g","plan_code":"family","allocated_storage_bytes":0}"""
        api().join_with_link("invite-link-for-tests", true, null, keys.first()) { true }
        api().accept_invitation("abc", true, null, keys.first()) { true }
        assertEquals(
            listOf(
                """{"token":"invite-link-for-tests","confirmed":true,"ending_plans_key":"plans-key"}""",
                """{"confirmed":true,"ending_plans_key":"plans-key"}""",
            ),
            family_calls.takeLast(2).map { it.body.readUtf8() },
        )
    }

    @Test
    fun reads_the_rule_of_an_invitation() = runBlocking {
        body = """{"invitations":[{"state":"ready","id":"abc","account_address":"me@example.org",
            "retention_rule":{"version":3,"trash_days":30,"spam_days":null}}]}"""
        val rule = api().list_invitations().invitations.single().retention_rule
        assertEquals(FamilyRetentionRule(version = 3, trash_days = 30, spam_days = null), rule)
    }

    @Test
    fun an_older_policy_answer_has_no_rule_question() = runBlocking {
        body = """{"trash_retention_days":30,"spam_retention_days":null,"sent_retention_days":null,
            "all_mail_retention_days":null,"enforce_on_members":true}"""
        val policy = api().member_retention()
        assertFalse(policy.needs_answer)
        assertNull(policy.plan_rule)
        assertNull(policy.state)
        assertEquals("/api/payments/v1/family/member/retention-policy", family_calls.single().path)
    }

    @Test
    fun the_start_of_an_accepted_rule_is_read() = runBlocking {
        body = """{"state":"accepted","needs_answer":false,"limit_starts_at":"2099-01-01T00:00:00Z",
            "plan_rule":{"version":3,"trash_days":30,"spam_days":7}}"""
        assertEquals("2099-01-01T00:00:00Z", api().member_retention().limit_starts_at)
    }

    @Test
    fun answering_the_rule_sends_the_version_and_the_choice() = runBlocking {
        body = """{"state":"declined","needs_answer":false,"plan_rule":{"version":3,"trash_days":30,"spam_days":7}}"""
        assertEquals("declined", api().answer_retention(3, false) { true }.state)
        val sent = family_calls.single()
        assertEquals("POST", sent.method)
        assertEquals("/api/payments/v1/family/member/retention-policy/answer", sent.path)
        assertEquals("""{"version":3,"accepted":false}""", sent.body.readUtf8())
    }

    @Test
    fun reads_the_plan_settings_of_an_invitation() = runBlocking {
        body = """{"invitations":[{"state":"ready","id":"abc","account_address":"me@example.org",
            "plan_policy":{"filters":[{"id":"f1","name":"Block","description":null,"filter_type":"sender",
            "field":"from","operator":"contains","value":"example.net","action":"block","applies_to":"all",
            "priority":0}],"security":{"require_2fa":true,"require_2fa_grace_days":7,"allow_imap_smtp":true,
            "max_sessions_per_member":null,"session_timeout_hours":12,"block_external_forwarding":false},
            "payload_hash":"abc123"}}]}"""
        val policy = api().list_invitations().invitations.single().plan_policy
        assertEquals("abc123", policy?.payload_hash)
        assertEquals("example.net", policy?.filters?.single()?.value)
        assertEquals(12, policy?.security?.session_timeout_hours)
    }

    @Test
    fun joining_and_accepting_send_the_plan_settings_hash() = runBlocking {
        body = """{"family_group_id":"g","plan_code":"family","allocated_storage_bytes":0}"""
        api().join_with_link("invite-link-for-tests", true, null, null, "abc123") { true }
        api().accept_invitation("abc", true, null, null, "abc123") { true }
        assertEquals(
            listOf(
                """{"token":"invite-link-for-tests","confirmed":true,"accepted_policy_hash":"abc123"}""",
                """{"confirmed":true,"accepted_policy_hash":"abc123"}""",
            ),
            family_calls.map { it.body.readUtf8() },
        )
    }

    @Test
    fun member_plan_settings_are_read_and_answered() = runBlocking {
        body = """{"current":{"filters":[],"security":{"require_2fa":true}},"payload_hash":"abc123",
            "state":null,"needs_answer":true,"accepted":null}"""
        assertTrue(api().member_plan_policy().needs_answer)
        api().answer_plan_policy("abc123", false) { true }
        assertEquals(
            listOf("/api/payments/v1/family/member/plan-policy", "/api/payments/v1/family/member/plan-policy/answer"),
            family_calls.map { it.path },
        )
        assertEquals("""{"payload_hash":"abc123","accepted":false}""", family_calls.last().body.readUtf8())
    }

    @Test
    fun reads_requests_from_an_older_server() = runBlocking {
        body = """[{"id":"r1","kind":"retention_policy","description":"Note","admin_username":"sam",
            "created_at":"2026-12-01T00:00:00Z","expires_at":"2026-12-08T00:00:00Z","responded":false,"accepted":null}]"""
        val request = api().list_consent_requests().single()
        assertEquals("pending", request.status)
        assertNull(request.change)
        assertNull(request.payload_hash)
        assertEquals(
            "/api/payments/v1/family/member/consent-requests?include_cancelled=true",
            family_calls.single().path,
        )
    }

    @Test
    fun answering_a_request_sends_the_hash_only_when_there_is_one() = runBlocking {
        body = """{"status":"pending"}"""
        api().answer_consent_request("r1", true, "abc") { true }
        api().answer_consent_request("r1", false, null) { true }
        assertEquals("/api/payments/v1/family/member/consent-requests/r1/respond", family_calls.first().path)
        assertEquals(
            listOf("""{"accepted":true,"payload_hash":"abc"}""", """{"accepted":false}"""),
            family_calls.map { it.body.readUtf8() },
        )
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
            409 to "FAMILY_RULE_CHANGED",
            409 to "FAMILY_CONSENT_CHANGED",
            409 to "FAMILY_CONSENT_CANCELLED",
        ).forEach { (http, code) ->
            assertEquals(code, api_error_code(failure(http, """{"error":"text","code":"$code"}""")!!))
        }
    }

    @Test
    fun a_server_fault_is_not_a_final_answer() {
        assertTrue(failure(503, "") is ApiError.ServerError)
    }
}
