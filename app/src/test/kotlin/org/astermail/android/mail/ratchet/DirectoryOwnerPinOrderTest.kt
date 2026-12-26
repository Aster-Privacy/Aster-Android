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
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.keys.PublicKeyResponse
import org.astermail.android.api.ratchet.PrekeyBundleResponse
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.crypto.PgpKeyGenerator
import org.astermail.android.crypto.ratchet.DerivedAddressKey
import org.astermail.android.storage.SessionKeyStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import io.mockk.unmockkStatic
import org.junit.After
import org.junit.Before
import org.junit.Test

class DirectoryOwnerPinOrderTest {

    private val sender_email = "hello@astermail.org"
    private val recipient_email = "kchaos@aster.cx"
    private val conversation_id = run {
        stub_android_base64()
        X3dh.derive_conversation_id(sender_email, recipient_email)
    }

    private val state_store = mockk<RatchetStateStore>(relaxed = true)
    private val session_key_store = mockk<SessionKeyStore>(relaxed = true)
    private val identity_pins = mockk<RatchetIdentityPinStore>(relaxed = true)
    private val directory = mockk<AddressIdentityDirectory>(relaxed = true)
    private val keys_api = mockk<KeysApi>(relaxed = true)

    private val bundle = PrekeyBundleResponse(
        user_id = "u_1",
        kem_identity_key = "peer-identity",
        signed_prekey = "peer-prekey",
        signed_prekey_signature = "",
    )

    @After
    fun teardown() {
        unmockkStatic(android.util.Base64::class)
    }

