//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the AGPLv3 as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// AGPLv3 for more details.
//
// You should have received a copy of the AGPLv3
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//
package org.astermail.android.devices

import android.content.Context
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.astermail.android.api.ApiError
import org.astermail.android.api.devices.DeviceCodeApi
import org.astermail.android.api.devices.DeviceCodeConfirmResponse
import org.astermail.android.api.devices.DeviceLinkError
import org.astermail.android.api.devices.PendingDevice
import org.astermail.android.api.guard.GuardApi
import org.astermail.android.api.guard.GuardStatus
import org.astermail.android.api.security.ReauthProofRequest
import org.astermail.android.auth.AuthRepository
import org.astermail.android.crypto.DeviceEnvelope
import org.astermail.android.crypto.guard.GuardDigests
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.guard.GuardLinkApprover
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.ui.guard.guard_current_user
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LinkDeviceReauthTest {
    private val dispatcher = StandardTestDispatcher()
    private val user_id = UUID.fromString("0b6e2c1a-4f3d-4e5a-9b8c-7d6e5f4a3b2c")
    private val no_key: suspend (String) -> String = { throw AssertionError("no key check expected") }
    private val linked = DeviceCodeConfirmResponse(device_id = "dev_1", machine_name = "Laptop")
    private val step_up = ApiError.ForbiddenError("confirm", "STEP_UP_REQUIRED")
    private val proofs = mutableListOf<ReauthProofRequest?>()
    private val answers = ArrayDeque<Any>()
    private lateinit var api: DeviceCodeApi
    private lateinit var auth_repository: AuthRepository
    private lateinit var vm: LinkDeviceViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        api = mockk()
        auth_repository = mockk()
        coEvery { auth_repository.derive_password_hash_b64(any()) } answers { "hash:" + firstArg<String>() }
        coEvery { api.verify_code(any()) } returns pending()
        coEvery { api.confirm_code(any(), any(), any(), any()) } answers {
            proofs += arg<ReauthProofRequest?>(3)
            when (val next = answers.removeFirst()) {
                is Throwable -> throw next
                else -> next as DeviceCodeConfirmResponse
            }
        }
        val guard_api = mockk<GuardApi>(relaxed = true)
        coEvery { guard_api.status() } returns GuardStatus(switches = 0)
        val store = mockk<SessionKeyStore>(relaxed = true)
        every { store.get_passphrase() } answers { "vault-passphrase".toByteArray() }
        val context = mockk<Context>(relaxed = true)
        every { context.getString(any()) } returns "text"
        vm = LinkDeviceViewModel(
            api,
            store,
            GuardLinkApprover(guard_api, mockk(relaxed = true), guard_current_user { user_id }),
            context,
            auth_repository,
            mockk(relaxed = true),
        )
    }

    @After
    fun teardown() {
        Dispatchers.resetMain()
    }

    private fun pending(): PendingDevice {
        val ed = ByteArray(32) { 0x11 }
        val x = ByteArray(32) { 0x33 }
        val mlkem = RatchetCrypto.ml_kem_768_generate_keypair().public_key
        return PendingDevice(
            ed25519_pk = DeviceEnvelope.base64url_encode(ed),
            mlkem_pk = DeviceEnvelope.base64url_encode(mlkem),
            x25519_pk = DeviceEnvelope.base64url_encode(x),
            machine_name = "Laptop",
            device_type = "desktop",
            action_pk = null,
            keys_digest = DeviceEnvelope.base64url_encode(
                GuardDigests.keys_digest(ed, mlkem, x, GuardDigests.ABSENT_ACTION_PK),
            ),
        )
    }

    private suspend fun link(vararg server_answers: Any) {
        answers.addAll(server_answers)
        vm.on_code_change("ABCD-2345")
        vm.verify_code()
        vm.state.first { !it.is_verifying }
        vm.on_fingerprint_change(vm.state.value.fingerprint)
        vm.confirm_link(null)
        vm.state.first { !it.is_confirming }
    }

    private suspend fun answer_prompt(password: String, code: String? = null) {
        vm.confirm_reauth(password, code, no_key)
        vm.state.first { !it.is_confirming }
    }

    private fun link_test(block: suspend TestScope.() -> Unit) = runTest(dispatcher) { block() }

    @Test
    fun a_server_without_the_check_links_without_a_prompt() = link_test {
        link(linked)
        assertEquals(LinkDeviceStep.SUCCESS, vm.state.value.step)
        assertNull(vm.state.value.reauth)
        assertEquals(listOf<ReauthProofRequest?>(null), proofs)
    }

    @Test
    fun a_refused_link_asks_for_the_password_and_sends_its_hash() = link_test {
        link(step_up, linked)
        assertNotNull(vm.state.value.reauth)
        assertNull(vm.state.value.error)
        assertEquals(LinkDeviceStep.CONFIRM, vm.state.value.step)

        answer_prompt("secret")

        assertEquals(LinkDeviceStep.SUCCESS, vm.state.value.step)
        assertNull(vm.state.value.reauth)
        assertEquals(listOf(null, ReauthProofRequest(password_hash = "hash:secret")), proofs)
    }

    @Test
    fun a_wrong_password_stays_in_the_prompt_and_can_be_retried() = link_test {
        link(step_up, ApiError.InvalidCredentials, linked)
        answer_prompt("wrong")
        val prompt = vm.state.value.reauth
        assertNotNull(prompt?.error)
        assertFalse(prompt!!.busy)
        assertEquals(LinkDeviceStep.CONFIRM, vm.state.value.step)

        answer_prompt("secret")
        assertEquals(LinkDeviceStep.SUCCESS, vm.state.value.step)
    }

    @Test
    fun an_account_with_two_step_sign_in_is_asked_for_the_code() = link_test {
        link(step_up, ApiError.ValidationError(emptyList(), "TOTP_REQUIRED"), linked)
        answer_prompt("secret")
        assertTrue(vm.state.value.reauth!!.needs_code)

        answer_prompt("secret", "123456")
        assertEquals("123456", proofs.last()?.totp_code)
        assertEquals(LinkDeviceStep.SUCCESS, vm.state.value.step)
    }

    @Test
    fun canceling_the_prompt_sends_nothing_more_and_keeps_the_device() = link_test {
        link(step_up)
        vm.dismiss_reauth()
        assertNull(vm.state.value.reauth)
        assertEquals(LinkDeviceStep.CONFIRM, vm.state.value.step)
        assertNotNull(vm.state.value.pending_device)
        coVerify(exactly = 1) { api.confirm_code(any(), any(), any(), any()) }
    }

    @Test
    fun an_account_without_a_usable_password_gets_a_message() = link_test {
        coEvery { auth_repository.derive_password_hash_b64(any()) } returns null
        link(step_up)
        answer_prompt("secret")
        assertEquals("text", vm.state.value.reauth?.error)
        assertEquals(1, proofs.size)
    }

    @Test
    fun an_expired_code_leaves_the_prompt_and_starts_over() = link_test {
        link(step_up, DeviceLinkError.CodeNotFound)
        answer_prompt("secret")
        assertNull(vm.state.value.reauth)
        assertEquals(LinkDeviceStep.INPUT, vm.state.value.step)
        assertNotNull(vm.state.value.error)
    }
}
