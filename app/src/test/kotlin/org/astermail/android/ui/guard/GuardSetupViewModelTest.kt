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

package org.astermail.android.ui.guard

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.astermail.android.R
import org.astermail.android.api.ApiError
import org.astermail.android.api.guard.GuardApi
import org.astermail.android.api.guard.GuardChallenge
import org.astermail.android.api.guard.GuardDeviceInfo
import org.astermail.android.api.guard.GuardHoldScope
import org.astermail.android.api.guard.GuardJoinComplete
import org.astermail.android.api.guard.GuardJoinRequest
import org.astermail.android.api.guard.GuardJoinStarted
import org.astermail.android.api.guard.GuardJoinStatus
import org.astermail.android.api.guard.GuardSetupNonce
import org.astermail.android.api.guard.GuardSetupRequest
import org.astermail.android.api.guard.GuardSetupResponse
import org.astermail.android.api.guard.GuardStatus
import org.astermail.android.api.guard.GuardSwitch
import org.astermail.android.api.guard.GuardThisDevice
import org.astermail.android.api.guard.SignedAction
import org.astermail.android.api.guard.StepUpProof
import org.astermail.android.crypto.DeviceEnvelope
import org.astermail.android.crypto.DeviceKeyFingerprint
import org.astermail.android.crypto.guard.GuardActionCode
import org.astermail.android.crypto.guard.GuardCode
import org.astermail.android.crypto.guard.GuardContextSeal
import org.astermail.android.crypto.guard.GuardDigests
import org.astermail.android.guard.GuardDeviceStore
import org.astermail.android.guard.GuardNoLockScreenException
import org.astermail.android.guard.generate_box_keys
import org.astermail.android.guard.guard_box_keys
import org.astermail.android.guard.guard_error_message
import org.astermail.android.guard.guard_sign_result
import org.astermail.android.guard.guard_signer
import org.astermail.android.storage.InMemoryPrefs
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GuardSetupViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val user = UUID.fromString("0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0")
    private val device = UUID.fromString("a1a2a3a4-b1b2-c1c2-d1d2-e1e2e3e4e5e6")
    private val join_id = UUID.fromString("11111111-2222-4333-8444-555555555555")
    private val nonce = ByteArray(32) { (it + 3).toByte() }
    private val keys: guard_box_keys = generate_box_keys()
    private val pair: KeyPair = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()
    private val code_secret = ByteArray(20) { (it + 1).toByte() }
    private val action_nonce = ByteArray(32) { (it + 9).toByte() }
    private val rescue = "BCDFGHJKMNPQRTVWXY2345678"

    private inner class fake_deps : guard_setup_deps {
        val created = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        var create_failure: Throwable? = null
        private var counter = 0
        var current_user: UUID = user
        override fun user_id(): UUID = current_user
        override fun new_box_keys(): guard_box_keys = keys
        override fun new_action_alias(): String = "setup_alias_${++counter}"
        override suspend fun create_action_key(alias: String): ByteArray {
            create_failure?.let { throw it }
            created += alias
            return uncompressed(pair.public as ECPublicKey)
        }
        override fun delete_action_key(alias: String) {
            deleted += alias
        }
        override fun device_name(): String = "Pixel"
        override fun pick_number(): Int = 42
        override fun new_request_id(): UUID = join_id
        override fun rescue_code(): String = rescue
        override suspend fun password_hash(password: String): String? = "hash-of-" + password.length
    }

    private inner class soft_signer : guard_signer {
        var messages = mutableListOf<ByteArray>()
        override suspend fun sign(message: ByteArray): guard_sign_result {
            messages += message
            val s = Signature.getInstance("SHA256withECDSA")
            s.initSign(pair.private)
            s.update(message)
            return guard_sign_result.signed(s.sign())
        }
    }

    @Before
    fun set_up() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tear_down() {
        Dispatchers.resetMain()
    }

    private fun uncompressed(pub: ECPublicKey): ByteArray {
        fun fixed(v: BigInteger): ByteArray {
            val raw = v.toByteArray()
            val out = ByteArray(32)
            val src = if (raw.size > 32) raw.copyOfRange(raw.size - 32, raw.size) else raw
            System.arraycopy(src, 0, out, 32 - src.size, src.size)
            return out
        }
        return byteArrayOf(4) + fixed(pub.w.affineX) + fixed(pub.w.affineY)
    }

    private fun verifies(message: ByteArray, der: ByteArray): Boolean {
        val s = Signature.getInstance("SHA256withECDSA")
        s.initVerify(pair.public)
        s.update(message)
        return s.verify(der)
    }

    private fun sealed_secret(): String = DeviceEnvelope.base64url_encode(
        GuardContextSeal.seal(code_secret, GuardContextSeal.code_secret_aad(device), keys.x25519_pk, keys.mlkem_pk),
    )

    private fun api(status: GuardStatus = GuardStatus()): GuardApi = mockk(relaxed = true) {
        coEvery { status() } returns status
        coEvery { setup_nonce() } returns GuardSetupNonce(DeviceEnvelope.base64url_encode(nonce))
        coEvery { challenge() } returns GuardChallenge(DeviceEnvelope.base64url_encode(action_nonce))
        coEvery { put_switches(any(), any(), any()) } returns enrolled_on_status()
        coEvery { setup(any()) } returns GuardSetupResponse(device.toString(), sealed_secret())
        coEvery { join(any()) } returns GuardJoinStarted("req-1", "2026-11-15T10:05:00Z")
        coEvery { join_status("req-1") } returns GuardJoinStatus("approved")
        coEvery { join_complete("req-1") } returns GuardJoinComplete(device.toString(), sealed_secret())
    }

    private fun on_status() = GuardStatus(
        switches = GuardSwitch.NEW_DEVICE_APPROVAL,
        enrolled_at = "2026-11-01T00:00:00Z",
        this_device = null,
        devices = listOf(GuardDeviceInfo(id = "d-1", name = "Laptop", device_type = "desktop", approved_at = "2026-11-01T00:00:00Z")),
    )

    private fun enrolled_on_status() = GuardStatus(
        switches = GUARD_DEFAULT_SWITCHES,
        hold_scopes = GUARD_ALL_SCOPES,
        enrolled_at = "2026-12-16T00:00:00Z",
        this_device = GuardThisDevice(device.toString()),
    )

    private fun walk_to_password(vm: GuardSetupViewModel) {
        vm.to_choose()
        vm.to_rescue()
        vm.to_confirm_rescue()
        vm.on_confirm_input(rescue.takeLast(5).lowercase())
        assertTrue(vm.confirm_rescue())
        vm.on_password("correct horse")
    }

    @Test
    fun rescue_code_has_25_alphabet_characters() {
        repeat(20) {
            val code = generate_rescue_code(SecureRandom())
            assertEquals(25, code.length)
            assertTrue(code.all { it in GuardCode.ALPHABET })
        }
    }

    @Test
    fun switch_combinations_are_validated() {
        assertFalse(valid_switches(4, 0))
        assertTrue(valid_switches(5, 0))
        assertFalse(valid_switches(1, 1))
        assertTrue(valid_switches(GUARD_DEFAULT_SWITCHES, GUARD_ALL_SCOPES))
        assertFalse(valid_switches(0, 0))
    }

    @Test
    fun mail_apps_turns_on_new_device_approval_and_hold_off_clears_scopes() {
        val start = guard_selection(GuardSwitch.HOLD_CHANGES, GUARD_ALL_SCOPES)
        val with_apps = guard_toggle_switch(start, GuardSwitch.APPROVE_MAIL_APPS)
        assertEquals(GuardSwitch.NEW_DEVICE_APPROVAL, with_apps.switches and GuardSwitch.NEW_DEVICE_APPROVAL)
        val no_hold = guard_toggle_switch(with_apps, GuardSwitch.HOLD_CHANGES)
        assertEquals(0, no_hold.scopes)
        assertEquals(no_hold, guard_toggle_scope(no_hold, GuardHoldScope.FORWARDING_RULES))
    }

    @Test
    fun default_selection_is_approval_and_hold_with_all_scopes() = runTest(dispatcher) {
        val vm = GuardSetupViewModel(api(), GuardDeviceStore(InMemoryPrefs()), fake_deps())
        advanceUntilIdle()
        assertEquals(guard_setup_step.intro, vm.state.value.step)
        assertEquals(GUARD_DEFAULT_SWITCHES, vm.state.value.switches)
        assertEquals(GUARD_ALL_SCOPES, vm.state.value.scopes)
    }

    @Test
    fun confirm_rejects_a_wrong_last_group() = runTest(dispatcher) {
        val vm = GuardSetupViewModel(api(), GuardDeviceStore(InMemoryPrefs()), fake_deps())
        advanceUntilIdle()
        vm.to_choose()
        vm.to_rescue()
        vm.to_confirm_rescue()
        vm.on_confirm_input("BCDFG")
        assertFalse(vm.confirm_rescue())
        assertEquals(guard_setup_step.confirm_rescue, vm.state.value.step)
        assertEquals(guard_setup_notice.wrong_group, vm.state.value.notice)
    }

    @Test
    fun setup_sends_plain_rescue_code_and_enroll_signature() = runTest(dispatcher) {
        val api = api()
        val store = GuardDeviceStore(InMemoryPrefs())
        val vm = GuardSetupViewModel(api, store, fake_deps())
        advanceUntilIdle()
        walk_to_password(vm)
        val signer = soft_signer()
        vm.run_setup(signer)
        val sent = slot<GuardSetupRequest>()
        coVerify { api.setup(capture(sent)) }
        assertEquals(rescue, sent.captured.rescue_code)
        assertFalse(sent.captured.rescue_code.contains('-'))
        assertEquals("mobile", sent.captured.device.device_type)
        val action_pk = GuardDigests.compress_p256(uncompressed(pair.public as ECPublicKey))
        assertArrayEquals(action_pk, DeviceEnvelope.base64url_decode(sent.captured.device.action_pk))
        val digest = GuardDigests.keys_digest(keys.ed25519_pk, keys.mlkem_pk, keys.x25519_pk, action_pk)
        val der = DeviceEnvelope.base64url_decode(sent.captured.possession_signature)
        assertTrue(verifies(GuardDigests.action_message(GuardActionCode.ENROLL, user, nonce, digest), der))
        assertFalse(verifies(GuardDigests.action_message(GuardActionCode.JOIN, user, nonce, digest), der))
        assertTrue(sent.captured.proof is StepUpProof.Password)
        assertEquals(GUARD_DEFAULT_SWITCHES, sent.captured.switches)
        assertEquals(GUARD_ALL_SCOPES, sent.captured.hold_scopes)
        assertArrayEquals(code_secret, store.code_secret(user))
        assertEquals(device, store.device_id(user))
        assertEquals(guard_setup_step.done, vm.state.value.step)
        assertEquals("", vm.state.value.password)
    }

    @Test
    fun setup_saves_its_alias_and_keeps_the_key() = runTest(dispatcher) {
        val store = GuardDeviceStore(InMemoryPrefs())
        val deps = fake_deps()
        val vm = GuardSetupViewModel(api(), store, deps)
        advanceUntilIdle()
        walk_to_password(vm)
        vm.run_setup(soft_signer())
        assertEquals("setup_alias_1", store.stored_action_alias(user))
        assertTrue(deps.deleted.isEmpty())
    }

    @Test
    fun failed_setup_deletes_its_new_key() = runTest(dispatcher) {
        val api = api()
        coEvery { api.setup(any()) } throws java.io.IOException("offline")
        val store = GuardDeviceStore(InMemoryPrefs())
        val deps = fake_deps()
        val vm = GuardSetupViewModel(api, store, deps)
        advanceUntilIdle()
        walk_to_password(vm)
        vm.run_setup(soft_signer())
        assertEquals(listOf("setup_alias_1"), deps.deleted)
        assertNull(store.stored_action_alias(user))
    }

    @Test
    fun denied_join_deletes_its_new_key() = runTest(dispatcher) {
        val api = api(on_status())
        coEvery { api.join_status("req-1") } returns GuardJoinStatus("denied")
        val deps = fake_deps()
        val vm = GuardSetupViewModel(api, GuardDeviceStore(InMemoryPrefs()), deps)
        advanceUntilIdle()
        vm.run_join(soft_signer())
        vm.poll_once()
        assertEquals(listOf("setup_alias_1"), deps.deleted)
    }

    @Test
    fun canceled_prompt_makes_no_setup_call() = runTest(dispatcher) {
        val api = api()
        val deps = fake_deps()
        val vm = GuardSetupViewModel(api, GuardDeviceStore(InMemoryPrefs()), deps)
        advanceUntilIdle()
        walk_to_password(vm)
        vm.run_setup(guard_signer { guard_sign_result.canceled })
        coVerify(exactly = 0) { api.setup(any()) }
        assertEquals(deps.created, deps.deleted)
        assertEquals(guard_setup_step.password, vm.state.value.step)
        assertEquals(guard_setup_notice.canceled, vm.state.value.notice)
    }

    @Test
    fun totp_required_shows_the_code_field() = runTest(dispatcher) {
        val api = api()
        coEvery { api.setup(any()) } throws ApiError.ForbiddenError("totp", "TOTP_REQUIRED")
        val vm = GuardSetupViewModel(api, GuardDeviceStore(InMemoryPrefs()), fake_deps())
        advanceUntilIdle()
        walk_to_password(vm)
        vm.run_setup(soft_signer())
        assertTrue(vm.state.value.show_totp)
        assertEquals(guard_setup_notice.totp_required, vm.state.value.notice)
        assertFalse(vm.state.value.can_submit)
    }

    @Test
    fun missing_second_device_is_shown_before_any_step_up() = runTest(dispatcher) {
        val api = api(GuardStatus(backup_device_available = false))
        val vm = GuardSetupViewModel(api, GuardDeviceStore(InMemoryPrefs()), fake_deps())
        advanceUntilIdle()
        assertEquals(guard_setup_step.needs_backup, vm.state.value.step)
        coEvery { api.status() } returns GuardStatus(backup_device_available = true)
        vm.run_recheck_backup()
        assertEquals(guard_setup_step.intro, vm.state.value.step)
    }

    @Test
    fun backup_refusal_at_the_last_step_resumes_at_the_password_step() = runTest(dispatcher) {
        val api = api(GuardStatus(backup_device_available = true))
        coEvery { api.setup(any()) } throws ApiError.Conflict("backup", "GUARD_BACKUP_DEVICE_REQUIRED")
        val deps = fake_deps()
        val vm = GuardSetupViewModel(api, GuardDeviceStore(InMemoryPrefs()), deps)
        advanceUntilIdle()
        walk_to_password(vm)
        vm.run_setup(soft_signer())
        assertEquals(guard_setup_step.needs_backup, vm.state.value.step)
        assertEquals(deps.created, deps.deleted)
        coEvery { api.status() } returns GuardStatus(backup_device_available = false)
        vm.run_recheck_backup()
        assertEquals(guard_setup_step.needs_backup, vm.state.value.step)
        assertEquals(guard_setup_notice.backup_still_missing, vm.state.value.notice)
        coEvery { api.status() } returns GuardStatus(backup_device_available = true)
        vm.run_recheck_backup()
        assertEquals(guard_setup_step.password, vm.state.value.step)
        assertEquals(rescue, vm.state.value.rescue_code)
        assertTrue(vm.state.value.can_submit)
    }

    @Test
    fun a_used_code_asks_for_the_next_one() = runTest(dispatcher) {
        val api = api()
        coEvery { api.setup(any()) } throws ApiError.ValidationError(listOf("used"), "TOTP_CODE_REPLAYED")
        val vm = GuardSetupViewModel(api, GuardDeviceStore(InMemoryPrefs()), fake_deps())
        advanceUntilIdle()
        walk_to_password(vm)
        vm.on_totp("123456")
        vm.run_setup(soft_signer())
        assertEquals(guard_setup_step.password, vm.state.value.step)
        assertEquals(guard_setup_notice.totp_used, vm.state.value.notice)
        assertTrue(vm.state.value.show_totp)
        assertEquals("", vm.state.value.totp)
        assertTrue(guard_setup_notice_on_code(vm.state.value))
    }

    @Test
    fun a_password_notice_stays_on_the_password_field() {
        val wrong = guard_setup_ui(step = guard_setup_step.password, show_totp = true, notice = guard_setup_notice.wrong_password)
        assertFalse(guard_setup_notice_on_code(wrong))
        assertFalse(guard_setup_notice_on_code(wrong.copy(notice = guard_setup_notice.totp_used, show_totp = false)))
        assertTrue(guard_setup_notice_on_code(wrong.copy(notice = guard_setup_notice.totp_required)))
    }

    @Test
    fun guard_on_with_no_approver_does_not_offer_a_join() = runTest(dispatcher) {
        val api = api(on_status().copy(devices = emptyList()))
        val vm = GuardSetupViewModel(api, GuardDeviceStore(InMemoryPrefs()), fake_deps())
        advanceUntilIdle()
        assertEquals(guard_setup_step.no_approver, vm.state.value.step)
    }

    @Test
    fun a_join_the_server_refuses_for_lack_of_an_approver_stops_offering_it() = runTest(dispatcher) {
        val api = api(on_status())
        coEvery { api.join(any()) } throws ApiError.Conflict("none", "GUARD_NO_APPROVER")
        val vm = GuardSetupViewModel(api, GuardDeviceStore(InMemoryPrefs()), fake_deps())
        advanceUntilIdle()
        vm.run_join(soft_signer())
        assertEquals(guard_setup_step.no_approver, vm.state.value.step)
    }

    @Test
    fun guard_disabled_hides_the_wizard() = runTest(dispatcher) {
        val api = api()
        coEvery { api.status() } throws ApiError.NotFoundError
        val vm = GuardSetupViewModel(api, GuardDeviceStore(InMemoryPrefs()), fake_deps())
        advanceUntilIdle()
        assertEquals(guard_setup_step.hidden, vm.state.value.step)
    }

    @Test
    fun guard_on_with_this_device_shows_status() = runTest(dispatcher) {
        val api = api(on_status().copy(this_device = GuardThisDevice(device.toString())))
        val vm = GuardSetupViewModel(api, GuardDeviceStore(InMemoryPrefs()), fake_deps())
        advanceUntilIdle()
        assertEquals(guard_setup_step.already_on, vm.state.value.step)
    }

    @Test
    fun guard_on_without_this_device_joins_with_code_10() = runTest(dispatcher) {
        val api = api(on_status())
        val store = GuardDeviceStore(InMemoryPrefs())
        val vm = GuardSetupViewModel(api, store, fake_deps())
        advanceUntilIdle()
        assertEquals(guard_setup_step.join_intro, vm.state.value.step)
        vm.run_join(soft_signer())
        assertEquals(guard_setup_step.join_waiting, vm.state.value.step)
        assertEquals(42, vm.state.value.join_number)
        assertEquals(
            DeviceKeyFingerprint.of(keys.ed25519_pk, keys.mlkem_pk, keys.x25519_pk, GuardDigests.compress_p256(uncompressed(pair.public as ECPublicKey))),
            vm.state.value.join_fingerprint,
        )
        val sent = slot<GuardJoinRequest>()
        coVerify { api.join(capture(sent)) }
        coVerify(exactly = 0) { api.setup(any()) }
        val action_pk = GuardDigests.compress_p256(uncompressed(pair.public as ECPublicKey))
        val digest = GuardDigests.keys_digest(keys.ed25519_pk, keys.mlkem_pk, keys.x25519_pk, action_pk)
        val der = DeviceEnvelope.base64url_decode(sent.captured.action.signature)
        assertTrue(verifies(GuardDigests.action_message(GuardActionCode.JOIN, user, nonce, digest), der))
        assertEquals(listOf(2), sent.captured.envelope_versions)
        assertEquals(join_id.toString(), sent.captured.request_id)
        assertArrayEquals(
            GuardDigests.number_hash(join_id, 42),
            DeviceEnvelope.base64url_decode(sent.captured.number_hash),
        )
        vm.poll_once()
        coVerify { api.join_complete("req-1") }
        assertEquals(guard_setup_step.join_done, vm.state.value.step)
        assertArrayEquals(code_secret, store.code_secret(user))
        assertNull(vm.state.value.join_number)
    }

    @Test
    fun denied_join_ends_without_saving() = runTest(dispatcher) {
        val api = api(on_status())
        coEvery { api.join_status("req-1") } returns GuardJoinStatus("denied")
        val store = GuardDeviceStore(InMemoryPrefs())
        val vm = GuardSetupViewModel(api, store, fake_deps())
        advanceUntilIdle()
        vm.run_join(soft_signer())
        vm.poll_once()
        assertEquals(guard_setup_step.join_denied, vm.state.value.step)
        assertNull(store.code_secret(user))
        coVerify(exactly = 0) { api.join_complete(any()) }
    }

    @Test
    fun setup_turns_guard_on_with_a_signed_switch_change() = runTest(dispatcher) {
        val api = api()
        val store = GuardDeviceStore(InMemoryPrefs())
        val vm = GuardSetupViewModel(api, store, fake_deps())
        advanceUntilIdle()
        walk_to_password(vm)
        val signer = soft_signer()
        vm.run_setup(signer)
        val switches = slot<Int>()
        val scopes = slot<Int>()
        val action = slot<SignedAction>()
        coVerify(exactly = 1) { api.put_switches(capture(switches), capture(scopes), capture(action)) }
        assertEquals(GUARD_DEFAULT_SWITCHES, switches.captured)
        assertEquals(GUARD_ALL_SCOPES, scopes.captured)
        assertEquals(DeviceEnvelope.base64url_encode(action_nonce), action.captured.nonce)
        val message = GuardDigests.action_message(
            GuardActionCode.SWITCHES,
            user,
            action_nonce,
            GuardDigests.switches_subject(GUARD_DEFAULT_SWITCHES, GUARD_ALL_SCOPES),
        )
        assertTrue(verifies(message, DeviceEnvelope.base64url_decode(action.captured.signature)))
        assertEquals(guard_setup_step.done, vm.state.value.step)
        assertEquals(device, store.device_id(user))
    }

    @Test
    fun a_failed_activation_stays_on_the_rescue_check_and_can_be_retried() = runTest(dispatcher) {
        val api = api()
        coEvery { api.put_switches(any(), any(), any()) } throws ApiError.Conflict("phone", "GUARD_MOBILE_DEVICE_REQUIRED")
        val store = GuardDeviceStore(InMemoryPrefs())
        val deps = fake_deps()
        val vm = GuardSetupViewModel(api, store, deps)
        advanceUntilIdle()
        walk_to_password(vm)
        vm.run_setup(soft_signer())
        assertEquals(guard_setup_step.confirm_rescue, vm.state.value.step)
        assertEquals(guard_setup_notice.failed, vm.state.value.notice)
        assertTrue(vm.state.value.activation_pending)
        assertEquals(rescue, vm.state.value.rescue_code)
        assertEquals("", vm.state.value.password)
        assertEquals(device, store.device_id(user))
        assertTrue(deps.deleted.isEmpty())
        vm.back()
        assertEquals(guard_setup_step.confirm_rescue, vm.state.value.step)

        for (unconfirmed in listOf(GuardStatus(), enrolled_on_status().copy(hold_scopes = 0))) {
            coEvery { api.put_switches(any(), any(), any()) } returns unconfirmed
            assertTrue(vm.confirm_rescue(soft_signer()))
            advanceUntilIdle()
            assertEquals(guard_setup_step.confirm_rescue, vm.state.value.step)
            assertEquals(guard_setup_notice.failed, vm.state.value.notice)
            assertTrue(vm.state.value.activation_pending)
            assertEquals(device, store.device_id(user))
        }

        coEvery { api.put_switches(any(), any(), any()) } returns enrolled_on_status()
        assertTrue(vm.confirm_rescue(soft_signer()))
        advanceUntilIdle()
        assertEquals(guard_setup_step.done, vm.state.value.step)
        assertNull(vm.state.value.notice)
        assertFalse(vm.state.value.activation_pending)
        coVerify(exactly = 1) { api.setup(any()) }
        coVerify(exactly = 4) { api.put_switches(any(), any(), any()) }
    }

    @Test
    fun a_canceled_activation_prompt_can_be_retried() = runTest(dispatcher) {
        val api = api()
        val vm = GuardSetupViewModel(api, GuardDeviceStore(InMemoryPrefs()), fake_deps())
        advanceUntilIdle()
        walk_to_password(vm)
        var calls = 0
        val signer = soft_signer()
        val cancel_second = guard_signer { message ->
            calls += 1
            if (calls == 1) signer.sign(message) else guard_sign_result.canceled
        }
        vm.run_setup(cancel_second)
        assertEquals(guard_setup_step.confirm_rescue, vm.state.value.step)
        assertEquals(guard_setup_notice.canceled, vm.state.value.notice)
        coVerify(exactly = 0) { api.put_switches(any(), any(), any()) }
        assertTrue(vm.confirm_rescue(soft_signer()))
        advanceUntilIdle()
        assertEquals(guard_setup_step.done, vm.state.value.step)
    }

    @Test
    fun a_server_that_turned_guard_on_at_setup_needs_no_activation() = runTest(dispatcher) {
        val api = api()
        coEvery { api.setup(any()) } returns GuardSetupResponse(device.toString(), sealed_secret(), enrolled_on_status())
        val vm = GuardSetupViewModel(api, GuardDeviceStore(InMemoryPrefs()), fake_deps())
        advanceUntilIdle()
        walk_to_password(vm)
        vm.run_setup(soft_signer())
        assertEquals(guard_setup_step.done, vm.state.value.step)
        coVerify(exactly = 0) { api.challenge() }
        coVerify(exactly = 0) { api.put_switches(any(), any(), any()) }
    }

    private class full_disk_prefs : android.content.SharedPreferences by InMemoryPrefs() {
        override fun edit(): android.content.SharedPreferences.Editor =
            mockk(relaxed = true) { every { putString(any(), any()) } returns this }
    }

    @Test
    fun setup_without_a_screen_lock_asks_for_one() = runTest(dispatcher) {
        val api = api()
        val deps = fake_deps().apply { create_failure = GuardNoLockScreenException() }
        val vm = GuardSetupViewModel(api, GuardDeviceStore(InMemoryPrefs()), deps)
        advanceUntilIdle()
        walk_to_password(vm)
        vm.run_setup(soft_signer())
        assertEquals(guard_setup_step.password, vm.state.value.step)
        assertEquals(guard_setup_notice.no_lock_screen, vm.state.value.notice)
        coVerify(exactly = 0) { api.setup(any()) }
    }

    @Test
    fun join_without_a_screen_lock_asks_for_one() = runTest(dispatcher) {
        val api = api(on_status())
        val deps = fake_deps().apply { create_failure = GuardNoLockScreenException() }
        val vm = GuardSetupViewModel(api, GuardDeviceStore(InMemoryPrefs()), deps)
        advanceUntilIdle()
        vm.run_join(soft_signer())
        assertEquals(guard_setup_step.join_intro, vm.state.value.step)
        assertEquals(guard_setup_notice.no_lock_screen, vm.state.value.notice)
        coVerify(exactly = 0) { api.join(any()) }
    }

    @Test
    fun setup_is_not_done_when_the_keys_cannot_be_saved() = runTest(dispatcher) {
        val api = api()
        val deps = fake_deps()
        val vm = GuardSetupViewModel(api, GuardDeviceStore(full_disk_prefs()), deps)
        advanceUntilIdle()
        walk_to_password(vm)
        vm.run_setup(soft_signer())
        assertEquals(guard_setup_step.password, vm.state.value.step)
        assertEquals(guard_setup_notice.failed, vm.state.value.notice)
        assertEquals(guard_setup_phase.register, vm.state.value.failed_phase)
        assertEquals(listOf("setup_alias_1"), deps.deleted)
        coVerify(exactly = 0) { api.put_switches(any(), any(), any()) }
    }

    @Test
    fun join_is_not_done_when_the_keys_cannot_be_saved() = runTest(dispatcher) {
        val deps = fake_deps()
        val vm = GuardSetupViewModel(api(on_status()), GuardDeviceStore(full_disk_prefs()), deps)
        advanceUntilIdle()
        vm.run_join(soft_signer())
        advanceUntilIdle()
        assertEquals(guard_setup_step.failed, vm.state.value.step)
        assertEquals(guard_error_message(R.string.guard_error_keys_not_saved), vm.state.value.error)
    }

    private class filling_disk_prefs(
        private val memory: InMemoryPrefs = InMemoryPrefs(),
    ) : android.content.SharedPreferences by memory {
        var full = false
        var saved = 0
        override fun edit(): android.content.SharedPreferences.Editor {
            val inner = memory.edit()
            return object : android.content.SharedPreferences.Editor by inner {
                override fun putString(key: String?, value: String?): android.content.SharedPreferences.Editor = apply { inner.putString(key, value) }
                override fun commit(): Boolean {
                    inner.commit()
                    if (!full) saved++
                    return !full
                }
            }
        }
    }

    private fun assert_secrets_wiped() {
        assertTrue(keys.x25519_sk.all { it == 0.toByte() })
        assertTrue(keys.mlkem_sk.all { it == 0.toByte() })
        assertTrue(keys.ed25519_sk!!.all { it == 0.toByte() })
    }

    @Test
    fun a_join_finishes_once_the_keys_can_be_saved() = runTest(dispatcher) {
        val api = api(on_status())
        val prefs = filling_disk_prefs()
        val store = GuardDeviceStore(prefs)
        val old = generate_box_keys()
        store.save_enrollment(
            user, UUID.randomUUID(), ByteArray(20), old.x25519_sk, old.mlkem_sk, old.x25519_pk, old.mlkem_pk, old.ed25519_pk,
            old.ed25519_sk, "old_alias",
        )
        val deps = fake_deps()
        val vm = GuardSetupViewModel(api, store, deps)
        advanceUntilIdle()
        val box_secret = keys.x25519_sk.copyOf()
        prefs.full = true
        vm.run_join(soft_signer())
        advanceUntilIdle()
        assertEquals(guard_setup_step.failed, vm.state.value.step)
        vm.retry()
        advanceUntilIdle()
        assertEquals(guard_setup_step.failed, vm.state.value.step)
        assertEquals(1, prefs.saved)
        assertTrue(deps.deleted.isEmpty())
        prefs.full = false
        vm.retry()
        advanceUntilIdle()
        assertEquals(guard_setup_step.join_done, vm.state.value.step)
        assertNull(vm.state.value.error)
        assertEquals(2, prefs.saved)
        assertArrayEquals(code_secret, store.code_secret(user))
        assertArrayEquals(box_secret, store.box_keys(user)!!.x25519_sk)
        assertEquals("setup_alias_1", store.stored_action_alias(user))
        assertEquals(listOf("old_alias"), deps.deleted)
        assert_secrets_wiped()
        coVerify(exactly = 1) { api.join(any()) }
        coVerify(exactly = 1) { api.join_complete(any()) }
    }

    @Test
    fun closing_the_screen_drops_unsaved_join_keys() = runTest(dispatcher) {
        val deps = fake_deps()
        val store = GuardDeviceStore(filling_disk_prefs().apply { full = true })
        val vm = GuardSetupViewModel(api(on_status()), store, deps)
        val owner = androidx.lifecycle.ViewModelStore().apply { put("guard_setup", vm) }
        advanceUntilIdle()
        vm.run_join(soft_signer())
        advanceUntilIdle()
        assertEquals(guard_setup_step.failed, vm.state.value.step)
        owner.clear()
        assertNull(store.device_id(user))
        assertEquals(listOf("setup_alias_1"), deps.deleted)
        assert_secrets_wiped()
    }

    @Test
    fun another_account_cannot_finish_an_unsaved_join() = runTest(dispatcher) {
        val api = api(on_status())
        val prefs = filling_disk_prefs().apply { full = true }
        val deps = fake_deps()
        val vm = GuardSetupViewModel(api, GuardDeviceStore(prefs), deps)
        advanceUntilIdle()
        vm.run_join(soft_signer())
        advanceUntilIdle()
        prefs.full = false
        deps.current_user = UUID.randomUUID()
        vm.retry()
        advanceUntilIdle()
        assertEquals(guard_setup_step.join_intro, vm.state.value.step)
        assertEquals(0, prefs.saved)
        assertEquals(listOf("setup_alias_1"), deps.deleted)
        assert_secrets_wiped()
    }

    @Test
    fun a_denied_join_wipes_its_keys() = runTest(dispatcher) {
        val api = api(on_status())
        coEvery { api.join_status("req-1") } returns GuardJoinStatus("denied")
        val vm = GuardSetupViewModel(api, GuardDeviceStore(InMemoryPrefs()), fake_deps())
        advanceUntilIdle()
        vm.run_join(soft_signer())
        vm.poll_once()
        assertEquals(guard_setup_step.join_denied, vm.state.value.step)
        assert_secrets_wiped()
    }

    private fun assert_starts_over_with_a_new_key(api: GuardApi, first: guard_signer, recover: () -> Unit) = runTest(dispatcher) {
        val store = GuardDeviceStore(InMemoryPrefs())
        val deps = fake_deps()
        val vm = GuardSetupViewModel(api, store, deps)
        advanceUntilIdle()
        walk_to_password(vm)
        vm.run_setup(first)
        assertEquals(guard_setup_step.password, vm.state.value.step)
        assertFalse(vm.state.value.activation_pending)
        assertEquals(rescue, vm.state.value.rescue_code)
        recover()
        vm.on_password("correct horse")
        vm.run_setup(soft_signer())
        assertEquals(guard_setup_step.done, vm.state.value.step)
        assertEquals("setup_alias_2", store.stored_action_alias(user))
        assertEquals(listOf("setup_alias_1"), deps.deleted)
        coVerify(exactly = 2) { api.setup(any()) }
    }

    @Test
    fun a_key_lost_before_activation_starts_over_with_a_new_key() {
        val working = soft_signer()
        var signed = 0
        val signer = guard_signer { message ->
            if (signed++ == 0) working.sign(message) else guard_sign_result.key_lost
        }
        assert_starts_over_with_a_new_key(api(), signer) {}
    }

    @Test
    fun a_phone_the_server_no_longer_knows_starts_over_with_a_new_key() {
        val refused = ApiError.ForbiddenError("phone", "GUARD_DEVICE_REQUIRED")
        val at_challenge = api()
        coEvery { at_challenge.challenge() } throws refused
        assert_starts_over_with_a_new_key(at_challenge, soft_signer()) {
            coEvery { at_challenge.challenge() } returns GuardChallenge(DeviceEnvelope.base64url_encode(action_nonce))
        }
        val at_switches = api()
        coEvery { at_switches.put_switches(any(), any(), any()) } throws refused
        assert_starts_over_with_a_new_key(at_switches, soft_signer()) {
            coEvery { at_switches.put_switches(any(), any(), any()) } returns enrolled_on_status()
        }
    }

    private fun failures_that_keep_the_key(): List<Throwable> = listOf(
        java.net.SocketTimeoutException("timeout"),
        java.io.IOException("offline"),
        ApiError.NetworkError,
        ApiError.ServerError(500),
        ApiError.ServerError(502),
        ApiError.ServerError(503),
        ApiError.UnauthorizedError,
        ApiError.InvalidCredentials(),
        ApiError.RateLimited(),
        ApiError.RateLimited(code = "GUARD_DEVICE_REQUIRED"),
        ApiError.GuardRetry("GUARD_PAUSED", 30),
        ApiError.GuardRetry("GUARD_DEVICE_REQUIRED", 30),
        ApiError.Conflict("conflict", "GUARD_DEVICE_REQUIRED"),
        ApiError.ValidationError(listOf("invalid"), "GUARD_DEVICE_REQUIRED"),
        ApiError.ForbiddenError(),
        ApiError.ForbiddenError("action", "GUARD_ACTION_INVALID"),
        ApiError.ForbiddenError("phone", "GUARD_DEVICE_UNKNOWN"),
        ApiError.UnknownError("unclear"),
    )

    private suspend fun assert_keeps_its_key(
        failure: Throwable,
        fail: (GuardApi) -> Unit,
        recover: (GuardApi) -> Unit,
    ) {
        val api = api()
        fail(api)
        val store = GuardDeviceStore(InMemoryPrefs())
        val deps = fake_deps()
        val vm = GuardSetupViewModel(api, store, deps)
        vm.load()
        walk_to_password(vm)
        vm.run_setup(soft_signer())
        val name = failure.toString()
        assertEquals(name, guard_setup_step.confirm_rescue, vm.state.value.step)
        assertEquals(name, guard_setup_notice.failed, vm.state.value.notice)
        assertTrue(name, vm.state.value.activation_pending)
        assertEquals(name, listOf("setup_alias_1"), deps.created)
        assertEquals(name, emptyList<String>(), deps.deleted)
        assertEquals(name, "setup_alias_1", store.stored_action_alias(user))
        recover(api)
        vm.run_activation(soft_signer())
        assertEquals(name, guard_setup_step.done, vm.state.value.step)
        assertEquals(name, "setup_alias_1", store.stored_action_alias(user))
        assertEquals(name, listOf("setup_alias_1"), deps.created)
        coVerify(exactly = 1) { api.setup(any()) }
    }

    @Test
    fun a_failed_challenge_keeps_the_key_and_retries_activation() = runTest(dispatcher) {
        for (failure in failures_that_keep_the_key()) {
            assert_keeps_its_key(
                failure,
                { api -> coEvery { api.challenge() } throws failure },
                { api ->
                    coEvery { api.challenge() } returns GuardChallenge(DeviceEnvelope.base64url_encode(action_nonce))
                },
            )
        }
    }

    @Test
    fun a_failed_switch_update_keeps_the_key_and_retries_activation() = runTest(dispatcher) {
        for (failure in failures_that_keep_the_key()) {
            assert_keeps_its_key(
                failure,
                { api -> coEvery { api.put_switches(any(), any(), any()) } throws failure },
                { api -> coEvery { api.put_switches(any(), any(), any()) } returns enrolled_on_status() },
            )
        }
    }

    @Test
    fun a_new_key_needs_the_identity_check_again() = runTest(dispatcher) {
        val api = api()
        coEvery { api.put_switches(any(), any(), any()) } throws ApiError.ForbiddenError("phone", "GUARD_DEVICE_REQUIRED")
        val store = GuardDeviceStore(InMemoryPrefs())
        val deps = fake_deps()
        val vm = GuardSetupViewModel(api, store, deps)
        advanceUntilIdle()
        walk_to_password(vm)
        vm.run_setup(soft_signer())
        assertEquals(guard_setup_step.password, vm.state.value.step)
        assertEquals("", vm.state.value.password)
        assertEquals("", vm.state.value.totp)
        vm.run_setup(soft_signer())
        vm.run_activation(soft_signer())
        assertEquals(listOf("setup_alias_1"), deps.created)
        assertEquals(emptyList<String>(), deps.deleted)
        assertEquals("setup_alias_1", store.stored_action_alias(user))
        coVerify(exactly = 1) { api.setup(any()) }
        coVerify(exactly = 1) { api.put_switches(any(), any(), any()) }
    }

    @Test
    fun a_refused_replacement_keeps_the_stored_key() = runTest(dispatcher) {
        val api = api()
        coEvery { api.put_switches(any(), any(), any()) } throws ApiError.ForbiddenError("phone", "GUARD_DEVICE_REQUIRED")
        val store = GuardDeviceStore(InMemoryPrefs())
        val deps = fake_deps()
        val vm = GuardSetupViewModel(api, store, deps)
        advanceUntilIdle()
        walk_to_password(vm)
        vm.run_setup(soft_signer())
        coEvery { api.setup(any()) } throws ApiError.InvalidCredentials()
        vm.on_password("wrong horse")
        vm.run_setup(soft_signer())
        assertEquals(guard_setup_step.password, vm.state.value.step)
        assertEquals(guard_setup_notice.wrong_password, vm.state.value.notice)
        assertEquals(listOf("setup_alias_2"), deps.deleted)
        assertEquals("setup_alias_1", store.stored_action_alias(user))
    }

    @Test
    fun a_failed_check_does_not_blame_the_connection() = runTest(dispatcher) {
        val working = soft_signer()
        for (failing_call in 0..1) {
            var signed = 0
            val vm = GuardSetupViewModel(api(), GuardDeviceStore(InMemoryPrefs()), fake_deps())
            advanceUntilIdle()
            walk_to_password(vm)
            vm.run_setup(
                guard_signer { message ->
                    if (signed++ == failing_call) guard_sign_result.failed("prompt_1") else working.sign(message)
                },
            )
            assertEquals(guard_setup_notice.failed, vm.state.value.notice)
            assertEquals(R.string.guard_setup_failed_confirm, guard_setup_phase_failure(vm.state.value.failed_phase))
        }
    }
}