    @Before
    fun setup() {
        stub_android_base64()
        every { session_key_store.get_ratchet_identity_public_b64() } returns "sender-identity"
        every { session_key_store.get_ratchet_identity_jwk() } returns "sender-jwk"
        coEvery { directory.resolve_sender_identity(sender_email) } returns
            DerivedAddressKey("sender-jwk", "sender-identity")
        every { directory.own_address_identity(any(), any()) } returns null
        coEvery { directory.commit_owner_pin(any(), any()) } returns false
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

    private suspend fun send(): Throwable? = runCatching {
        encryptor().encrypt_envelope(sender_email, listOf(recipient_email), "hello", allow_non_post_quantum = true)
    }.exceptionOrNull()

    @Test
    fun `an endorsed key change is not adopted when the owner pin cannot be saved`() = runTest {
        val resolved = ResolvedRecipientBundle(bundle, true, DirectoryTrust.ENDORSED, OwnerPinStatus.FIRST, "owner")
        coEvery { directory.resolve_recipient_bundle(any(), recipient_email, conversation_id, any(), any(), any()) } returns resolved

        val thrown = send()

        assertEquals("recipient owner key pin unavailable", thrown?.message)
        coVerify(exactly = 1) { directory.commit_owner_pin(recipient_email, resolved) }
        coVerify(exactly = 0) { identity_pins.adopt_endorsed_identity(any(), any(), any(), any()) }
    }

    private fun stored_session(): RatchetState = RatchetState(
        conversation_id = conversation_id,
        dh_keypair = RatchetDhKeyPair("dh-public", "dh-secret"),
        root_key = "root",
        bootstrap = BootstrapData(
            ephemeral_key = "ephemeral",
            sender_identity_key = "sender-identity",
            recipient_identity_key = "peer-identity",
        ),
    )

    @Test
    fun `an existing session saves the owner pin of a matching entry`() = runTest {
        coEvery { state_store.load(conversation_id) } returns stored_session()
        val resolved = ResolvedRecipientBundle(bundle, true, DirectoryTrust.ENTRY, OwnerPinStatus.FIRST, "owner")
        coEvery {
            directory.resolve_recipient_bundle(any(), recipient_email, conversation_id, "peer-identity", any(), any())
        } returns resolved

        val thrown = send()

        assertEquals("recipient owner key pin unavailable", thrown?.message)
        coVerify(exactly = 1) { directory.commit_owner_pin(recipient_email, resolved) }
    }

    @Test
    fun `an existing session leaves the owner pin alone for an entry with another identity`() = runTest {
        coEvery { state_store.load(conversation_id) } returns stored_session()
        val other = ResolvedRecipientBundle(
            bundle.copy(kem_identity_key = "other-identity"),
            true,
            DirectoryTrust.ACCOUNT,
            OwnerPinStatus.FIRST,
            "owner",
        )
        coEvery { directory.resolve_recipient_bundle(any(), recipient_email, conversation_id, any(), any(), any()) } returns other

        send()

        coVerify(exactly = 0) { directory.commit_owner_pin(recipient_email, other) }
    }

    @Test
    fun `a send leaves the owner key unpinned when the contact key is already pinned`() = runTest {
        every { identity_pins.is_peer_pinned(recipient_email) } returns true
        val resolved = ResolvedRecipientBundle(bundle, true, DirectoryTrust.ENTRY, OwnerPinStatus.FIRST, "owner")
        coEvery { directory.resolve_recipient_bundle(any(), recipient_email, conversation_id, any()) } returns resolved

        send()

        coVerify(exactly = 0) { directory.commit_owner_pin(any(), any()) }
    }

    @Test
    fun `an existing session leaves the owner key unpinned when the contact key is already pinned`() = runTest {
        every { identity_pins.is_peer_pinned(recipient_email) } returns true
        coEvery { state_store.load(conversation_id) } returns stored_session()
        val resolved = ResolvedRecipientBundle(bundle, true, DirectoryTrust.ENTRY, OwnerPinStatus.FIRST, "owner")
        coEvery {
            directory.resolve_recipient_bundle(any(), recipient_email, conversation_id, "peer-identity")
        } returns resolved

        send()

        coVerify(exactly = 0) { directory.commit_owner_pin(any(), any()) }
    }

    @Test
    fun `an endorsed entry under a new owner key never moves an already pinned contact`() = runTest {
        every { identity_pins.is_peer_pinned(recipient_email) } returns true
        val resolved = ResolvedRecipientBundle(bundle, true, DirectoryTrust.ENDORSED, OwnerPinStatus.FIRST, "owner")
        coEvery { directory.resolve_recipient_bundle(any(), recipient_email, conversation_id, any()) } returns resolved

        send()

        coVerify(exactly = 0) { directory.commit_owner_pin(any(), any()) }
        coVerify(exactly = 0) { identity_pins.adopt_endorsed_identity(any(), any(), any(), any()) }
    }
    private fun serve_changed_owner() {
        val served = PgpKeyGenerator.generate("Recipient", recipient_email, "owner-pin-fixture".toCharArray())
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse("kchaos", served.armored_public_key)
        every { identity_pins.owner_key_pin(recipient_email) } returns "saved-owner"
    }

    @Test
    fun `an entry without an owner check is refused when the served owner key differs from the saved one`() = runTest {
        serve_changed_owner()
        for (trust in listOf(DirectoryTrust.ENTRY, DirectoryTrust.ENDORSED)) {
            coEvery { directory.resolve_recipient_bundle(any(), recipient_email, conversation_id, any(), any(), any()) } returns
                ResolvedRecipientBundle(bundle, true, trust)

            assertTrue(send() is RecipientKeyUntrustedException)
        }
        coVerify(exactly = 2) { identity_pins.flag_owner_key_change(recipient_email, any(), any()) }
        coVerify(exactly = 0) { identity_pins.adopt_endorsed_identity(any(), any(), any(), any()) }
    }

    @Test
    fun `an existing session with an unchecked entry is not reused under a changed owner key`() = runTest {
        serve_changed_owner()
        coEvery { state_store.load(conversation_id) } returns stored_session()
        coEvery { directory.resolve_recipient_bundle(any(), recipient_email, conversation_id, any(), any(), any()) } returns
            ResolvedRecipientBundle(bundle, true, DirectoryTrust.ENTRY)

        assertTrue(send() is RecipientKeyUntrustedException)
    }

    @Test
    fun `an existing session is not reused when the directory reports a changed owner key`() = runTest {
        coEvery { state_store.load(conversation_id) } returns stored_session()
        coEvery { directory.resolve_recipient_bundle(any(), recipient_email, conversation_id, any(), any(), any()) } returns
            ResolvedRecipientBundle(bundle, true, DirectoryTrust.REPLACED)

        assertTrue(send() is RecipientKeyUntrustedException)
    }
}
