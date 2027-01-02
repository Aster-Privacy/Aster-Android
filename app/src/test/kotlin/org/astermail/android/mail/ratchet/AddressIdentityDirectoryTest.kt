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

import android.util.Base64
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.ratchet.AddressBundleUpload
import org.astermail.android.api.ratchet.OwnLaneKeyRow
import org.astermail.android.api.ratchet.UploadLaneKeyRequest
import org.astermail.android.api.ratchet.PrekeyBundleResponse
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.crypto.ratchet.AddressIdentity
import org.astermail.android.crypto.ratchet.AddressKeySource
import org.astermail.android.crypto.ratchet.DerivedAddressKey
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.crypto.ratchet.RecoveryLaneKey
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.TokenStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.astermail.android.mail.is_permanent_send_failure_cause
import org.astermail.android.mail.is_transient_send_cause

class AddressIdentityDirectoryTest {

    private val primary = "owner@astermail.org"
    private val alias = "Owner.Alias@aster.cx"
    private val peer_alias = "peer.side@aster.cx"
    private val conversation_id = "conv-1"

    private lateinit var session_key_store: SessionKeyStore
    private lateinit var ratchet_api: RatchetApi
    private lateinit var identity_pins: RatchetIdentityPinStore
    private lateinit var own_source: AddressKeySource
    private lateinit var peer_source: AddressKeySource
    private lateinit var peer_previous_jwk: String
    private var clock = 1_000_000L
    private var pinned: String? = null
    private var rooted = false
    private var owner_pin: String? = null

    @Before
    fun setup() {
        mockkStatic(Base64::class)
        every { Base64.encodeToString(any(), any()) } answers {
            val bytes = firstArg<ByteArray>()
            val flags = secondArg<Int>()
            if (flags and Base64.URL_SAFE != 0) {
                java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            } else {
                java.util.Base64.getEncoder().encodeToString(bytes)
            }
        }
        every { Base64.decode(any<String>(), any()) } answers {
            val value = firstArg<String>()
            val flags = secondArg<Int>()
            if (flags and Base64.URL_SAFE != 0) {
                var padded = value
                val mod = padded.length % 4
                if (mod != 0) padded += "=".repeat(4 - mod)
                java.util.Base64.getUrlDecoder().decode(padded)
            } else {
                java.util.Base64.getDecoder().decode(value)
            }
        }
        AddressIdentity.clear_cache()

        own_source = new_source()
        peer_source = new_source()
        peer_previous_jwk = to_private_jwk(RatchetCrypto.generate_p256_keypair())

        session_key_store = mockk(relaxed = true)
        every { session_key_store.get_user_email() } returns primary
        every { session_key_store.get_ratchet_identity_jwk() } returns own_source.identity_jwk
        every { session_key_store.get_ratchet_identity_public_b64() } returns own_source.identity_public
        every { session_key_store.get_ratchet_signed_prekey_jwk() } returns own_source.signed_prekey_jwk
        every { session_key_store.get_ratchet_signed_prekey_public_b64() } returns own_source.signed_prekey_public
        every { session_key_store.get_ratchet_pq_identity_secret() } returns null
        every { session_key_store.get_ratchet_pq_identity_public() } returns null
        every { session_key_store.get_ratchet_previous_keys_json() } returns null

        ratchet_api = mockk(relaxed = true)
        coEvery { ratchet_api.upload_address_bundle(any()) } returns AddressBundleUpload.Accepted(active = true)

        identity_pins = mockk(relaxed = true)
        every { identity_pins.fingerprint_of(any()) } answers { "fp:" + firstArg<String>() }
        every { identity_pins.pinned_fingerprint(any()) } answers { pinned }
        every { identity_pins.is_address_rooted(any()) } answers { rooted }
        every { identity_pins.owner_key_pin(any()) } answers { owner_pin }
    }

    @After
    fun teardown() {
        AddressIdentity.clear_cache()
        unmockkStatic(Base64::class)
    }

    private fun to_private_jwk(kp: RatchetCrypto.EcKeyPair): String {
        val d = RatchetCrypto.private_to_raw_d(kp.private_key)
        val x = kp.public_raw.copyOfRange(1, 33)
        val y = kp.public_raw.copyOfRange(33, 65)
        return "{\"kty\":\"EC\",\"crv\":\"P-256\",\"x\":\"${RatchetCrypto.b64url_encode(x)}\",\"y\":\"${RatchetCrypto.b64url_encode(y)}\",\"d\":\"${RatchetCrypto.b64url_encode(d)}\"}"
    }

    private fun new_source(): AddressKeySource {
        val identity = RatchetCrypto.generate_p256_keypair()
        val spk = RatchetCrypto.generate_p256_keypair()
        return AddressKeySource(
            identity_jwk = to_private_jwk(identity),
            identity_public = RatchetCrypto.b64_encode(identity.public_raw),
            signed_prekey_jwk = to_private_jwk(spk),
            signed_prekey_public = RatchetCrypto.b64_encode(spk.public_raw),
        )
    }

    private fun new_directory(): AddressIdentityDirectory =
        AddressIdentityDirectory(session_key_store, ratchet_api, identity_pins).also { it.now_ms = { clock } }

    private fun peer_entry(previous: List<String> = emptyList()): PrekeyBundleResponse {
        val entry = checkNotNull(AddressIdentity.sign_entry(peer_source, previous, peer_alias))
        return PrekeyBundleResponse(
            user_id = "u_peer",
            kem_identity_key = entry.kem_identity_key,
            signed_prekey = entry.signed_prekey,
            signed_prekey_signature = entry.signed_prekey_signature,
            pq_kem_public_key = entry.pq_kem_public_key,
            address_scoped = true,
        )
    }

    private fun peer_account(scoped: Boolean? = null): PrekeyBundleResponse = PrekeyBundleResponse(
        user_id = "u_peer",
        kem_identity_key = peer_source.identity_public,
        signed_prekey = peer_source.signed_prekey_public,
        signed_prekey_signature = "",
        address_scoped = scoped,
    )

    private fun rotate_signed_prekey() {
        val spk = RatchetCrypto.generate_p256_keypair()
        val previous = org.json.JSONObject()
            .put("ratchet_identity_key", own_source.identity_jwk)
            .put("ratchet_identity_public", own_source.identity_public)
            .put("ratchet_signed_prekey", own_source.signed_prekey_jwk)
            .put("ratchet_signed_prekey_public", own_source.signed_prekey_public)
        every { session_key_store.get_ratchet_previous_keys_json() } returns
            org.json.JSONArray().put(previous).toString()
        every { session_key_store.get_ratchet_signed_prekey_jwk() } returns to_private_jwk(spk)
        every { session_key_store.get_ratchet_signed_prekey_public_b64() } returns
            RatchetCrypto.b64_encode(spk.public_raw)
    }

