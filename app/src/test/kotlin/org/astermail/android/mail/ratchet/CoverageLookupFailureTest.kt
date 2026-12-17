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
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.crypto.ratchet.DerivedAddressKey
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.storage.SessionKeyStore
import org.junit.Assert.assertEquals
import io.mockk.unmockkStatic
import org.junit.After
import org.junit.Before
import org.junit.Test

class CoverageLookupFailureTest {

    private val sender_email = "hello@astermail.org"
    private val recipient_email = "kchaos@aster.cx"
    private val conversation_id = run {
        stub_android_base64()
        X3dh.derive_conversation_id(sender_email, recipient_email)
    }

    private val state_store = mockk<RatchetStateStore>(relaxed = true)
    private val session_key_store = mockk<SessionKeyStore>(relaxed = true)
    private val directory = mockk<AddressIdentityDirectory>(relaxed = true)
    private val identity_pins = mockk<RatchetIdentityPinStore>(relaxed = true)
    private val keys_api = mockk<KeysApi>(relaxed = true)

    @After
    fun teardown() {
        unmockkStatic(android.util.Base64::class)
    }

    @Before
    fun setup() {
        stub_android_base64()
        every { session_key_store.get_ratchet_identity_public_b64() } returns "sender-identity"
        coEvery { directory.resolve_sender_identity(sender_email) } returns
            DerivedAddressKey("sender-jwk", "sender-identity")
        coEvery { state_store.load(any()) } returns null
    }

    private fun encryptor(): RatchetEncryptor = RatchetEncryptor(
        state_store,
        session_key_store,
        mockk<RatchetApi>(relaxed = true),
        mockk<RatchetStateSyncer>(relaxed = true),
        ConversationLocks(),
        keys_api,
        identity_pins,
        directory,
        mockk<RatchetSenderKeyHeal>(relaxed = true),
    )

    private suspend fun coverage(): PostQuantumCoverage =
        encryptor().check_post_quantum_coverage(sender_email, listOf(recipient_email))

    @Test
    fun `a failed lookup for a new contact is reported as retryable`() = runTest {
        coEvery { directory.resolve_recipient_bundle(any(), recipient_email, conversation_id, any(), any(), any()) } throws
            RecipientLookupUnavailableException(recipient_email)

        val result = coverage()

        assertEquals(listOf(recipient_email), result.unavailable)
        assertEquals(emptyList<String>(), result.missing)
    }

    @Test
    fun `a failed lookup for an existing session is reported as retryable`() = runTest {
        coEvery { state_store.load(conversation_id) } returns RatchetState(
            conversation_id = conversation_id,
            dh_keypair = RatchetDhKeyPair("dh-public", "dh-secret"),
            root_key = "root",
            bootstrap = BootstrapData(
                ephemeral_key = "ephemeral",
                sender_identity_key = "sender-identity",
                recipient_identity_key = "peer-identity",
            ),
        )
        coEvery { directory.resolve_recipient_bundle(any(), recipient_email, conversation_id, any(), any(), any()) } throws
            java.io.IOException("offline")

        val result = coverage()

        assertEquals(listOf(recipient_email), result.unavailable)
        assertEquals(emptyList<String>(), result.missing)
    }

    @Test
    fun `a recipient without a bundle is still reported as missing`() = runTest {
        coEvery { directory.resolve_recipient_bundle(any(), recipient_email, conversation_id, any(), any(), any()) } returns null

        val result = coverage()

        assertEquals(listOf(recipient_email), result.missing)
        assertEquals(emptyList<String>(), result.unavailable)
    }

    @Test
    fun `a recipient without a bundle puts every co-recipient in the consent list`() = runTest {
        val co_recipient = "friend@aster.cx"
        val co_conversation = X3dh.derive_conversation_id(sender_email, co_recipient)
        coEvery { directory.resolve_recipient_bundle(any(), recipient_email, conversation_id, any(), any(), any()) } returns null
        coEvery { directory.resolve_recipient_bundle(any(), co_recipient, co_conversation, any(), any(), any()) } returns
            ResolvedRecipientBundle(
                bundle = org.astermail.android.api.ratchet.PrekeyBundleResponse(
                    user_id = "u_2",
                    kem_identity_key = "friend-identity",
                    signed_prekey = "friend-spk",
                    signed_prekey_signature = "friend-signature",
                    pq_kem_public_key = RatchetCrypto.b64_encode(ByteArray(X3dh.ML_KEM_768_EK_LEN)),
                ),
                scoped = true,
                trust = DirectoryTrust.ENTRY,
            )

        val result = encryptor().check_post_quantum_coverage(sender_email, listOf(recipient_email, co_recipient))

        assertEquals(listOf(recipient_email, co_recipient), result.missing)
        assertEquals(
            mapOf(recipient_email to NO_BUNDLE_IDENTITY, co_recipient to "friend-identity"),
            result.consent(),
        )
    }

