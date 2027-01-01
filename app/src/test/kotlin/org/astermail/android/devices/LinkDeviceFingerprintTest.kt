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

package org.astermail.android.devices

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.astermail.android.api.devices.DeviceCodeApi
import org.astermail.android.api.devices.DeviceCodeConfirmResponse
import org.astermail.android.api.devices.PendingDevice
import org.astermail.android.crypto.DeviceEnvelope
import org.astermail.android.crypto.DeviceKeyFingerprint
import org.astermail.android.crypto.DeviceLinkProof
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.storage.SessionKeyStore
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LinkDeviceFingerprintTest {

    private val dispatcher = StandardTestDispatcher()
    private val code = "ABCD-2345"
    private val ed25519_pk = DeviceEnvelope.base64url_encode(ByteArray(32) { 1 })
    private val mlkem_pk = DeviceEnvelope.base64url_encode(ByteArray(1184) { 2 })
    private val x25519_pk = DeviceEnvelope.base64url_encode(ByteArray(32) { 3 })

    private lateinit var api: DeviceCodeApi
    private lateinit var session_key_store: SessionKeyStore

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        api = mockk(relaxed = true)
        session_key_store = mockk(relaxed = true)
        every { session_key_store.get_passphrase() } returns null
    }

    @After
    fun teardown() {
        Dispatchers.resetMain()
    }

    private fun pending(
        ed: String = ed25519_pk,
        mlkem: String = mlkem_pk,
        x: String = x25519_pk,
    ) = PendingDevice(
        ed25519_pk = ed,
        mlkem_pk = mlkem,
        x25519_pk = x,
        machine_name = "Laptop",
        device_type = "desktop",
    )

    private suspend fun run_flow(device: PendingDevice): LinkDeviceViewModel {
        coEvery { api.verify_code(any()) } returns device
        val guard_api = mockk<org.astermail.android.api.guard.GuardApi>()
        coEvery { guard_api.status() } throws IllegalStateException("off")
        val approver = org.astermail.android.guard.GuardLinkApprover(
            guard_api,
            mockk(relaxed = true),
            org.astermail.android.ui.guard.guard_current_user { null },
        )
        val vm = LinkDeviceViewModel(api, session_key_store, approver, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true))
        vm.on_code_change(code)
        vm.verify_code()
        vm.state.first { !it.is_verifying }
        return vm
    }

    private suspend fun confirm_and_settle(vm: LinkDeviceViewModel) {
        vm.confirm_link()
        vm.state.first { !it.is_confirming }
    }

    @Test
    fun `confirm step shows the shared fingerprint of the device keys`() = runTest(dispatcher) {
        val vm = run_flow(pending())

        assertEquals(LinkDeviceStep.CONFIRM, vm.state.value.step)
        assertEquals("9B16 AF79 0A6A E2F2 55D3", vm.state.value.fingerprint)
        assertEquals("", vm.state.value.fingerprint_input)
        assertFalse(vm.state.value.fingerprint_matches)
    }

    @Test
    fun `linking is refused until the fingerprint is typed`() = runTest(dispatcher) {
        val vm = run_flow(pending())

        confirm_and_settle(vm)

        assertEquals(LinkDeviceError.FINGERPRINT_MISMATCH, vm.state.value.error)
        verify(exactly = 0) { session_key_store.get_passphrase() }
        coVerify(exactly = 0) { api.confirm_code(any(), any(), any()) }
    }

    @Test
    fun `a mistyped fingerprint never seals`() = runTest(dispatcher) {
        val vm = run_flow(pending())
        vm.on_fingerprint_change("9B16 AF79 0A6A E2F2 55D4")

        assertTrue(vm.state.value.fingerprint_rejected)
        confirm_and_settle(vm)

        assertEquals(LinkDeviceError.FINGERPRINT_MISMATCH, vm.state.value.error)
        verify(exactly = 0) { session_key_store.get_passphrase() }
        coVerify(exactly = 0) { api.confirm_code(any(), any(), any()) }
    }

    @Test
    fun `a partial fingerprint is neither accepted nor rejected`() = runTest(dispatcher) {
        val vm = run_flow(pending())
        vm.on_fingerprint_change("9B16 AF79")

        assertFalse(vm.state.value.fingerprint_matches)
        assertFalse(vm.state.value.fingerprint_rejected)
        confirm_and_settle(vm)

        assertEquals(LinkDeviceError.FINGERPRINT_MISMATCH, vm.state.value.error)
        coVerify(exactly = 0) { api.confirm_code(any(), any(), any()) }
    }

    @Test
    fun `a matching fingerprint typed in lower case without spaces proceeds to sealing`() = runTest(dispatcher) {
        val vm = run_flow(pending())
        vm.on_fingerprint_change("9b16af790a6ae2f255d3")

        assertEquals("9B16 AF79 0A6A E2F2 55D3", vm.state.value.fingerprint_input)
        assertTrue(vm.state.value.fingerprint_matches)
        confirm_and_settle(vm)

        assertEquals(LinkDeviceError.SESSION_EXPIRED, vm.state.value.error)
        verify(exactly = 1) { session_key_store.get_passphrase() }
    }

    @Test
    fun `a matching fingerprint seals and confirms the link`() = runTest(dispatcher) {
        every { session_key_store.get_passphrase() } answers { "vault-passphrase".toByteArray() }
        coEvery { api.confirm_code(any(), any(), any()) } returns
            DeviceCodeConfirmResponse(device_id = "dev_1", machine_name = "Laptop")
        val real_mlkem = RatchetCrypto.ml_kem_768_generate_keypair().public_key
        val vm = run_flow(pending(mlkem = DeviceEnvelope.base64url_encode(real_mlkem)))
        vm.on_fingerprint_change(vm.state.value.fingerprint)

        confirm_and_settle(vm)

        assertEquals(LinkDeviceStep.SUCCESS, vm.state.value.step)
        assertNull(vm.state.value.error)
        coVerify(exactly = 1) { api.confirm_code(any(), any(), any()) }
    }

    private suspend fun link_and_capture(device: PendingDevice): Pair<LinkDeviceViewModel, ByteArray> {
        val envelope = slot<String>()
        every { session_key_store.get_passphrase() } answers { "vault-passphrase".toByteArray() }
        coEvery { api.confirm_code(any(), capture(envelope), any()) } returns
            DeviceCodeConfirmResponse(device_id = "dev_1", machine_name = "Laptop")
        val vm = run_flow(device)
        vm.on_fingerprint_change(vm.state.value.fingerprint)
        confirm_and_settle(vm)
        assertEquals(LinkDeviceStep.SUCCESS, vm.state.value.step)
        return vm to DeviceEnvelope.base64url_decode(envelope.captured)
    }

    @Test
    fun `a linked device gets a confirmation code that matches its envelope`() = runTest(dispatcher) {
        val keys = RatchetCrypto.ml_kem_768_generate_keypair()
        val x25519_sk = X25519PrivateKeyParameters(java.security.SecureRandom())
        val device = pending(
            mlkem = DeviceEnvelope.base64url_encode(keys.public_key),
            x = DeviceEnvelope.base64url_encode(x25519_sk.generatePublicKey().encoded),
        )
            .copy(envelope_versions = listOf(1, 2))
        val (vm, envelope) = link_and_capture(device)
        val shown = requireNotNull(vm.state.value.proof_code)
        val recipient = DeviceEnvelope.DeviceRecipient(
            ed25519_pk = DeviceEnvelope.base64url_decode(device.ed25519_pk),
            mlkem_pk = keys.public_key,
            x25519_pk = DeviceEnvelope.base64url_decode(device.x25519_pk),
        )
        val header = 4 + DeviceEnvelope.X25519_PK_BYTES + DeviceEnvelope.MLKEM_768_CT_BYTES
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        digest.update("astermail-device-enroll-v2AEV2".toByteArray())
        digest.update(recipient.ed25519_pk)
        digest.update(recipient.mlkem_pk)
        digest.update(recipient.x25519_pk)
        digest.update(envelope, 4, header - 4)
        val ct_start = 4 + DeviceEnvelope.X25519_PK_BYTES
        val x25519_shared = ByteArray(32)
        x25519_sk.generateSecret(X25519PublicKeyParameters(envelope, 4), x25519_shared, 0)
        val shared_secrets = RatchetCrypto.ml_kem_768_decapsulate(
            envelope.copyOfRange(ct_start, header),
            keys.secret_key,
        ) + x25519_shared

        assertTrue(Regex("([A-HJ-NP-Z2-9]{4}-){3}[A-HJ-NP-Z2-9]{4}").matches(shown))
        assertArrayEquals(
            DeviceLinkProof.nonce(
                DeviceLinkProof.derive_key(shown, code, recipient),
                code,
                digest.digest(),
                shared_secrets,
                "vault-passphrase".toByteArray(),
            ),
            envelope.copyOfRange(header, header + DeviceEnvelope.XNONCE_BYTES),
        )

        vm.start_over()
        assertNull(vm.state.value.proof_code)
    }

    @Test
    fun `the confirmation code is shown whatever the server reports about the device`() = runTest(dispatcher) {
        val mlkem = DeviceEnvelope.base64url_encode(RatchetCrypto.ml_kem_768_generate_keypair().public_key)
        val device = pending(mlkem = mlkem)

        for (reported in listOf(
            device,
            device.copy(envelope_versions = listOf(2), device_type = "extension"),
            device.copy(envelope_versions = listOf(1, 2), device_type = "bridge"),
            device.copy(device_type = ""),
        )) {
            val (vm, envelope) = link_and_capture(reported)
            assertNotNull(vm.state.value.proof_code)
            assertEquals("AEV2", String(envelope, 0, 4))
        }
    }

    @Test
    fun `a device that only offers the first envelope version is refused`() = runTest(dispatcher) {
        every { session_key_store.get_passphrase() } answers { "vault-passphrase".toByteArray() }
        val mlkem = DeviceEnvelope.base64url_encode(RatchetCrypto.ml_kem_768_generate_keypair().public_key)
        val vm = run_flow(pending(mlkem = mlkem).copy(envelope_versions = listOf(1)))
        vm.on_fingerprint_change(vm.state.value.fingerprint)
        confirm_and_settle(vm)

        assertEquals(LinkDeviceError.INVALID_DEVICE_KEYS, vm.state.value.error)
        assertTrue(vm.state.value.request_failed)
        assertNull(vm.state.value.proof_code)
        coVerify(exactly = 0) { api.confirm_code(any(), any(), any()) }
    }

    @Test
    fun `a failed approval asks for a new code and a local mistake does not`() = runTest(dispatcher) {
        every { session_key_store.get_passphrase() } answers { "vault-passphrase".toByteArray() }
        coEvery { api.confirm_code(any(), any(), any()) } throws IllegalStateException("offline")
        val mlkem = DeviceEnvelope.base64url_encode(RatchetCrypto.ml_kem_768_generate_keypair().public_key)
        val vm = run_flow(pending(mlkem = mlkem))
        confirm_and_settle(vm)
        assertEquals(LinkDeviceError.FINGERPRINT_MISMATCH, vm.state.value.error)
        assertFalse(vm.state.value.request_failed)

        vm.on_fingerprint_change(vm.state.value.fingerprint)
        confirm_and_settle(vm)

        assertEquals(LinkDeviceError.FAILED, vm.state.value.error)
        assertTrue(vm.state.value.request_failed)
    }

    @Test
    fun `fingerprint comparison rejects empty and short values`() {
        val shown = "9B16 AF79 0A6A E2F2 55D3"
        assertTrue(DeviceKeyFingerprint.matches(shown, shown))
        assertTrue(DeviceKeyFingerprint.matches("9b16af790a6ae2f255d3", shown))
        assertFalse(DeviceKeyFingerprint.matches("", shown))
        assertFalse(DeviceKeyFingerprint.matches(shown, ""))
        assertFalse(DeviceKeyFingerprint.matches("9B16", "9B16"))
        assertFalse(DeviceKeyFingerprint.matches(shown, "9B16 AF79 0A6A E2F2 55D2"))
    }

    @Test
    fun `fingerprint input keeps only hex digits in groups of four`() {
        assertEquals("ABCD EF01 2345 6789 ABCD", DeviceKeyFingerprint.format_input("ab-cd ef01 2345 6789 abcd ffff"))
        assertEquals("ABCD EF01 2345 6789 ABCD", DeviceKeyFingerprint.normalize("abcd-ef01-2345-6789-abcd"))
        assertNull(DeviceKeyFingerprint.normalize("ABCD EF01 2345 6789 ABCG"))
        assertNull(DeviceKeyFingerprint.normalize("ABCD EF01 2345 6789"))
    }

    @Test
    fun `the fingerprint shown on the device proceeds to sealing`() = runTest(dispatcher) {
        val vm = run_flow(pending())
        vm.on_fingerprint_change("9B16 AF79 0A6A E2F2 55D3")

        confirm_and_settle(vm)

        assertEquals(LinkDeviceError.SESSION_EXPIRED, vm.state.value.error)
        verify(exactly = 1) { session_key_store.get_passphrase() }
    }

    @Test
    fun `wrong size post quantum key never reaches the confirm step`() = runTest(dispatcher) {
        val vm = run_flow(pending(mlkem = DeviceEnvelope.base64url_encode(ByteArray(1183) { 2 })))

        assertEquals(LinkDeviceStep.INPUT, vm.state.value.step)
        assertEquals(LinkDeviceError.INVALID_DEVICE_KEYS, vm.state.value.error)
    }

    @Test
    fun `wrong size classical key never reaches the confirm step`() = runTest(dispatcher) {
        val vm = run_flow(pending(x = DeviceEnvelope.base64url_encode(ByteArray(16))))

        assertEquals(LinkDeviceStep.INPUT, vm.state.value.step)
        assertEquals(LinkDeviceError.INVALID_DEVICE_KEYS, vm.state.value.error)
    }

    @Test
    fun `undecodable keys never reach the confirm step`() = runTest(dispatcher) {
        val vm = run_flow(pending(ed = "not*base64"))

        assertEquals(LinkDeviceStep.INPUT, vm.state.value.step)
        assertEquals(LinkDeviceError.INVALID_DEVICE_KEYS, vm.state.value.error)
        verify(exactly = 0) { session_key_store.get_passphrase() }
    }

    @Test
    fun `cancel clears the fingerprint and confirmation`() = runTest(dispatcher) {
        val vm = run_flow(pending())
        vm.on_fingerprint_change("9B16 AF79 0A6A E2F2 55D3")

        vm.cancel_confirm()

        assertEquals("", vm.state.value.fingerprint)
        assertEquals("", vm.state.value.fingerprint_input)
        assertEquals(LinkDeviceStep.INPUT, vm.state.value.step)
    }
}