    private fun published_entry(form: String, source: AddressKeySource = own_source, signature: String? = "signed"): PrekeyBundleResponse {
        val keys = checkNotNull(AddressIdentity.derive_key_set(source, form))
        return PrekeyBundleResponse(
            user_id = "u_own",
            kem_identity_key = keys.identity_public,
            signed_prekey = keys.signed_prekey_public,
            signed_prekey_signature = "",
            pq_kem_public_key = keys.pq_identity_public,
            address_scoped = true,
            owner_signature = signature,
        )
    }

    private fun signing_directory(
        signature: String?,
        refusals: AddressRefusalStore? = null,
    ): AddressIdentityDirectory {
        val owner_keys = mockk<AddressOwnerKeys>()
        coEvery { owner_keys.sign(any()) } returns signature
        return AddressIdentityDirectory(session_key_store, ratchet_api, identity_pins, owner_keys, refusals = refusals)
            .also { it.now_ms = { clock } }
    }

    @Test
    fun `changed keys wait for the account signature and are then published`() = runTest {
        val forms = AddressIdentity.entry_forms(alias).size
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } answers { published_entry(secondArg()) }
        rotate_signed_prekey()
        val directory = signing_directory(null)
        for (minutes in listOf(1L, 5L, 30L, 120L)) {
            assertEquals(AddressEntryState.ACTIVE, directory.address_entry_state(alias))
            clock += minutes * 60_000
            coVerify(exactly = 0) { ratchet_api.upload_address_bundle(any()) }
        }
        assertEquals(AddressEntryState.ACTIVE, directory.address_entry_state(alias))
        coVerify(exactly = forms) { ratchet_api.upload_address_bundle(match { it.owner_signature == null }) }
    }

    @Test
    fun `waiting for the account signature starts over when the clock is set back`() = runTest {
        val forms = AddressIdentity.entry_forms(alias).size
        val refusals = MemoryRefusalStore()
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } answers { published_entry(secondArg()) }
        rotate_signed_prekey()
        clock = 60L * 24 * 60 * 60_000
        signing_directory(null, refusals).address_entry_state(alias)
        clock -= 30L * 24 * 60 * 60_000
        for (minutes in listOf(1L, 5L, 30L, 120L)) {
            assertEquals(AddressEntryState.ACTIVE, signing_directory(null, refusals).address_entry_state(alias))
            clock += minutes * 60_000
            coVerify(exactly = 0) { ratchet_api.upload_address_bundle(any()) }
        }
        signing_directory(null, refusals).address_entry_state(alias)
        coVerify(exactly = forms) { ratchet_api.upload_address_bundle(match { it.owner_signature == null }) }
    }

    @Test
    fun `each step of the wait for the account signature needs its own try`() = runTest {
        val forms = AddressIdentity.entry_forms(alias).size
        val refusals = MemoryRefusalStore()
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } answers { published_entry(secondArg()) }
        rotate_signed_prekey()
        for (attempt in 1..4) {
            assertEquals(AddressEntryState.ACTIVE, signing_directory(null, refusals).address_entry_state(alias))
            coVerify(exactly = 0) { ratchet_api.upload_address_bundle(any()) }
            clock += 3L * 60 * 60_000
        }
        signing_directory(null, refusals).address_entry_state(alias)
        coVerify(exactly = forms) { ratchet_api.upload_address_bundle(match { it.owner_signature == null }) }
    }

    @Test
    fun `changed keys are published at once when they are signed`() = runTest {
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } answers { published_entry(secondArg()) }
        rotate_signed_prekey()
        signing_directory("signed").address_entry_state(alias)
        coVerify(exactly = AddressIdentity.entry_forms(alias).size) {
            ratchet_api.upload_address_bundle(match { it.owner_signature == "signed" })
        }
    }

    @Test
    fun `an unsigned publish goes ahead without a usable signed entry`() = runTest {
        val forms = AddressIdentity.entry_forms(alias).size
        val other = new_source()
        val entries = listOf<(String) -> PrekeyBundleResponse?>(
            { null },
            { throw java.io.IOException("offline") },
            { published_entry(it, signature = null) },
            { published_entry(it, other) },
        )
        rotate_signed_prekey()
        entries.forEachIndexed { index, entry ->
            coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } answers { entry(secondArg()) }
            signing_directory(null).address_entry_state(alias)
            coVerify(exactly = forms * (index + 1)) { ratchet_api.upload_address_bundle(any()) }
        }
    }

    @Test
    fun `primary address signs with the account identity`() = runTest {
        val identity = new_directory().resolve_sender_identity(primary)
        assertEquals(own_source.identity_public, identity?.identity_public)
        coVerify(exactly = 0) { ratchet_api.upload_address_bundle(any()) }
    }

    @Test
    fun `active alias signs with the derived identity and caches the state`() = runTest {
        val directory = new_directory()
        val identity = directory.resolve_sender_identity(alias)
        val expected = AddressIdentity.derive_sender_identity(own_source.identity_jwk, alias)
        assertNotNull(identity)
        assertEquals(expected?.identity_public, identity?.identity_public)
        assertNotEquals(own_source.identity_public, identity?.identity_public)
        assertEquals(identity?.identity_public, directory.own_address_identity(alias, identity!!))
        directory.resolve_sender_identity(alias)
        coVerify(exactly = 2) { ratchet_api.upload_address_bundle(any()) }
    }

    @Test
    fun `active alias publishes its own lane key for each derived identity`() = runTest {
        RecoveryLaneKeyStore.clear()
        val uploads = mutableListOf<UploadLaneKeyRequest>()
        val own_queries = mutableListOf<String>()
        coEvery { ratchet_api.fetch_own_lane_keys(any()) } answers {
            own_queries.add(firstArg())
            emptyList<OwnLaneKeyRow>()
        }
        coEvery { ratchet_api.put_lane_key(any()) } answers {
            uploads.add(firstArg())
            true
        }
        val directory = AddressIdentityDirectory(
            session_key_store,
            ratchet_api,
            identity_pins,
            lane_keys = RecoveryLaneKeyStore(ratchet_api),
        ).also { it.now_ms = { clock } }
        val identity = directory.resolve_sender_identity(alias)
        val forms = AddressIdentity.entry_forms(alias)
        val derived = forms.mapNotNull { AddressIdentity.derive_key_set(own_source, it) }
        assertEquals(forms.size, uploads.size)
        assertEquals(derived.map { it.identity_public }, own_queries)
        assertFalse(own_queries.contains(own_source.identity_public))
        val now = System.currentTimeMillis() / 1000
        val first = uploads.first()
        assertNotNull(RecoveryLaneKey.verify_record(first.record, derived.first().identity_public, now))
        assertNull(RecoveryLaneKey.verify_record(first.record, own_source.identity_public, now))
        assertNotNull(RecoveryLaneKey.open_private(derived.first().identity_jwk, first.record, first.sealed_private))
        assertNull(RecoveryLaneKey.open_private(own_source.identity_jwk, first.record, first.sealed_private))
        assertEquals(derived.first().identity_public, identity?.identity_public)
        RecoveryLaneKeyStore.clear()
    }

    @Test
    fun `only an address missing from every complete list counts as deleted`() = runTest {
        val store = io.mockk.mockk<RecoveryLaneKeyStore>(relaxed = true)
        val marked = mutableListOf<Set<String>>()
        io.mockk.every { store.set_deleted_address_forms(capture(marked)) } returns Unit
        val removed = "removed.one@aster.cx"
        every { identity_pins.saved_own_addresses() } returns listOf(removed, alias)
        val directory = AddressIdentityDirectory(session_key_store, ratchet_api, identity_pins, lane_keys = store)

        directory.remember_own_addresses("ALIAS", listOf(alias), is_complete = true)
        directory.remember_own_addresses("DOMAIN_ADDRESS", emptyList(), is_complete = true)
        assertTrue(marked.all { it.isEmpty() })

        directory.remember_own_addresses("GHOST", emptyList(), is_complete = true)
        assertEquals(AddressIdentity.entry_forms(removed).toSet() - AddressIdentity.entry_forms(alias).toSet(), marked.last())

        directory.remember_own_addresses("ALIAS", listOf(alias), is_complete = false)
        assertTrue(marked.last().isEmpty())
        directory.remember_own_addresses("ALIAS", listOf(alias, removed), is_complete = true)
        assertTrue(marked.last().isEmpty())
    }

    @Test
    fun `address rows count as tried once every list and row was read`() = runTest {
        val store = io.mockk.mockk<RecoveryLaneKeyStore>(relaxed = true)
        coEvery { ratchet_api.upload_address_bundle(any()) } returns AddressBundleUpload.Accepted(active = true)
        var is_listed = false
        every { store.begin_address_round() } returns 7
        every { store.were_rows_tried(any()) } answers { is_listed }
        val directory = AddressIdentityDirectory(session_key_store, ratchet_api, identity_pins, lane_keys = store)
            .also { it.now_ms = { clock } }
        val forms = AddressIdentity.entry_forms(alias).size
        directory.remember_own_addresses("ALIAS", listOf(alias), is_complete = true)
        directory.remember_own_addresses("DOMAIN_ADDRESS", emptyList(), is_complete = true)
        directory.remember_own_addresses("GHOST", emptyList(), is_complete = true)
        directory.publish_own_addresses("DOMAIN_ADDRESS", emptyList())
        directory.publish_own_addresses("GHOST", emptyList())
        directory.publish_own_addresses("ALIAS", listOf(alias))
        directory.publish_known_addresses()
        coVerify(exactly = forms) { store.ensure_lane_key_current(any(), any(), any()) }
        io.mockk.verify(exactly = 0) { store.note_address_rows_tried(any(), any()) }

        clock += 10L * 60 * 1000
        coEvery { store.ensure_lane_key_current(any(), any(), any()) } answers {
            is_listed = true
            false
        }
        directory.publish_known_addresses()
        coVerify(exactly = forms * 2) { store.ensure_lane_key_current(any(), any(), any()) }
        io.mockk.verify(exactly = 1) { store.note_address_rows_tried(7, own_source.identity_public) }
    }

    @Test
    fun `inactive alias publishes no lane key`() = runTest {
        RecoveryLaneKeyStore.clear()
        coEvery { ratchet_api.upload_address_bundle(any()) } returns AddressBundleUpload.Accepted(active = false)
        val directory = AddressIdentityDirectory(
            session_key_store,
            ratchet_api,
            identity_pins,
            lane_keys = RecoveryLaneKeyStore(ratchet_api),
        ).also { it.now_ms = { clock } }
        directory.resolve_sender_identity(alias)
        coVerify(exactly = 0) { ratchet_api.put_lane_key(any()) }
        coVerify(exactly = 0) { ratchet_api.fetch_own_lane_keys(any()) }
    }

    @Test
    fun `inactive alias falls back to the account identity`() = runTest {
        coEvery { ratchet_api.upload_address_bundle(any()) } returns AddressBundleUpload.Accepted(active = false)
        val directory = new_directory()
        val identity = directory.resolve_sender_identity(alias)
        assertEquals(own_source.identity_public, identity?.identity_public)
        assertNull(directory.own_address_identity(alias, identity!!))
    }

    @Test
    fun `unsupported server keeps the account identity and stops uploading`() = runTest {
        coEvery { ratchet_api.upload_address_bundle(any()) } returns AddressBundleUpload.Unsupported
        val directory = new_directory()
        assertEquals(own_source.identity_public, directory.resolve_sender_identity(alias)?.identity_public)
        directory.publish_address_entries(listOf("other@aster.cx", "third@aster.cx"))
        coVerify(exactly = 1) { ratchet_api.upload_address_bundle(any()) }
        clock += AddressIdentityDirectory.INACTIVE_RETRY_MS + 1
        directory.resolve_sender_identity(alias)
        coVerify(exactly = 2) { ratchet_api.upload_address_bundle(any()) }
    }

    @Test
    fun `refused address is not uploaded again until the hold ends`() = runTest {
        coEvery { ratchet_api.upload_address_bundle(any()) } returns AddressBundleUpload.Rejected
        val directory = new_directory()
        directory.publish_address_entries(listOf("other@aster.cx"))
        coVerify(exactly = 1) { ratchet_api.upload_address_bundle(any()) }
        clock += AddressIdentityDirectory.INACTIVE_RETRY_MS + 1
        directory.publish_address_entries(listOf("other@aster.cx"))
        coVerify(exactly = 1) { ratchet_api.upload_address_bundle(any()) }
        clock += AddressIdentityDirectory.REJECTED_HOLD_MS
        directory.publish_address_entries(listOf("other@aster.cx"))
        coVerify(exactly = 2) { ratchet_api.upload_address_bundle(any()) }
    }

    private class MemoryRefusalStore : AddressRefusalStore(io.mockk.mockk(relaxed = true)) {
        val entries = HashMap<String, Long>()
        override fun refused_until(key: String): Long = entries[key] ?: 0L
        override fun refuse(key: String, until: Long, now: Long) { entries[key] = until }
    }

    @Test
    fun `refused address is not uploaded again after a restart until the hold ends`() = runTest {
        coEvery { ratchet_api.upload_address_bundle(any()) } returns AddressBundleUpload.Rejected
        val refusals = MemoryRefusalStore()
        val directory = AddressIdentityDirectory(session_key_store, ratchet_api, identity_pins, refusals = refusals)
            .also { it.now_ms = { clock } }
        assertEquals(own_source.identity_public, directory.resolve_sender_identity(alias)?.identity_public)
        val first_round = AddressIdentity.entry_forms(AddressIdentity.normalize(alias)).size
        coVerify(exactly = first_round) { ratchet_api.upload_address_bundle(any()) }
        clock += AddressIdentityDirectory.INACTIVE_RETRY_MS + 1
        val restarted = AddressIdentityDirectory(session_key_store, ratchet_api, identity_pins, refusals = refusals)
            .also { it.now_ms = { clock } }
        assertEquals(own_source.identity_public, restarted.resolve_sender_identity(alias)?.identity_public)
        restarted.publish_address_entries(listOf(alias))
        coVerify(exactly = first_round) { ratchet_api.upload_address_bundle(any()) }
        clock += AddressIdentityDirectory.REJECTED_HOLD_MS + 1
        restarted.resolve_sender_identity(alias)
        coVerify(exactly = first_round * 2) { ratchet_api.upload_address_bundle(any()) }
    }

    private fun own_entry(source: AddressKeySource = own_source): PrekeyBundleResponse {
        val entry = checkNotNull(AddressIdentity.sign_entry(source, emptyList(), alias))
        return PrekeyBundleResponse(
            user_id = "u_owner",
            kem_identity_key = entry.kem_identity_key,
            signed_prekey = entry.signed_prekey,
            signed_prekey_signature = entry.signed_prekey_signature,
            pq_kem_public_key = entry.pq_kem_public_key,
            address_scoped = true,
        )
    }

    private fun own_account(): PrekeyBundleResponse = PrekeyBundleResponse(
        user_id = "u_owner",
        kem_identity_key = own_source.identity_public,
        signed_prekey = own_source.signed_prekey_public,
        signed_prekey_signature = "",
    )

    @Test
    fun `failed upload with no active entry sends with the account identity`() = runTest {
        coEvery { ratchet_api.upload_address_bundle(any()) } returns AddressBundleUpload.Failed
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns own_account()
        val directory = new_directory()
        val identity = directory.resolve_sender_identity(alias)
        assertEquals(own_source.identity_public, identity?.identity_public)
        assertNull(directory.own_address_identity(alias, identity!!))
    }

    @Test
    fun `failed upload with a matching active entry sends with the derived identity`() = runTest {
        coEvery { ratchet_api.upload_address_bundle(any()) } returns AddressBundleUpload.Failed
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns own_entry()
        val directory = new_directory()
        val identity = directory.resolve_sender_identity(alias)
        val expected = AddressIdentity.derive_sender_identity(own_source.identity_jwk, alias)
        assertEquals(expected?.identity_public, identity?.identity_public)
        assertEquals(expected?.identity_public, directory.own_address_identity(alias, identity!!))
    }

    @Test
    fun `failed upload with a mismatched active entry fails the send`() = runTest {
        coEvery { ratchet_api.upload_address_bundle(any()) } returns AddressBundleUpload.Failed
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns own_entry(peer_source)
        val failure = runCatching { new_directory().resolve_sender_identity(alias) }.exceptionOrNull()
        assertTrue(failure is SenderAddressEntryMismatchException)
        val wrapped = RatchetEncryptionException(null, "sender address identity unavailable", failure)
        assertTrue(is_permanent_send_failure_cause(wrapped))
    }

    @Test
    fun `failed upload and failed lookup gives a retryable error`() = runTest {
        coEvery { ratchet_api.upload_address_bundle(any()) } returns AddressBundleUpload.Failed
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } throws java.io.IOException("offline")
        val failure = runCatching { new_directory().resolve_sender_identity(alias) }.exceptionOrNull()
        assertTrue(failure is SenderIdentityLookupException)
        val wrapped = RatchetEncryptionException(null, "sender address identity unavailable", failure)
        assertTrue(is_transient_send_cause(wrapped))
        assertFalse(is_permanent_send_failure_cause(wrapped))
    }

    @Test
    fun `failed upload is retried on the next send`() = runTest {
        coEvery { ratchet_api.upload_address_bundle(any()) } returns AddressBundleUpload.Failed
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns own_account()
        val directory = new_directory()
        directory.resolve_sender_identity(alias)
        coVerify(exactly = 2) { ratchet_api.upload_address_bundle(any()) }
        coEvery { ratchet_api.upload_address_bundle(any()) } returns AddressBundleUpload.Accepted(active = true)
        assertEquals(AddressEntryState.ACTIVE, directory.address_entry_state(alias))
        coVerify(exactly = 4) { ratchet_api.upload_address_bundle(any()) }
    }

    @Test
    fun `local derivation failure uses the account identity only without an active entry`() = runTest {
        val active_entry = own_entry()
        AddressIdentity.clear_cache()
        every { session_key_store.get_ratchet_identity_jwk() } returns "not-a-key"
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns own_account()
        val identity = new_directory().resolve_sender_identity(alias)
        assertEquals(own_source.identity_public, identity?.identity_public)
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns active_entry
        val failure = runCatching { new_directory().resolve_sender_identity(alias) }.exceptionOrNull()
        assertTrue(failure is SenderAddressEntryMismatchException)
    }

    @Test
    fun `dotted and tagged primary forms count as the primary address`() = runTest {
        val directory = new_directory()
        assertTrue(directory.is_primary_address("Ow.ner@astermail.org"))
        assertTrue(directory.is_primary_address("owner+news@astermail.org"))
        assertFalse(directory.is_primary_address(alias))
        assertEquals(own_source.identity_public, directory.resolve_sender_identity("o.w.n.e.r@astermail.org")?.identity_public)
        coVerify(exactly = 0) { ratchet_api.upload_address_bundle(any()) }
        every { session_key_store.get_user_email() } returns " "
        assertTrue(directory.is_primary_address(alias))
    }

    @Test
    fun `local address bundle needs no network`() = runTest {
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } throws java.io.IOException("offline")
        val directory = new_directory()
        val derived = checkNotNull(AddressIdentity.derive_sender_identity(own_source.identity_jwk, alias))
        val bundle = directory.local_address_bundle(alias, derived.identity_public)
        assertEquals(own_entry().kem_identity_key, bundle?.kem_identity_key)
        assertEquals(own_entry().signed_prekey, bundle?.signed_prekey)
        assertNull(directory.local_address_bundle(alias, peer_source.identity_public))
    }

    @Test
    fun `publishing skips the primary address`() = runTest {
        new_directory().publish_address_entries(listOf(primary, " OWNER@astermail.org "))
        coVerify(exactly = 0) { ratchet_api.upload_address_bundle(any()) }
    }

    @Test
    fun `unpinned entry without an owner signature uses the account key`() = runTest {
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns peer_entry()
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns peer_account()
        val resolved = new_directory().resolve_recipient_bundle("peer", peer_alias, conversation_id)
        assertEquals(DirectoryTrust.ACCOUNT, resolved?.trust)
        assertFalse(resolved!!.scoped)
    }

    @Test
    fun `unpinned entry bound by the owner key is trusted as an entry`() = runTest {
        val owner_passphrase = "owner-binding-fixture"
        val owner = org.astermail.android.crypto.PgpKeyGenerator.generate("Peer", peer_alias, owner_passphrase.toCharArray())
        val entry = peer_entry()
        val text = AddressIdentity.owner_binding_text(
            peer_alias,
            entry.kem_identity_key,
            entry.signed_prekey,
            entry.pq_kem_public_key,
        )
        val armored = PrekeyBindingSigner.sign_cleartext(owner.armored_private_key, owner_passphrase.toCharArray(), text)
        val signed = entry.copy(owner_signature = java.util.Base64.getEncoder().encodeToString(armored.toByteArray(Charsets.UTF_8)))
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns signed
        val owner_keys = mockk<AddressOwnerKeys>()
        coEvery { owner_keys.account_public_key(any(), any()) } returns owner.armored_public_key
        coEvery { identity_pins.pin_owner_key_if_absent(any(), any()) } returns true
        val directory = AddressIdentityDirectory(session_key_store, ratchet_api, identity_pins, owner_keys).also { it.now_ms = { clock } }
        val resolved = directory.resolve_recipient_bundle("peer", peer_alias, conversation_id)
        assertEquals(DirectoryTrust.ENTRY, resolved?.trust)
        assertEquals(OwnerPinStatus.FIRST, resolved?.owner_pin)
        assertTrue(resolved!!.scoped)
    }

    private fun owner_signed_entry(
        source: AddressKeySource,
        owner: org.astermail.android.crypto.PgpKeyPairResult,
        passphrase: String,
        previous: List<String> = emptyList(),
    ): PrekeyBundleResponse {
        val entry = checkNotNull(AddressIdentity.sign_entry(source, previous, peer_alias))
        val text = AddressIdentity.owner_binding_text(
            peer_alias,
            entry.kem_identity_key,
            entry.signed_prekey,
            entry.pq_kem_public_key,
        )
        val armored = PrekeyBindingSigner.sign_cleartext(owner.armored_private_key, passphrase.toCharArray(), text)
        return PrekeyBundleResponse(
            user_id = "u_peer",
            kem_identity_key = entry.kem_identity_key,
            signed_prekey = entry.signed_prekey,
            signed_prekey_signature = entry.signed_prekey_signature,
            pq_kem_public_key = entry.pq_kem_public_key,
            address_scoped = true,
            owner_signature = java.util.Base64.getEncoder().encodeToString(armored.toByteArray(Charsets.UTF_8)),
        )
    }

    @Test
    fun `owner key served with a different identity than the pinned one is never pinned`() = runTest {
        val passphrase = "owner-binding-fixture"
        val real_owner = org.astermail.android.crypto.PgpKeyGenerator.generate("Peer", peer_alias, passphrase.toCharArray())
        val served_owner = org.astermail.android.crypto.PgpKeyGenerator.generate("Peer", peer_alias, passphrase.toCharArray())
        val other_source = new_source()
        pinned = "fp:" + checkNotNull(AddressIdentity.sign_entry(peer_source, emptyList(), peer_alias)).kem_identity_key
        coEvery { identity_pins.pin_owner_key_if_absent(any(), any()) } answers {
            if (owner_pin == null) owner_pin = secondArg()
            true
        }
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns peer_account()
        val owner_keys = mockk<AddressOwnerKeys>()
        var current_owner = served_owner
        coEvery { owner_keys.account_public_key(any(), any()) } answers { current_owner.armored_public_key }
        val directory = AddressIdentityDirectory(session_key_store, ratchet_api, identity_pins, owner_keys).also { it.now_ms = { clock } }

        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns
            owner_signed_entry(other_source, served_owner, passphrase)
        val substituted = directory.resolve_recipient_bundle("peer", peer_alias, conversation_id)
        assertNotEquals(DirectoryTrust.ENTRY, substituted?.trust)
        assertNull(substituted?.owner_pin)
        coVerify(exactly = 0) { identity_pins.pin_owner_key_if_absent(any(), any()) }
        assertNull(owner_pin)

        current_owner = real_owner
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns
            owner_signed_entry(peer_source, real_owner, passphrase)
        val genuine = checkNotNull(directory.resolve_recipient_bundle("peer", peer_alias, conversation_id))
        assertEquals(DirectoryTrust.ENTRY, genuine.trust)
        assertEquals(OwnerPinStatus.FIRST, genuine.owner_pin)
        assertTrue(directory.commit_owner_pin(peer_alias, genuine))
        assertEquals(PrekeyBindingVerifier.owner_fingerprint(real_owner.armored_public_key), owner_pin)
        coVerify(exactly = 0) { identity_pins.flag_owner_key_change(any(), any(), any()) }
    }

    @Test
    fun `resolving an owner bound entry does not store the owner pin by itself`() = runTest {
        val passphrase = "owner-binding-fixture"
        val owner = org.astermail.android.crypto.PgpKeyGenerator.generate("Peer", peer_alias, passphrase.toCharArray())
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns owner_signed_entry(peer_source, owner, passphrase)
        val owner_keys = mockk<AddressOwnerKeys>()
        coEvery { owner_keys.account_public_key(any(), any()) } returns owner.armored_public_key
        val directory = AddressIdentityDirectory(session_key_store, ratchet_api, identity_pins, owner_keys).also { it.now_ms = { clock } }
        val resolved = checkNotNull(directory.resolve_recipient_bundle("peer", peer_alias, conversation_id))
        assertEquals(OwnerPinStatus.FIRST, resolved.owner_pin)
        coVerify(exactly = 0) { identity_pins.pin_owner_key_if_absent(any(), any()) }
    }

    @Test
    fun `a peer pinned before owner pins gets one once an endorsed key change is accepted`() = runTest {
        val passphrase = "owner-binding-fixture"
        val owner = org.astermail.android.crypto.PgpKeyGenerator.generate("Peer", peer_alias, passphrase.toCharArray())
        val earlier = checkNotNull(AddressIdentity.derive_sender_identity(peer_previous_jwk, peer_alias))
        pinned = "fp:" + earlier.identity_public
        rooted = true
        coEvery { identity_pins.pin_owner_key_if_absent(any(), any()) } answers {
            if (owner_pin == null) owner_pin = secondArg()
            true
        }
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns
            owner_signed_entry(peer_source, owner, passphrase, listOf(peer_previous_jwk))
        val owner_keys = mockk<AddressOwnerKeys>()
        coEvery { owner_keys.account_public_key(any(), any()) } returns owner.armored_public_key
        val directory = AddressIdentityDirectory(session_key_store, ratchet_api, identity_pins, owner_keys).also { it.now_ms = { clock } }

        val resolved = checkNotNull(directory.resolve_recipient_bundle("peer", peer_alias, conversation_id))

        assertEquals(DirectoryTrust.ENDORSED, resolved.trust)
        assertEquals(OwnerPinStatus.FIRST, resolved.owner_pin)
        coVerify(exactly = 0) { identity_pins.pin_owner_key_if_absent(any(), any()) }
        assertTrue(directory.commit_owner_pin(peer_alias, resolved))
        assertEquals(PrekeyBindingVerifier.owner_fingerprint(owner.armored_public_key), owner_pin)
    }

    @Test
    fun `the untagged address accepts its scoped entry under a tagged conversation`() = runTest {
        val tagged = "Peer.Side+News@aster.cx"
        val tagged_conversation = X3dh.derive_conversation_id(primary, tagged)
        val passphrase = "owner-binding-fixture"
        val owner = org.astermail.android.crypto.PgpKeyGenerator.generate("Peer", peer_alias, passphrase.toCharArray())
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns owner_signed_entry(peer_source, owner, passphrase)
        val owner_keys = mockk<AddressOwnerKeys>()
        coEvery { owner_keys.account_public_key(any(), any()) } returns owner.armored_public_key
        val directory = AddressIdentityDirectory(session_key_store, ratchet_api, identity_pins, owner_keys).also { it.now_ms = { clock } }

        val resolved = directory.resolve_recipient_bundle(
            "peer",
            peer_alias,
            tagged_conversation,
        )

        assertEquals(DirectoryTrust.ENTRY, resolved?.trust)
        assertTrue(resolved!!.scoped)
        coVerify(exactly = 1) { ratchet_api.fetch_address_prekey_bundle("peer", peer_alias) }
        coVerify(exactly = 0) { ratchet_api.fetch_prekey_bundle(any(), any()) }
        verify { identity_pins.pinned_fingerprint(tagged_conversation) }
        verify { identity_pins.owner_key_pin(peer_alias) }
        verify(exactly = 0) { identity_pins.owner_key_pin(tagged.lowercase()) }
    }

    @Test
    fun `a raw tagged address falls back to the account bundle instead of the untagged scoped entry`() = runTest {
        val tagged = "peer.side+news@aster.cx"
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns peer_entry()
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns peer_account()

        val resolved = new_directory().resolve_recipient_bundle("peer", tagged, conversation_id)

        assertEquals(DirectoryTrust.ACCOUNT, resolved?.trust)
        assertFalse(resolved!!.scoped)
    }

    @Test
    fun `entry endorsed by the pinned earlier key is accepted as a rotation`() = runTest {
        val earlier = checkNotNull(AddressIdentity.derive_sender_identity(peer_previous_jwk, peer_alias))
        pinned = "fp:" + earlier.identity_public
        rooted = true
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns peer_entry(listOf(peer_previous_jwk))
        val resolved = new_directory().resolve_recipient_bundle("peer", peer_alias, conversation_id)
        assertEquals(DirectoryTrust.ENDORSED, resolved?.trust)
    }

    @Test
    fun `inbound rotation endorsed by a remembered earlier key is accepted`() = runTest {
        val earlier = checkNotNull(AddressIdentity.derive_sender_identity(peer_previous_jwk, peer_alias))
        val entry = peer_entry(listOf(peer_previous_jwk))
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns entry
        val endorsed = new_directory().is_sender_entry_endorsed(
            "peer",
            peer_alias,
            entry.kem_identity_key,
            listOf("fp:" + earlier.identity_public),
        )
        assertTrue(endorsed)
        coVerify(exactly = 0) { ratchet_api.fetch_prekey_bundle(any(), any()) }
    }

    @Test
    fun `inbound rotation without a known endorser is not accepted`() = runTest {
        val entry = peer_entry()
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns entry
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns peer_account()
        val endorsed = new_directory().is_sender_entry_endorsed(
            "peer",
            peer_alias,
            entry.kem_identity_key,
            listOf("fp:someone-else"),
        )
        assertFalse(endorsed)
    }

    @Test
    fun `inbound entry after two rotations is endorsed by the oldest pinned key`() = runTest {
        val newer_previous_jwk = to_private_jwk(RatchetCrypto.generate_p256_keypair())
        val earlier = checkNotNull(AddressIdentity.derive_sender_identity(peer_previous_jwk, peer_alias))
        val entry = peer_entry(listOf(newer_previous_jwk, peer_previous_jwk))
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns entry
        val endorsed = new_directory().is_sender_entry_endorsed(
            "peer",
            peer_alias,
            entry.kem_identity_key,
            listOf("fp:" + earlier.identity_public),
        )
        assertTrue(endorsed)
    }

    @Test
    fun `inbound self signed key served next to the known account bundle is not accepted`() = runTest {
        val entry = checkNotNull(AddressIdentity.sign_entry(new_source(), emptyList(), peer_alias))
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns PrekeyBundleResponse(
            user_id = "u_peer",
            kem_identity_key = entry.kem_identity_key,
            signed_prekey = entry.signed_prekey,
            signed_prekey_signature = entry.signed_prekey_signature,
            pq_kem_public_key = entry.pq_kem_public_key,
            address_scoped = true,
        )
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns peer_account()
        val endorsed = new_directory().is_sender_entry_endorsed(
            "peer",
            peer_alias,
            entry.kem_identity_key,
            listOf("fp:" + peer_source.identity_public),
        )
        assertFalse(endorsed)
        coVerify(exactly = 0) { ratchet_api.fetch_prekey_bundle(any(), any()) }
    }

    @Test
    fun `inbound key that differs from the published entry is not accepted`() = runTest {
        val earlier = checkNotNull(AddressIdentity.derive_sender_identity(peer_previous_jwk, peer_alias))
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns peer_entry(listOf(peer_previous_jwk))
        val endorsed = new_directory().is_sender_entry_endorsed(
            "peer",
            peer_alias,
            RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw),
            listOf("fp:" + earlier.identity_public),
        )
        assertFalse(endorsed)
    }

    @Test
    fun `unendorsed replacement of a rooted pin is rejected`() = runTest {
        pinned = "fp:someone-else"
        rooted = true
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns peer_entry()
        val resolved = new_directory().resolve_recipient_bundle("peer", peer_alias, conversation_id)
        assertEquals(DirectoryTrust.REPLACED, resolved?.trust)
        assertTrue(is_directory_trust_rejected(resolved!!.trust))
    }

    @Test
    fun `unrooted pin mismatch falls back to the account bundle`() = runTest {
        pinned = "fp:account-key"
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns peer_entry()
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns peer_account()
        val resolved = new_directory().resolve_recipient_bundle("peer", peer_alias, conversation_id)
        assertEquals(DirectoryTrust.ACCOUNT, resolved?.trust)
        assertFalse(resolved!!.scoped)
        assertEquals(peer_source.identity_public, resolved.bundle.kem_identity_key)
    }

    @Test
    fun `fallback refuses an account lookup that is still scoped`() = runTest {
        pinned = "fp:account-key"
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns peer_entry()
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns peer_account(scoped = true)
        assertNull(new_directory().resolve_recipient_bundle("peer", peer_alias, conversation_id))
    }

    @Test
    fun `badly signed entry is invalid once the address is rooted`() = runTest {
        rooted = true
        pinned = "fp:x"
        val forged = peer_entry().copy(signed_prekey = own_source.signed_prekey_public)
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns forged
        val resolved = new_directory().resolve_recipient_bundle("peer", peer_alias, conversation_id)
        assertEquals(DirectoryTrust.INVALID, resolved?.trust)
    }

    @Test
    fun `account bundle for a rooted address is a downgrade`() = runTest {
        rooted = true
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns peer_account()
        val resolved = new_directory().resolve_recipient_bundle("peer", peer_alias, conversation_id)
        assertEquals(DirectoryTrust.DOWNGRADED, resolved?.trust)
    }

    @Test
    fun `server without scoped lookups keeps account trust`() = runTest {
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns null
        coEvery { ratchet_api.fetch_prekey_bundle(any(), any()) } returns peer_account()
        val resolved = new_directory().resolve_recipient_bundle("peer", peer_alias, conversation_id)
        assertEquals(DirectoryTrust.ACCOUNT, resolved?.trust)
    }

    @Test
    fun `own derived identity is recognized for every address form`() = runTest {
        val directory = new_directory()
        val derived = checkNotNull(AddressIdentity.derive_sender_identity(own_source.identity_jwk, alias))
        assertTrue(directory.is_own_address_identity_key(listOf(alias), derived.identity_public))
        assertFalse(directory.is_own_address_identity_key(listOf(alias), peer_source.identity_public))
        val sets = directory.receiver_key_sets(alias)
        assertTrue(sets.any { it.identity_public == derived.identity_public })
    }

    private fun token_store_for(subject: String): TokenStore {
        val payload = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString("{\"sub\":\"$subject\"}".toByteArray(Charsets.UTF_8))
        val token = "header.$payload.signature"
        return mockk<TokenStore>(relaxed = true).also {
            every { it.refresh_token } returns token
            every { it.access_token } returns token
        }
    }

    @Test
    fun `address entries are not published when the session token belongs to another account`() = runTest {
        every { session_key_store.get_user_id() } returns "user-a"
        val directory = AddressIdentityDirectory(
            session_key_store,
            ratchet_api,
            identity_pins,
            token_store = token_store_for("user-b"),
        ).also { it.now_ms = { clock } }
        directory.publish_address_entries(listOf(alias))
        runCatching { directory.address_entry_state(alias) }
        coVerify(exactly = 0) { ratchet_api.upload_address_bundle(any()) }
    }

    @Test
    fun `address entries are published when the session token matches the vault owner`() = runTest {
        every { session_key_store.get_user_id() } returns "user-a"
        val directory = AddressIdentityDirectory(
            session_key_store,
            ratchet_api,
            identity_pins,
            token_store = token_store_for("USER-A"),
        ).also { it.now_ms = { clock } }
        directory.publish_address_entries(listOf(alias))
        coVerify(atLeast = 1) { ratchet_api.upload_address_bundle(any()) }
    }

    private fun saved_vault(source: AddressKeySource): Pair<String, String> {
        val envelope = org.astermail.android.crypto.CryptoNative.encrypt_vault_with_password(
            org.json.JSONObject()
                .put("ratchet_identity_key", source.identity_jwk)
                .put("ratchet_signed_prekey", source.signed_prekey_jwk)
                .put("ratchet_signed_prekey_public", source.signed_prekey_public)
                .toString()
                .toByteArray(Charsets.UTF_8),
            "saved-set-fixture".toByteArray(Charsets.UTF_8),
        )
        val encoder = java.util.Base64.getEncoder()
        return encoder.encodeToString(envelope.encrypted_vault) to encoder.encodeToString(envelope.vault_nonce)
    }

    private fun directory_with_saved(
        source: AddressKeySource,
        saver: RatchetBootstrapService? = null,
    ): AddressIdentityDirectory {
        every { session_key_store.get_passphrase() } answers { "saved-set-fixture".toByteArray(Charsets.UTF_8) }
        every { session_key_store.get_vault_kdf_iterations() } returns 310_000
        every { session_key_store.vault_generation_floor() } returns 0L
        every { session_key_store.get_encrypted_vault() } returns saved_vault(source)
        return AddressIdentityDirectory(
            session_key_store,
            ratchet_api,
            identity_pins,
            saved_keys = SavedKeySetCheck(session_key_store),
            key_saver = saver?.let { javax.inject.Provider { it } },
        ).also { it.now_ms = { clock } }
    }

    @Test
    fun `an address entry waits until the saved vault holds its keys`() = runTest {
        val with_older_prekey = own_source.copy(
            signed_prekey_jwk = peer_source.signed_prekey_jwk,
            signed_prekey_public = peer_source.signed_prekey_public,
        )
        for (saved in listOf(peer_source, with_older_prekey)) {
            val directory = directory_with_saved(saved)
            directory.publish_address_entries(listOf(alias))
            coVerify(exactly = 0) { ratchet_api.upload_address_bundle(any()) }
        }

        val directory = directory_with_saved(peer_source)
        directory.publish_address_entries(listOf(alias))
        every { session_key_store.get_encrypted_vault() } returns saved_vault(own_source)
        directory.publish_address_entries(listOf(alias))
        coVerify(atLeast = 1) { ratchet_api.upload_address_bundle(any()) }
    }

    @Test
    fun `mail from an address still goes out while a newer signed prekey is unsaved`() = runTest {
        val older = own_source.copy(
            signed_prekey_jwk = peer_source.signed_prekey_jwk,
            signed_prekey_public = peer_source.signed_prekey_public,
        )
        val entry = checkNotNull(AddressIdentity.sign_entry(older, emptyList(), alias))
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns PrekeyBundleResponse(
            user_id = "u_owner",
            kem_identity_key = entry.kem_identity_key,
            signed_prekey = entry.signed_prekey,
            signed_prekey_signature = entry.signed_prekey_signature,
            address_scoped = true,
        )

        val sender = directory_with_saved(older).resolve_sender_identity(alias)

        assertEquals(entry.kem_identity_key, sender?.identity_public)
        coVerify(exactly = 0) { ratchet_api.upload_address_bundle(any()) }
    }

    @Test
    fun `mail from an address is retried later while another saved identity is published`() = runTest {
        val entry = checkNotNull(AddressIdentity.sign_entry(peer_source, emptyList(), alias))
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns PrekeyBundleResponse(
            user_id = "u_owner",
            kem_identity_key = entry.kem_identity_key,
            signed_prekey = entry.signed_prekey,
            signed_prekey_signature = entry.signed_prekey_signature,
            address_scoped = true,
        )

        val failure = runCatching { directory_with_saved(peer_source).resolve_sender_identity(alias) }.exceptionOrNull()

        assertTrue(failure is SenderKeysUnsavedException)
        coVerify(exactly = 0) { ratchet_api.upload_address_bundle(any()) }
    }

    private fun publish_other_identity() {
        val entry = checkNotNull(AddressIdentity.sign_entry(peer_source, emptyList(), alias))
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns PrekeyBundleResponse(
            user_id = "u_owner",
            kem_identity_key = entry.kem_identity_key,
            signed_prekey = entry.signed_prekey,
            signed_prekey_signature = entry.signed_prekey_signature,
            address_scoped = true,
        )
    }

    private fun own_alias_identity(): String? =
        AddressIdentity.derive_sender_identity(own_source.identity_jwk, alias)?.identity_public

    @Test
    fun `mail from an address goes out when the vault has no room for its keys`() = runTest {
        publish_other_identity()
        val saver = mockk<RatchetBootstrapService>()
        coEvery { saver.save_current_key_set() } returns KeySetSave.REFUSED
        val directory = directory_with_saved(peer_source, saver)

        assertEquals(own_alias_identity(), directory.resolve_sender_identity(alias)?.identity_public)
        assertNotNull(directory.resolve_sender_identity("second@aster.cx"))

        coVerify(exactly = 1) { saver.save_current_key_set() }
        coVerify(atLeast = 1) { ratchet_api.upload_address_bundle(any()) }
    }

    @Test
    fun `mail from an address goes out after one successful save`() = runTest {
        publish_other_identity()
        val saver = mockk<RatchetBootstrapService>()
        var saves = 0
        coEvery { saver.save_current_key_set() } answers {
            saves += 1
            if (saves == 1) {
                KeySetSave.UNREACHABLE
            } else {
                every { session_key_store.get_encrypted_vault() } returns saved_vault(own_source)
                KeySetSave.SAVED
            }
        }

        val sender = directory_with_saved(peer_source, saver).resolve_sender_identity(alias)

        assertEquals(own_alias_identity(), sender?.identity_public)
        assertEquals(2, saves)
        coVerify(atLeast = 1) { ratchet_api.upload_address_bundle(any()) }
    }

    @Test
    fun `mail from an address waits under thirty seconds while saves fail online`() = runTest {
        for (result in listOf(KeySetSave.FAILED, KeySetSave.UNREACHABLE)) {
            publish_other_identity()
            val saver = mockk<RatchetBootstrapService>()
            coEvery { saver.save_current_key_set() } returns result
            val directory = directory_with_saved(peer_source, saver)
            val started = testScheduler.currentTime

            assertEquals(own_alias_identity(), directory.resolve_sender_identity(alias)?.identity_public)
            assertNotNull(directory.resolve_sender_identity("second@aster.cx"))

            assertTrue(testScheduler.currentTime - started < 30_000L)
            coVerify(exactly = 3) { saver.save_current_key_set() }
        }
    }

    @Test
    fun `a save that never answers holds mail from an address under thirty seconds`() = runTest {
        publish_other_identity()
        val saver = mockk<RatchetBootstrapService>()
        coEvery { saver.save_current_key_set() } coAnswers { kotlinx.coroutines.awaitCancellation() }

        val directory = directory_with_saved(peer_source, saver)
        assertEquals(own_alias_identity(), directory.resolve_sender_identity(alias)?.identity_public)
        assertNotNull(directory.resolve_sender_identity("second@aster.cx"))

        assertTrue(testScheduler.currentTime < 30_000L)
    }

    @Test
    fun `the check before sending lists recipients without waiting for a save`() = kotlinx.coroutines.runBlocking {
        publish_other_identity()
        val saver = mockk<RatchetBootstrapService>()
        coEvery { saver.save_current_key_set() } coAnswers { kotlinx.coroutines.awaitCancellation() }
        val directory = io.mockk.spyk(directory_with_saved(peer_source, saver))
        coEvery { directory.resolve_recipient_bundle(any(), any(), any(), any(), any(), any()) } returns null
        val state_store = mockk<RatchetStateStore>(relaxed = true)
        coEvery { state_store.load(any()) } returns RatchetState(
            conversation_id = conversation_id,
            dh_keypair = RatchetDhKeyPair("dh-public", "dh-secret"),
            root_key = "root",
            bootstrap = BootstrapData(
                ephemeral_key = "ephemeral",
                sender_identity_key = "earlier-identity",
                recipient_identity_key = "peer-identity",
            ),
        )
        val encryptor = RatchetEncryptor(
            state_store,
            session_key_store,
            ratchet_api,
            mockk<RatchetStateSyncer>(relaxed = true),
            ConversationLocks(),
            mockk<org.astermail.android.api.keys.KeysApi>(relaxed = true),
            identity_pins,
            directory,
            mockk<RatchetSenderKeyHeal>(relaxed = true),
        )

        val coverage = kotlinx.coroutines.withTimeoutOrNull(5_000L) {
            encryptor.check_post_quantum_coverage(alias, listOf(peer_alias))
        }

        assertEquals(listOf(peer_alias), coverage?.missing)
        coVerify(exactly = 0) { saver.save_current_key_set() }
        coVerify(exactly = 0) { ratchet_api.upload_address_bundle(any()) }
    }

    @Test
    fun `mail from an address is retried after an offline attempt`() = runTest {
        publish_other_identity()
        val saver = mockk<RatchetBootstrapService>()
        coEvery { saver.save_current_key_set() } returns KeySetSave.UNREACHABLE
        coEvery { ratchet_api.upload_address_bundle(any()) } returns AddressBundleUpload.Failed
        val directory = directory_with_saved(peer_source, saver)

        val failure = runCatching { directory.resolve_sender_identity(alias) }.exceptionOrNull()
        assertTrue(failure is SenderKeysUnsavedException)
        assertFalse(is_permanent_send_failure_cause(failure))

        clock += 60_000L
        coEvery { ratchet_api.upload_address_bundle(any()) } returns AddressBundleUpload.Accepted(active = true)
        coEvery { saver.save_current_key_set() } answers {
            every { session_key_store.get_encrypted_vault() } returns saved_vault(own_source)
            KeySetSave.SAVED
        }
        assertEquals(own_alias_identity(), directory.resolve_sender_identity(alias)?.identity_public)
        coVerify(exactly = 4) { saver.save_current_key_set() }
    }

    @Test
    fun `a sender address with no lookup username fails before any request`() = runTest {
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns own_account()
        val directory = new_directory()

        val failure = runCatching { call_private_suspend(directory, "confirm_sender_identity", "+tag@aster.cx") }
            .exceptionOrNull()

        assertTrue(failure is SenderIdentityLookupException)
        coVerify(exactly = 0) { ratchet_api.fetch_address_prekey_bundle(any(), any()) }
        val control = call_private_suspend(directory, "confirm_sender_identity", alias) as DerivedAddressKey?
        assertEquals(own_source.identity_public, control?.identity_public)
    }
    @Test
    fun `an unreadable owner pin makes the lookup unavailable instead of leaving the entry unchecked`() = runTest {
        val passphrase = "owner-binding-fixture"
        val owner = org.astermail.android.crypto.PgpKeyGenerator.generate("Peer", peer_alias, passphrase.toCharArray())
        val entry = owner_signed_entry(peer_source, owner, passphrase)
        pinned = "fp:" + entry.kem_identity_key
        coEvery { ratchet_api.fetch_address_prekey_bundle(any(), any()) } returns entry
        every { identity_pins.owner_key_pin(any()) } throws IllegalStateException("saved contact key unavailable")
        val owner_keys = mockk<AddressOwnerKeys>()
        coEvery { owner_keys.account_public_key(any(), any()) } returns owner.armored_public_key
        val directory = AddressIdentityDirectory(session_key_store, ratchet_api, identity_pins, owner_keys).also { it.now_ms = { clock } }

        val thrown = runCatching { directory.resolve_recipient_bundle("peer", peer_alias, conversation_id) }.exceptionOrNull()

        assertTrue(thrown is RecipientLookupUnavailableException)
    }
}
