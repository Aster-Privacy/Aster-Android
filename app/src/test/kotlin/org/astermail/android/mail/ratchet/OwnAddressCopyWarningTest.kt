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

package org.astermail.android.mail.ratchet

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.ratchet.PrekeyBundleResponse
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.crypto.ratchet.DerivedAddressKey
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.mail.is_permanent_send_failure_cause
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import io.mockk.unmockkStatic
import org.junit.After
import org.junit.Before
import org.junit.Test

class OwnAddressCopyWarningTest {

    private val sender_email = "alias@aster.cx"
    private val other_email = "kchaos@aster.cx"

    @Before
    fun setup() {
        stub_android_base64()
    }

    @After
    fun teardown() {
        unmockkStatic(android.util.Base64::class)
    }

    @Test
    fun `leaving out the copy for the sending address raises a warning`() = runTest {
        val state_store = mockk<RatchetStateStore>(relaxed = true)
        val session_key_store = mockk<SessionKeyStore>(relaxed = true)
        val directory = mockk<AddressIdentityDirectory>(relaxed = true)
        val ratchet_api = mockk<RatchetApi>(relaxed = true)
        every { session_key_store.get_ratchet_identity_public_b64() } returns "account-identity"
        every { session_key_store.get_ratchet_identity_jwk() } returns "account-jwk"
        coEvery { directory.resolve_sender_identity(sender_email) } returns
            DerivedAddressKey("alias-jwk", "alias-identity")
        every { directory.own_address_identity(sender_email, any()) } returns "alias-identity"
        coEvery { state_store.load(any()) } returns null
        every { directory.local_address_bundle(any(), any()) } returns null
        coEvery { directory.resolve_recipient_bundle(any(), any(), any(), any(), any(), any()) } returns null
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns null
        val warnings = mutableListOf<String>()
        val encryptor = RatchetEncryptor(
            state_store,
            session_key_store,
            ratchet_api,
            mockk<RatchetStateSyncer>(relaxed = true),
            ConversationLocks(),
            mockk<KeysApi>(relaxed = true),
            mockk<RatchetIdentityPinStore>(relaxed = true),
            directory,
            mockk<RatchetSenderKeyHeal>(relaxed = true),
        )
        encryptor.warn = { warnings.add(it) }

        runCatching {
            encryptor.encrypt_envelope(
                sender_email,
                listOf(sender_email, other_email),
                "hello",
                allow_non_post_quantum = true,
            )
        }

        assertEquals(listOf(OWN_ADDRESS_BUNDLE_MISSING_WARNING), warnings)
    }

    private class Harness(
        val encryptor: RatchetEncryptor,
        val warnings: MutableList<String>,
    ) {
        suspend fun send(sender: String, recipients: List<String>): Throwable? = runCatching {
            encryptor.encrypt_envelope(sender, recipients, "hello", allow_non_post_quantum = true)
        }.exceptionOrNull()
    }

    private fun harness(
        local_bundle: PrekeyBundleResponse? = null,
        pins: RatchetIdentityPinStore = mockk(relaxed = true),
        ratchet_api: RatchetApi,
    ): Harness {
        val state_store = mockk<RatchetStateStore>(relaxed = true)
        val session_key_store = mockk<SessionKeyStore>(relaxed = true)
        val directory = mockk<AddressIdentityDirectory>(relaxed = true)
        every { session_key_store.get_ratchet_identity_public_b64() } returns "account-identity"
        every { session_key_store.get_ratchet_identity_jwk() } returns "account-jwk"
        coEvery { directory.resolve_sender_identity(sender_email) } returns
            DerivedAddressKey("alias-jwk", "alias-identity")
        every { directory.own_address_identity(sender_email, any()) } returns "alias-identity"
        coEvery { state_store.load(any()) } returns null
        every { directory.local_address_bundle(any(), any()) } returns local_bundle
        coEvery { directory.resolve_recipient_bundle(any(), any(), any(), any(), any(), any()) } returns null
        val warnings = mutableListOf<String>()
        val encryptor = RatchetEncryptor(
            state_store,
            session_key_store,
            ratchet_api,
            mockk<RatchetStateSyncer>(relaxed = true),
            ConversationLocks(),
            mockk<KeysApi>(relaxed = true),
            pins,
            directory,
            mockk<RatchetSenderKeyHeal>(relaxed = true),
        )
        encryptor.warn = { warnings.add(it) }
        return Harness(encryptor, warnings)
    }

    private fun scoped_bundle(identity: String) = PrekeyBundleResponse(
        user_id = "",
        kem_identity_key = identity,
        signed_prekey = "c3Br",
        signed_prekey_signature = "c2ln",
        address_scoped = true,
    )

    @Test
    fun `an unreachable own address bundle blocks the send and can be retried`() = runTest {
        val ratchet_api = mockk<RatchetApi>(relaxed = true)
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } throws java.io.IOException("offline")
        val run = harness(ratchet_api = ratchet_api)

        val failure = run.send(sender_email, listOf(sender_email, other_email))

        assertTrue(failure is RecipientLookupUnavailableException)
        assertFalse(is_permanent_send_failure_cause(failure!!))
        assertTrue(run.warnings.isEmpty())
    }

    @Test
    fun `an own address bundle for another identity blocks the send instead of dropping the copy`() = runTest {
        val ratchet_api = mockk<RatchetApi>(relaxed = true)
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns scoped_bundle("other-identity")
        val run = harness(ratchet_api = ratchet_api)

        val failure = run.send(sender_email, listOf(sender_email, other_email))

        assertTrue(failure is RecipientLookupUnavailableException)
        assertTrue(run.warnings.isEmpty())
    }

    @Test
    fun `an own address bundle that fails verification is refused instead of dropping the copy`() = runTest {
        val ratchet_api = mockk<RatchetApi>(relaxed = true)
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns scoped_bundle("alias-identity")
        val run = harness(ratchet_api = ratchet_api)

        val failure = run.send(sender_email, listOf(sender_email, other_email))

        assertTrue(failure is OwnAddressBundleRefusedException)
        assertTrue(is_permanent_send_failure_cause(failure!!))
        assertTrue(run.warnings.isEmpty())
    }

    @Test
    fun `a pin store failure for the own address copy blocks the send and can be retried`() = runTest {
        val ratchet_api = mockk<RatchetApi>(relaxed = true)
        val pins = mockk<RatchetIdentityPinStore>(relaxed = true)
        coEvery { pins.mark_address_rooted(any(), any()) } throws IllegalStateException("store")
        val run = harness(
            local_bundle = scoped_bundle("alias-identity"),
            pins = pins,
            ratchet_api = ratchet_api,
        )

        val failure = run.send(sender_email, listOf(sender_email, other_email))

        assertTrue(failure is RecipientLookupUnavailableException)
        assertFalse(is_permanent_send_failure_cause(failure!!))
        assertTrue(run.warnings.isEmpty())
    }
}
