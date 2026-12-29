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


package org.astermail.android.settings

import android.app.Application
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.astermail.android.api.ApiError
import org.astermail.android.api.auth.WebAuthnAssertionOptions
import org.astermail.android.api.security.ReauthProofRequest
import org.astermail.android.api.security.SecurityApi
import org.astermail.android.auth.AuthRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AccountProofPromptsTest {
    private val proof = ReauthProofRequest("hash")
    private val assertion_json = """
        {"id":"a2V5LTE","rawId":"a2V5LTE","type":"public-key",
         "response":{"authenticatorData":"YXV0aA","clientDataJSON":"Y2xpZW50","signature":"c2ln"}}
    """.trimIndent()

    @Before
    fun set_up() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        account_proof_prompts.clear()
    }

    @After
    fun tear_down() {
        account_proof_prompts.clear()
        Dispatchers.resetMain()
    }

    private fun view_model(): AccountProofViewModel {
        val auth_repository = mockk<AuthRepository>(relaxed = true)
        coEvery { auth_repository.derive_password_hash_b64(any()) } returns "hash"
        val security_api = mockk<SecurityApi>(relaxed = true)
        coEvery { security_api.step_up_assertion_options() } returns WebAuthnAssertionOptions(
            challenge = "Y2hhbGxlbmdl",
            challenge_token = "token-1",
            rpId = "app.astermail.org",
        )
        val context = mockk<android.content.Context> { every { getString(any()) } returns "message" }
        return AccountProofViewModel(context, auth_repository, security_api)
    }

    private fun AccountProofViewModel.answer(code: String?) {
        confirm("password", code) { assertion_json }
        runBlocking { withTimeout(10_000L) { prompt.first { !it.busy } } }
    }

    @Test
    fun two_waiting_requests_are_both_sent() = runBlocking {
        val sent = mutableListOf<String>()
        account_proof_prompts.ask("a", "one") { sent += "one" }
        account_proof_prompts.ask("a", "two") { sent += "two" }

        account_proof_prompts.serve("a", proof)

        assertEquals(listOf("one", "two"), sent)
        assertTrue(account_proof_prompts.pending.value.isEmpty())
    }

    @Test
    fun a_newer_request_for_the_same_purpose_replaces_the_older_one() = runBlocking {
        val sent = mutableListOf<String>()
        account_proof_prompts.ask("a", "one") { sent += "old" }
        account_proof_prompts.ask("a", "one") { sent += "new" }

        account_proof_prompts.serve("a", proof)

        assertEquals(listOf("new"), sent)
    }

    @Test
    fun a_request_arriving_while_another_is_sent_is_not_lost() = runBlocking {
        val sent = mutableListOf<String>()
        account_proof_prompts.ask("a", "one") {
            account_proof_prompts.ask("a", "two") { sent += "two" }
            sent += "one"
        }

        account_proof_prompts.serve("a", proof)

        assertEquals(listOf("one", "two"), sent)
    }

    @Test
    fun a_dismissed_request_is_not_asked_again() {
        account_proof_prompts.ask("a", "one") {}

        view_model().dismiss()
        account_proof_prompts.ask("a", "one") {}

        assertTrue(account_proof_prompts.pending.value.isEmpty())
    }

    @Test
    fun a_wrong_code_keeps_the_prompt_and_a_second_try_sends() {
        val sent = mutableListOf<String?>()
        account_proof_prompts.ask("a", "one") {
            sent += it.totp_code
            if (it.totp_code != "222222") throw ApiError.ValidationError(listOf("code"), code = "TOTP_REQUIRED")
        }
        val model = view_model()

        model.answer("111111")

        assertNotNull(model.prompt.value.error)
        assertEquals(1, account_proof_prompts.pending.value.size)

        model.answer("222222")

        assertEquals(listOf<String?>("111111", "222222"), sent)
        assertTrue(account_proof_prompts.pending.value.isEmpty())
    }

    @Test
    fun a_security_key_account_sends_the_assertion() {
        val sent = mutableListOf<ReauthProofRequest>()
        account_proof_prompts.ask("a", "one") {
            sent += it
            if (it.hardware_key_assertion == null) {
                throw ApiError.ValidationError(listOf("key"), code = "SECURITY_KEY_REQUIRED")
            }
        }

        view_model().answer(null)

        assertEquals("a2V5LTE", sent.last().hardware_key_assertion?.raw_id)
        assertTrue(account_proof_prompts.pending.value.isEmpty())
    }
}