    @Test
    fun `a co-recipient with post quantum keys is not listed when every recipient has a bundle`() = runTest {
        val co_recipient = "friend@aster.cx"
        coEvery { directory.resolve_recipient_bundle(any(), any(), any(), any(), any(), any()) } returns
            ResolvedRecipientBundle(
                bundle = org.astermail.android.api.ratchet.PrekeyBundleResponse(
                    user_id = "u_2",
                    kem_identity_key = "friend-identity",
                    signed_prekey = "friend-spk",
                    signed_prekey_signature = "friend-signature",
                    pq_kem_public_key = RatchetCrypto.b64_encode(ByteArray(X3dh.ML_KEM_768_EK_LEN)),
                ),
                scoped = true,
                trust = DirectoryTrust.ENTRY,
            )

        val result = encryptor().check_post_quantum_coverage(sender_email, listOf(recipient_email, co_recipient))

        assertEquals(emptyList<String>(), result.missing)
    }

    private fun stored_session() = RatchetState(
        conversation_id = conversation_id,
        dh_keypair = RatchetDhKeyPair("dh-public", "dh-secret"),
        root_key = "root",
        bootstrap = BootstrapData(
            ephemeral_key = "ephemeral",
            sender_identity_key = "sender-identity",
            recipient_identity_key = "peer-identity",
        ),
    )

    private fun establish_post_quantum() {
        every { identity_pins.is_post_quantum_established(conversation_id) } returns true
        every { identity_pins.pinned_fingerprint(conversation_id) } returns "pinned"
        every { identity_pins.is_pq_signature_seen(recipient_email, conversation_id) } returns true
    }

    private fun resolved(trust: DirectoryTrust, pq_key: String?) = ResolvedRecipientBundle(
        bundle = org.astermail.android.api.ratchet.PrekeyBundleResponse(
            user_id = "u_2",
            kem_identity_key = "peer-identity",
            signed_prekey = "peer-spk",
            signed_prekey_signature = "peer-signature",
            pq_kem_public_key = pq_key,
        ),
        scoped = true,
        trust = trust,
    )

    @Test
    fun `a failed check on an existing session is unverified and never a missing key`() = runTest {
        establish_post_quantum()
        coEvery { state_store.load(conversation_id) } returns stored_session()
        coEvery { directory.resolve_recipient_bundle(any(), recipient_email, conversation_id, any(), any(), any()) } throws
            IllegalStateException("entry could not be checked")

        val result = coverage()

        assertEquals(listOf(recipient_email), result.missing)
        assertEquals(listOf(recipient_email), result.unverified)
        assertEquals(emptyList<String>(), result.downgraded)
    }

    @Test
    fun `an unverified key in an established conversation is not reported as a missing key`() = runTest {
        establish_post_quantum()
        coEvery { directory.resolve_recipient_bundle(any(), recipient_email, conversation_id, any(), any(), any()) } returns
            resolved(DirectoryTrust.INVALID, RatchetCrypto.b64_encode(ByteArray(X3dh.ML_KEM_768_EK_LEN)))

        val result = coverage()

        assertEquals(listOf(recipient_email), result.unverified)
        assertEquals(emptyList<String>(), result.downgraded)
    }

    @Test
    fun `an absent key in an established conversation is still reported as a downgrade`() = runTest {
        establish_post_quantum()
        coEvery { directory.resolve_recipient_bundle(any(), recipient_email, conversation_id, any(), any(), any()) } returns
            resolved(DirectoryTrust.ENTRY, null)

        val result = coverage()

        assertEquals(listOf(recipient_email), result.downgraded)
        assertEquals(emptyList<String>(), result.unverified)
    }

    @Test
    fun `a withdrawn bundle on an established session is still reported as a downgrade`() = runTest {
        establish_post_quantum()
        coEvery { state_store.load(conversation_id) } returns stored_session()
        coEvery { directory.resolve_recipient_bundle(any(), recipient_email, conversation_id, any(), any(), any()) } returns null

        val result = coverage()

        assertEquals(listOf(recipient_email), result.downgraded)
        assertEquals(emptyList<String>(), result.unverified)
    }

    @Test
    fun `an owner key lookup that fails offline is reported as retryable`() = runTest {
        establish_post_quantum()
        every { identity_pins.owner_key_pin(recipient_email) } returns "owner-fingerprint"
        coEvery { keys_api.get_recipient_public_key(any(), any()) } throws java.io.IOException("offline")
        coEvery { directory.resolve_recipient_bundle(any(), recipient_email, conversation_id, any(), any(), any()) } returns
            resolved(DirectoryTrust.ACCOUNT, RatchetCrypto.b64_encode(ByteArray(X3dh.ML_KEM_768_EK_LEN)))

        val result = coverage()

        assertEquals(listOf(recipient_email), result.unavailable)
        assertEquals(emptyList<String>(), result.missing)
    }
}
