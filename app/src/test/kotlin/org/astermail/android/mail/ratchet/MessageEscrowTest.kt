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
import io.mockk.slot
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import org.astermail.android.api.ratchet.EscrowUpload
import org.astermail.android.api.ratchet.PlaintextEscrowEntry
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.crypto.StorageWriteKey
import org.astermail.android.crypto.storage_rotation.ApiReply
import org.astermail.android.crypto.storage_rotation.MemoryProgressStore
import org.astermail.android.crypto.storage_rotation.ResealApi
import org.astermail.android.crypto.storage_rotation.VaultKeyView
import org.astermail.android.crypto.storage_rotation.escrow_step
import org.astermail.android.crypto.storage_rotation.json_object
import org.astermail.android.crypto.storage_rotation.run_public_constant_verify
import org.astermail.android.crypto.storage_rotation.str
import org.astermail.android.storage.SecurePrefs
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.fake_prefs
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MessageEscrowTest {

    private val base_key_b64 = "AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyA="
    private val escrow_key_b64 = "3Ola430IlLF43/ftx0FE6MT4ZsUe/m+X4ISq/It5sQQ="
    private val dedupe_key = "73e9433f-67d5-4b28-9b2f-51bc53819c5d:BAbCdEf0123456789xyz=:7"
    private val plaintext = "Hello from the escrow vector. Ünïcödé ✓"
    private val nonce_b64 = "oKGio6Slpqeoqaqr"
    private val ciphertext_b64 =
        "y8cIU6Ssg4bk6eKQohqECUVi3WGoxw1aVg90oJANtQtVDCIb47SoqbnYgDjlvPXMubLJmBc6RYV2jDDKDg=="

    @Before
    fun setup() {
        mockkStatic(Base64::class)
        every { Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg<ByteArray>())
        }
        every { Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getDecoder().decode(firstArg<String>())
        }
    }

    @After
    fun teardown() {
        org.astermail.android.api.keys.BoundWriteSwitches.clear()
        unmockkStatic(Base64::class)
    }

    private fun b64(value: String): ByteArray = java.util.Base64.getDecoder().decode(value)

    @Test
    fun `the escrow key matches the interop vector`() {
        assertArrayEquals(b64(escrow_key_b64), MessageEscrow.derive_escrow_key(b64(base_key_b64)))
    }

    @Test
    fun `the vector ciphertext opens to the vector plaintext`() {
        val opened = MessageEscrow.open(b64(ciphertext_b64), b64(escrow_key_b64), b64(nonce_b64), dedupe_key)
        assertEquals(plaintext, opened)
    }

    @Test
    fun `sealing with the vector nonce reproduces the vector ciphertext`() {
        val sealed = MessageEscrow.seal(
            plaintext.toByteArray(Charsets.UTF_8),
            b64(escrow_key_b64),
            b64(nonce_b64),
            dedupe_key,
        )
        assertEquals(ciphertext_b64, java.util.Base64.getEncoder().encodeToString(sealed))
    }

    @Test
    fun `a different dedupe key fails to open`() {
        val opened = MessageEscrow.open(
            b64(ciphertext_b64),
            b64(escrow_key_b64),
            b64(nonce_b64),
            "73e9433f-67d5-4b28-9b2f-51bc53819c5d:BAbCdEf0123456789xyz=:8",
        )
        assertNull(opened)
    }

    @Test
    fun `the dedupe key joins the message id and the header`() {
        val header = MessageHeader(dh_public = "BAbCdEf0123456789xyz=", previous_chain_length = 0, message_number = 7)
        assertEquals(dedupe_key, MessageEscrow.dedupe_key("73e9433f-67d5-4b28-9b2f-51bc53819c5d", header))
    }

    @Test
    fun `fetch opens the vector with any master key candidate`() = runTest {
        val state_store = mock_read_store()
        every { state_store.note_master_key_use(any()) } returns Unit
        every { state_store.master_key_candidates() } answers {
            listOf(ByteArray(32) { 9 }, b64(base_key_b64))
        }
        val api = mockk<RatchetApi>()
        coEvery { api.fetch_plaintext_escrow(dedupe_key) } returns PlaintextEscrowEntry(
            message_id = dedupe_key,
            encrypted_plaintext = ciphertext_b64,
            plaintext_nonce = nonce_b64,
        )

        assertEquals(plaintext, MessageEscrow(state_store, api).fetch(dedupe_key))
    }

    private fun constant_store(): RatchetStateStore {
        val constant = StorageWriteKey.public_mail_kek_raws().first()
        val state_store = mock_read_store()
        every { state_store.note_master_key_use(any()) } returns Unit
        every { state_store.master_key_candidates() } answers { listOf(constant.copyOf(), b64(base_key_b64)) }
        every { state_store.write_master_key() } answers { b64(base_key_b64) }
        return state_store
    }

    @Test
    fun `fetch refuses a row sealed under a public mail constant`() = runTest {
        val constant = StorageWriteKey.public_mail_kek_raws().first()
        val nonce = ByteArray(12) { 3 }
        val sealed = org.astermail.android.crypto.ratchet.RatchetCrypto.aes_gcm_encrypt(
            "planted".toByteArray(Charsets.UTF_8),
            MessageEscrow.derive_escrow_key(constant),
            nonce,
            MessageEscrow.aad_for(dedupe_key),
        )
        val api = mockk<RatchetApi>()
        coEvery { api.fetch_plaintext_escrow(dedupe_key) } returns PlaintextEscrowEntry(
            message_id = dedupe_key,
            encrypted_plaintext = java.util.Base64.getEncoder().encodeToString(sealed),
            plaintext_nonce = java.util.Base64.getEncoder().encodeToString(nonce),
        )

        assertNull(MessageEscrow(constant_store(), api).fetch(dedupe_key))
    }

    @Test
    fun `fetch_bound refuses a bound row sealed under a public mail constant`() = runTest {
        val constant = StorageWriteKey.public_mail_kek_raws().first()
        val nonce = ByteArray(12) { 4 }
        val sealed = org.astermail.android.crypto.ratchet.RatchetCrypto.aes_gcm_encrypt(
            MessageEscrow.encode_bound_payload("peer@astermail.org", "conv_1", "planted", false),
            MessageEscrow.derive_escrow_key(constant),
            nonce,
            MessageEscrow.bound_aad_for(dedupe_key),
        )
        val api = mockk<RatchetApi>()
        coEvery { api.fetch_plaintext_escrow(MessageEscrow.bound_key(dedupe_key)) } returns PlaintextEscrowEntry(
            message_id = MessageEscrow.bound_key(dedupe_key),
            encrypted_plaintext = java.util.Base64.getEncoder().encodeToString(sealed),
            plaintext_nonce = java.util.Base64.getEncoder().encodeToString(nonce),
        )
        coEvery { api.fetch_plaintext_escrow(dedupe_key) } returns null

        assertNull(MessageEscrow(constant_store(), api).fetch_bound(dedupe_key, "peer@astermail.org", "conv_1"))
    }

    @Test
    fun `fetch returns null when the server has no entry`() = runTest {
        val state_store = mock_read_store()
        every { state_store.note_master_key_use(any()) } returns Unit
        every { state_store.master_key_candidates() } answers { listOf(b64(base_key_b64)) }
        every { state_store.write_master_key() } answers { b64(base_key_b64) }
        val api = mockk<RatchetApi>()
        coEvery { api.fetch_plaintext_escrow(any()) } returns null

        assertNull(MessageEscrow(state_store, api).fetch(dedupe_key))
    }

    @Test
    fun `upload skips plaintext above the size limit`() = runTest {
        val state_store = mockk<RatchetStateStore>()
        every { state_store.note_master_key_use(any()) } returns Unit
        every { state_store.master_key_candidates() } answers { listOf(b64(base_key_b64)) }
        every { state_store.write_master_key() } answers { b64(base_key_b64) }
        val api = mockk<RatchetApi>()
        coEvery { api.upload_plaintext_escrow_durable(any()) } returns EscrowUpload.Stored(true)

        val oversized = "a".repeat(MessageEscrow.max_plaintext_bytes + 1)
        val escrow = MessageEscrow(state_store, api)
        assertFalse(escrow.upload_bound(dedupe_key, oversized, "peer@astermail.org", "conv_1", false))
        coVerify(exactly = 0) { api.upload_plaintext_escrow_durable(any()) }
    }

    @Test
    fun `a confirmed bound header has no unconfirmed field and round trips`() {
        val bytes = MessageEscrow.encode_bound_payload("Peer@Astermail.org", "conv_1", "body\nline two", false)
        assertEquals("{\"s\":\"peer@astermail.org\",\"c\":\"conv_1\"}\nbody\nline two", String(bytes, Charsets.UTF_8))
        val decoded = MessageEscrow.decode_bound_payload(bytes)
        assertEquals(BoundEscrowPayload("peer@astermail.org", "conv_1", "body\nline two", false), decoded)
    }

    @Test
    fun `an unconfirmed bound header carries u and round trips`() {
        val bytes = MessageEscrow.encode_bound_payload("peer@astermail.org", "conv_1", "body", true)
        assertEquals("{\"s\":\"peer@astermail.org\",\"c\":\"conv_1\",\"u\":1}\nbody", String(bytes, Charsets.UTF_8))
        val decoded = MessageEscrow.decode_bound_payload(bytes)
        assertEquals(BoundEscrowPayload("peer@astermail.org", "conv_1", "body", true), decoded)
    }

    @Test
    fun `only a numeric u of one marks the sender unconfirmed`() {
        fun decode(header: String) =
            MessageEscrow.decode_bound_payload("$header\nbody".toByteArray(Charsets.UTF_8))
        assertEquals(false, decode("{\"s\":\"a\",\"c\":\"b\",\"u\":\"1\"}")?.unconfirmed_sender)
        assertEquals(false, decode("{\"s\":\"a\",\"c\":\"b\",\"u\":0}")?.unconfirmed_sender)
        assertEquals(true, decode("{\"s\":\"a\",\"c\":\"b\",\"u\":1}")?.unconfirmed_sender)
        assertEquals(false, decode("{\"s\":\"a\",\"c\":\"b\"}")?.unconfirmed_sender)
        assertEquals(false, decode("{\"s\":\"a\",\"c\":\"b\",\"k\":1}")?.unconfirmed_sender)
        assertEquals(true, decode("{\"s\":\"a\",\"c\":\"b\",\"k\":1,\"u\":1}")?.unconfirmed_sender)
        assertNull(decode("{\"s\":\"a\"}"))
        assertNull(MessageEscrow.decode_bound_payload("no header".toByteArray(Charsets.UTF_8)))
    }

    private fun mock_read_store(): RatchetStateStore {
        val store = mockk<RatchetStateStore>()
        val history = mockk<RatchetStateStore.CopyHistory>()
        every { store.copy_history(any()) } returns history
        coEvery { history.remember() } returns true
        coEvery { history.allows_older() } returns true
        every { store.write_master_key() } answers { b64(base_key_b64) }
        every { store.identity_jwk_candidates() } returns emptyList()
        return store
    }

    private suspend fun with_history(
        prefs: fake_prefs = fake_prefs(),
        run: suspend (SessionKeyStore, RatchetApi, () -> MessageEscrow) -> Unit,
    ) {
        io.mockk.mockkObject(SecurePrefs)
        try {
            every { SecurePrefs.open(any(), RatchetStateStore.prefs_name) } returns prefs
            val keys = SessionKeyStore(null)
            keys.put_user_id("owner-a")
            keys.put_data_kek(b64(base_key_b64))
            val api = mockk<RatchetApi>()
            coEvery { api.fetch_plaintext_escrow(dedupe_key) } returns PlaintextEscrowEntry(
                message_id = dedupe_key,
                encrypted_plaintext = ciphertext_b64,
                plaintext_nonce = nonce_b64,
            )
            run(keys, api) { MessageEscrow(RatchetStateStore(mockk(relaxed = true), keys), api) }
        } finally {
            io.mockk.unmockkObject(SecurePrefs)
        }
    }

    @Test
    fun a_verified_copy_stays_required_for_only_that_account_and_message() = runTest {
        val prefs = fake_prefs()
        with_history(prefs) { keys, api, reader ->
            val bound = MessageEscrow.bound_key(dedupe_key)
            val sender = "peer@astermail.org"
            coEvery { api.fetch_plaintext_escrow(bound) } returns bound_entry(sender, "conv_1", "bound", false)
            assertEquals("bound", reader().fetch_bound(dedupe_key, sender, "conv_1")?.plaintext)
            coEvery { api.fetch_plaintext_escrow(bound) } returns null
            assertNull(reader().fetch_bound(dedupe_key, sender, "conv_1"))
            assertNull(reader().fetch(dedupe_key))
            coVerify(exactly = 0) { api.fetch_plaintext_escrow(dedupe_key) }
            assertTrue(prefs.values.keys.none { it.contains(dedupe_key) })
            keys.put_user_id("owner-b")
            assertEquals(plaintext, reader().fetch_bound(dedupe_key, sender, "conv_1")?.plaintext)
            keys.put_user_id("owner-a")
            assertNull(reader().fetch_bound(dedupe_key, sender, "conv_1"))
            RatchetStateStore.clear_account(prefs, "owner-a")
            assertEquals(plaintext, reader().fetch_bound(dedupe_key, sender, "conv_1")?.plaintext)
        }
    }

    @Test
    fun a_mismatched_binding_does_not_retire_an_older_copy() = runTest {
        with_history { _, api, reader ->
            val bound = MessageEscrow.bound_key(dedupe_key)
            val sender = "peer@astermail.org"
            coEvery { api.fetch_plaintext_escrow(bound) } returns bound_entry(sender, "conv_2", "new", false)
            assertNull(reader().fetch_bound(dedupe_key, sender, "conv_1"))
            coEvery { api.fetch_plaintext_escrow(bound) } returns null
            assertEquals(plaintext, reader().fetch_bound(dedupe_key, sender, "conv_1")?.plaintext)
        }
    }

    @Test
    fun an_account_change_during_a_copy_read_cancels_the_result() = runTest {
        with_history { keys, api, reader ->
            val sender = "peer@astermail.org"
            coEvery { api.fetch_plaintext_escrow(MessageEscrow.bound_key(dedupe_key)) } coAnswers {
                keys.put_user_id("owner-b")
                keys.put_user_id("owner-a")
                bound_entry(sender, "conv_1", "new", false)
            }
            assertNull(reader().fetch_bound(dedupe_key, sender, "conv_1"))
        }
    }

    @Test
    fun unreadable_history_cannot_authorize_an_older_copy() = runTest {
        with_history(fake_prefs(read_error = true)) { _, api, reader ->
            coEvery { api.fetch_plaintext_escrow(MessageEscrow.bound_key(dedupe_key)) } returns null
            assertNull(reader().fetch_bound(dedupe_key, "peer@astermail.org", "conv_1"))
            coVerify(exactly = 0) { api.fetch_plaintext_escrow(dedupe_key) }
        }
    }

    @Test
    fun a_failed_history_write_does_not_release_either_copy() = runTest {
        with_history(fake_prefs(commit_result = false)) { _, api, reader ->
            val service = reader()
            val sender = "peer@astermail.org"
            val bound = MessageEscrow.bound_key(dedupe_key)
            coEvery { api.fetch_plaintext_escrow(bound) } returns bound_entry(sender, "conv_1", "latest", false)
            assertNull(service.fetch_bound(dedupe_key, sender, "conv_1"))
            coEvery { api.fetch_plaintext_escrow(bound) } returns null
            assertNull(service.fetch_bound(dedupe_key, sender, "conv_1"))
            coVerify(exactly = 0) { api.fetch_plaintext_escrow(dedupe_key) }
        }
    }

    @Test
    fun an_older_request_in_flight_cannot_replace_a_newly_verified_copy() = runTest {
        with_history { _, api, reader ->
            val service = reader()
            val sender = "peer@astermail.org"
            val bound = MessageEscrow.bound_key(dedupe_key)
            coEvery { api.fetch_plaintext_escrow(bound) } returns bound_entry(sender, "conv_1", "new", false)
            var verified: String? = null
            coEvery { api.fetch_plaintext_escrow(dedupe_key) } coAnswers {
                verified = service.fetch_bound(dedupe_key, sender, "conv_1")?.plaintext
                PlaintextEscrowEntry(
                    message_id = dedupe_key,
                    encrypted_plaintext = ciphertext_b64,
                    plaintext_nonce = nonce_b64,
                )
            }
            assertNull(service.fetch(dedupe_key))
            assertEquals("new", verified)
            coVerify(exactly = 1) { api.fetch_plaintext_escrow(bound) }
        }
    }

    @Test
    fun a_bound_copy_under_an_earlier_key_opens_as_unverified() = runTest {
        val earlier = ByteArray(32) { (it + 40).toByte() }
        with_history { keys, api, reader ->
            keys.put_legacy_keks(listOf(java.util.Base64.getEncoder().encodeToString(earlier)))
            val bound = MessageEscrow.bound_key(dedupe_key)
            val sender = "peer@astermail.org"
            coEvery { api.fetch_plaintext_escrow(bound) } returns
                bound_entry(sender, "conv_1", "earlier", false, account_bound = true, base_key = earlier)

            assertEquals(
                EscrowedPlaintext("earlier", verified = false, unconfirmed_sender = true),
                reader().fetch_bound(dedupe_key, sender, "conv_1"),
            )
            assertNull(reader().fetch_bound(dedupe_key, sender, "conv_2"))
            coEvery { api.fetch_plaintext_escrow(bound) } returns null
            assertEquals(plaintext, reader().fetch_bound(dedupe_key, sender, "conv_1")?.plaintext)
        }
    }

    @Test
    fun a_bound_copy_still_opens_after_the_storage_key_changes() = runTest {
        with_history { keys, api, reader ->
            val sender = "peer@astermail.org"
            coEvery { api.fetch_plaintext_escrow(MessageEscrow.bound_key(dedupe_key)) } returns
                bound_entry(sender, "conv_1", "kept", false)
            assertEquals(true, reader().fetch_bound(dedupe_key, sender, "conv_1")?.verified)

            keys.put_data_kek(ByteArray(32) { (it + 90).toByte() })
            keys.put_legacy_keks(listOf(base_key_b64))

            val read = reader().fetch_bound(dedupe_key, sender, "conv_1")
            assertEquals("kept", read?.plaintext)
            assertEquals(false, read?.verified)
        }
    }

    private class CopyRowApi(var row: JsonObject) : ResealApi {
        override suspend fun get(path: String): ApiReply =
            ApiReply(200, json_object("entries" to JsonArray(listOf(row)), "next_cursor" to JsonNull))

        override suspend fun post(path: String, body: JsonElement): ApiReply {
            row = body as JsonObject
            return ApiReply(200, json_object("ok" to true))
        }

        override suspend fun put(path: String, body: JsonElement): ApiReply = ApiReply(404)
    }

    @Test
    fun a_bound_copy_under_a_probe_key_is_not_read_after_a_reseal_pass() = runTest {
        val materials = listOf(" Undefined ")
        for (probe in StorageWriteKey.placeholder_probe_keys(materials)) {
            with_history { _, api, reader ->
                val sender = "peer@astermail.org"
                val bound = MessageEscrow.bound_key(dedupe_key)
                val entry = bound_entry(sender, "conv_1", "other", false, base_key = probe)
                val server = CopyRowApi(
                    json_object(
                        "message_id" to bound,
                        "encrypted_plaintext" to entry.encrypted_plaintext,
                        "plaintext_nonce" to entry.plaintext_nonce,
                    ),
                )
                run_public_constant_verify(
                    view = VaultKeyView(base_key_b64, true, null, emptyList(), emptyList()),
                    api = server,
                    store = MemoryProgressStore(),
                    use_pending = { false },
                    use_seq = { 0L },
                    clear_use = {},
                    retire = { true },
                    sleep = {},
                    identity_materials = { materials },
                    steps = listOf(escrow_step),
                    owner_id = "owner-a",
                )
                coEvery { api.fetch_plaintext_escrow(any()) } returns null
                coEvery { api.fetch_plaintext_escrow(bound) } returns PlaintextEscrowEntry(
                    message_id = bound,
                    encrypted_plaintext = server.row.str("encrypted_plaintext")!!,
                    plaintext_nonce = server.row.str("plaintext_nonce")!!,
                )

                assertNull(reader().fetch_bound(dedupe_key, sender, "conv_1"))
            }
        }
    }

    private fun bound_entry(
        sender: String,
        conversation_id: String,
        body: String,
        unconfirmed_sender: Boolean,
        flagged: Boolean = false,
        account_bound: Boolean = false,
        base_key: ByteArray = b64(base_key_b64),
    ): PlaintextEscrowEntry {
        val nonce = ByteArray(12) { 7 }
        val sealed = org.astermail.android.crypto.ratchet.RatchetCrypto.aes_gcm_encrypt(
            MessageEscrow.encode_bound_payload(sender, conversation_id, body, unconfirmed_sender, flagged, account_bound),
            MessageEscrow.derive_escrow_key(base_key),
            nonce,
            MessageEscrow.bound_aad_for(dedupe_key),
        )
        return PlaintextEscrowEntry(
            message_id = MessageEscrow.bound_key(dedupe_key),
            encrypted_plaintext = java.util.Base64.getEncoder().encodeToString(sealed),
            plaintext_nonce = java.util.Base64.getEncoder().encodeToString(nonce),
        )
    }

    @Test
    fun `fetch_bound returns the copy flag when the binding matches`() = runTest {
        val state_store = mock_read_store()
        every { state_store.note_master_key_use(any()) } returns Unit
        every { state_store.master_key_candidates() } answers { listOf(b64(base_key_b64)) }
        every { state_store.write_master_key() } answers { b64(base_key_b64) }
        val api = mockk<RatchetApi>()
        coEvery { api.fetch_plaintext_escrow(MessageEscrow.bound_key(dedupe_key)) } returns
            bound_entry("peer@astermail.org", "conv_1", "bound body", true)

        val fetched = MessageEscrow(state_store, api).fetch_bound(dedupe_key, "Peer@astermail.org", "conv_1")

        assertEquals(EscrowedPlaintext("bound body", verified = true, unconfirmed_sender = true), fetched)
    }

    @Test
    fun `fetch_bound returns the account-bound mark as unconfirmed`() = runTest {
        val state_store = mock_read_store()
        every { state_store.note_master_key_use(any()) } returns Unit
        every { state_store.master_key_candidates() } answers { listOf(b64(base_key_b64)) }
        every { state_store.write_master_key() } answers { b64(base_key_b64) }
        val api = mockk<RatchetApi>()
        coEvery { api.fetch_plaintext_escrow(MessageEscrow.bound_key(dedupe_key)) } returns
            bound_entry("peer@astermail.org", "conv_1", "bound body", false, flagged = true)

        val fetched = MessageEscrow(state_store, api).fetch_bound(dedupe_key, "peer@astermail.org", "conv_1")

        assertEquals(
            EscrowedPlaintext("bound body", verified = true, unconfirmed_sender = true, flagged = true),
            fetched,
        )
    }

    @Test
    fun `a marked bound copy also carries the unconfirmed flag for older readers`() {
        val bytes = MessageEscrow.encode_bound_payload("peer@astermail.org", "conv_1", "body", false, flagged = true)
        val header = String(bytes, Charsets.UTF_8).substringBefore('\n')

        assertTrue(header.contains("\"u\":1"))
        assertTrue(header.contains("\"m\":1"))
        assertEquals(
            BoundEscrowPayload("peer@astermail.org", "conv_1", "body", unconfirmed_sender = true, flagged = true),
            MessageEscrow.decode_bound_payload(bytes),
        )
    }

    @Test
    fun `a bound copy without the mark reads as unmarked`() {
        val bytes = MessageEscrow.encode_bound_payload("peer@astermail.org", "conv_1", "body", true)

        assertFalse(String(bytes, Charsets.UTF_8).substringBefore('\n').contains("\"m\""))
        assertEquals(false, MessageEscrow.decode_bound_payload(bytes)?.flagged)
    }

    @Test
    fun `fetch_bound rejects a copy bound to another conversation`() = runTest {
        val state_store = mock_read_store()
        every { state_store.note_master_key_use(any()) } returns Unit
        every { state_store.master_key_candidates() } answers { listOf(b64(base_key_b64)) }
        every { state_store.write_master_key() } answers { b64(base_key_b64) }
        val api = mockk<RatchetApi>()
        coEvery { api.fetch_plaintext_escrow(MessageEscrow.bound_key(dedupe_key)) } returns
            bound_entry("peer@astermail.org", "conv_other", "bound body", false)

        assertNull(MessageEscrow(state_store, api).fetch_bound(dedupe_key, "peer@astermail.org", "conv_1"))
    }

    @Test
    fun `fetch_bound falls back to the legacy row as unconfirmed`() = runTest {
        val state_store = mock_read_store()
        every { state_store.note_master_key_use(any()) } returns Unit
        every { state_store.master_key_candidates() } answers { listOf(b64(base_key_b64)) }
        every { state_store.write_master_key() } answers { b64(base_key_b64) }
        val api = mockk<RatchetApi>()
        coEvery { api.fetch_plaintext_escrow(MessageEscrow.bound_key(dedupe_key)) } returns null
        coEvery { api.fetch_plaintext_escrow(dedupe_key) } returns PlaintextEscrowEntry(
            message_id = dedupe_key,
            encrypted_plaintext = ciphertext_b64,
            plaintext_nonce = nonce_b64,
        )

        val fetched = MessageEscrow(state_store, api).fetch_bound(dedupe_key, "peer@astermail.org", "conv_1")

        assertEquals(EscrowedPlaintext(plaintext, verified = false, unconfirmed_sender = true), fetched)
    }

    @Test
    fun `upload_bound keeps writing the unbound row until the server retires it`() = runTest {
        org.astermail.android.api.keys.BoundWriteSwitches.record("{\"bound_escrow_writes\":false}")
        val state_store = mockk<RatchetStateStore>()
        every { state_store.note_master_key_use(any()) } returns Unit
        every { state_store.master_key_candidates() } answers { listOf(b64(base_key_b64)) }
        every { state_store.write_master_key() } answers { b64(base_key_b64) }
        val api = mockk<RatchetApi>()
        val uploaded = mutableListOf<PlaintextEscrowEntry>()
        coEvery { api.upload_plaintext_escrow_durable(capture(uploaded)) } returns EscrowUpload.Stored(true)

        assertTrue(MessageEscrow(state_store, api).upload_bound(dedupe_key, "body", "peer@astermail.org", "conv_1", true))

        assertEquals(
            listOf(MessageEscrow.bound_key(dedupe_key), dedupe_key),
            uploaded.map { it.message_id },
        )
        val unbound = uploaded[1]
        assertEquals(
            "body",
            MessageEscrow.open(
                b64(unbound.encrypted_plaintext),
                b64(escrow_key_b64),
                b64(unbound.plaintext_nonce),
                dedupe_key,
            ),
        )
    }

    @Test
    fun `upload_bound writes only the sender bound row`() = runTest {
        org.astermail.android.api.keys.BoundWriteSwitches.record("{\"bound_escrow_writes\":true}")
        val state_store = mockk<RatchetStateStore>()
        every { state_store.master_key_candidates() } answers { listOf(b64(base_key_b64)) }
        every { state_store.write_master_key() } answers { b64(base_key_b64) }
        val api = mockk<RatchetApi>()
        val uploaded = mutableListOf<PlaintextEscrowEntry>()
        coEvery { api.upload_plaintext_escrow_durable(capture(uploaded)) } returns EscrowUpload.Stored(true)

        assertTrue(MessageEscrow(state_store, api).upload_bound(dedupe_key, "body", "peer@astermail.org", "conv_1", true))

        assertEquals(listOf(MessageEscrow.bound_key(dedupe_key)), uploaded.map { it.message_id })
        val bound = uploaded.first()
        val opened = org.astermail.android.crypto.ratchet.RatchetCrypto.aes_gcm_decrypt(
            b64(bound.encrypted_plaintext),
            b64(escrow_key_b64),
            b64(bound.plaintext_nonce),
            MessageEscrow.bound_aad_for(dedupe_key),
        )
        assertEquals(
            BoundEscrowPayload("peer@astermail.org", "conv_1", "body", true),
            MessageEscrow.decode_bound_payload(opened),
        )
    }

    private fun durable_store(results: List<EscrowUpload>, uploaded: MutableList<PlaintextEscrowEntry>): MessageEscrow {
        val state_store = mockk<RatchetStateStore>()
        every { state_store.note_master_key_use(any()) } returns Unit
        every { state_store.master_key_candidates() } answers { listOf(b64(base_key_b64)) }
        every { state_store.write_master_key() } answers { b64(base_key_b64) }
        val api = mockk<RatchetApi>()
        coEvery { api.upload_plaintext_escrow_durable(capture(uploaded)) } returnsMany results
        return MessageEscrow(state_store, api)
    }

    @Test
    fun `every escrow write asks for a durable row`() = runTest {
        org.astermail.android.api.keys.BoundWriteSwitches.record("{\"bound_escrow_writes\":false}")
        val uploaded = mutableListOf<PlaintextEscrowEntry>()
        val escrow = durable_store(listOf(EscrowUpload.Stored(true), EscrowUpload.Stored(true)), uploaded)

        val result = escrow.store_bound(dedupe_key, "body", "peer@astermail.org", "conv_1", true)

        assertTrue(result.stored)
        assertTrue(result.durable)
        assertEquals(listOf(true, true), uploaded.map { it.durable })
    }

    @Test
    fun `a non durable unbound row leaves the write non durable`() = runTest {
        org.astermail.android.api.keys.BoundWriteSwitches.record("{\"bound_escrow_writes\":false}")
        val uploaded = mutableListOf<PlaintextEscrowEntry>()
        val escrow = durable_store(listOf(EscrowUpload.Stored(true), EscrowUpload.Stored(false)), uploaded)

        val result = escrow.store_bound(dedupe_key, "body", "peer@astermail.org", "conv_1", true)

        assertTrue(result.stored)
        assertFalse(result.durable)
    }

    @Test
    fun `once unbound writes are retired only the bound row decides durability`() = runTest {
        org.astermail.android.api.keys.BoundWriteSwitches.record("{\"bound_escrow_writes\":true}")
        val uploaded = mutableListOf<PlaintextEscrowEntry>()
        val escrow = durable_store(listOf(EscrowUpload.Stored(true)), uploaded)

        val result = escrow.store_bound(dedupe_key, "body", "peer@astermail.org", "conv_1", true)

        assertTrue(result.durable)
        assertEquals(1, uploaded.size)
    }

    @Test
    fun `a failed bound write is neither stored nor durable`() = runTest {
        org.astermail.android.api.keys.BoundWriteSwitches.record("{\"bound_escrow_writes\":false}")
        val uploaded = mutableListOf<PlaintextEscrowEntry>()
        val escrow = durable_store(listOf(EscrowUpload.Failed), uploaded)

        val result = escrow.store_bound(dedupe_key, "body", "peer@astermail.org", "conv_1", true)

        assertFalse(result.stored)
        assertFalse(result.durable)
        assertEquals(1, uploaded.size)
    }

    private fun bound_state_store(): RatchetStateStore {
        val state_store = mock_read_store()
        every { state_store.note_master_key_use(any()) } returns Unit
        every { state_store.master_key_candidates() } answers { listOf(b64(base_key_b64)) }
        every { state_store.write_master_key() } answers { b64(base_key_b64) }
        return state_store
    }

    @Test
    fun `a bound copy carries b only when it is confirmed and unmarked`() {
        fun header(unconfirmed: Boolean, flagged: Boolean, account_bound: Boolean) = String(
            MessageEscrow.encode_bound_payload("peer@astermail.org", "conv_1", "body", unconfirmed, flagged, account_bound),
            Charsets.UTF_8,
        ).substringBefore('\n')

        assertEquals("{\"s\":\"peer@astermail.org\",\"c\":\"conv_1\",\"b\":1}", header(false, false, true))
        assertFalse(header(true, false, true).contains("\"b\""))
        assertFalse(header(false, true, true).contains("\"b\""))
        assertFalse(header(false, false, false).contains("\"b\""))
    }

    @Test
    fun `only a numeric b of one reads as account bound`() {
        fun decode(header: String) =
            MessageEscrow.decode_bound_payload("$header\nbody".toByteArray(Charsets.UTF_8))?.account_bound
        assertEquals(true, decode("{\"s\":\"a\",\"c\":\"b\",\"b\":1}"))
        assertEquals(false, decode("{\"s\":\"a\",\"c\":\"b\",\"b\":\"1\"}"))
        assertEquals(false, decode("{\"s\":\"a\",\"c\":\"b\",\"b\":0}"))
        assertEquals(false, decode("{\"s\":\"a\",\"c\":\"b\",\"b\":true}"))
        assertEquals(false, decode("{\"s\":\"a\",\"c\":\"b\"}"))
    }

    @Test
    fun `a b of one point zero or a boolean does not read as account bound`() {
        fun decode(header: String) =
            MessageEscrow.decode_bound_payload("$header\nbody".toByteArray(Charsets.UTF_8))?.account_bound
        assertEquals(false, decode("{\"s\":\"a\",\"c\":\"b\",\"b\":1.0}"))
        assertEquals(false, decode("{\"s\":\"a\",\"c\":\"b\",\"b\":1e0}"))
        assertEquals(false, decode("{\"s\":\"a\",\"c\":\"b\",\"b\":true}"))
        assertEquals(true, decode("{\"s\":\"a\",\"c\":\"b\",\"b\":1}"))
    }

    @Test
    fun `fetch_bound returns the bound bit when the header carries it`() = runTest {
        val api = mockk<RatchetApi>()
        coEvery { api.fetch_plaintext_escrow(MessageEscrow.bound_key(dedupe_key)) } returns
            bound_entry("peer@astermail.org", "conv_1", "bound body", false, account_bound = true)

        val fetched = MessageEscrow(bound_state_store(), api).fetch_bound(dedupe_key, "peer@astermail.org", "conv_1")

        assertEquals(
            EscrowedPlaintext("bound body", verified = true, unconfirmed_sender = false, account_bound = true),
            fetched,
        )
    }

    @Test
    fun `fetch_bound ignores the bound bit on an unconfirmed copy`() = runTest {
        val api = mockk<RatchetApi>()
        val nonce = ByteArray(12) { 7 }
        val sealed = org.astermail.android.crypto.ratchet.RatchetCrypto.aes_gcm_encrypt(
            "{\"s\":\"peer@astermail.org\",\"c\":\"conv_1\",\"u\":1,\"b\":1}\nbody".toByteArray(Charsets.UTF_8),
            b64(escrow_key_b64),
            nonce,
            MessageEscrow.bound_aad_for(dedupe_key),
        )
        coEvery { api.fetch_plaintext_escrow(MessageEscrow.bound_key(dedupe_key)) } returns PlaintextEscrowEntry(
            message_id = MessageEscrow.bound_key(dedupe_key),
            encrypted_plaintext = java.util.Base64.getEncoder().encodeToString(sealed),
            plaintext_nonce = java.util.Base64.getEncoder().encodeToString(nonce),
        )

        val fetched = MessageEscrow(bound_state_store(), api).fetch_bound(dedupe_key, "peer@astermail.org", "conv_1")

        assertEquals(false, fetched?.account_bound)
        assertEquals(true, fetched?.unconfirmed_sender)
    }

    @Test
    fun `a bound copy whose header is changed in transit fails to open`() = runTest {
        val original = bound_entry("peer@astermail.org", "conv_1", "bound body", true)
        val header = "{\"s\":\"peer@astermail.org\",\"c\":\"conv_1\",\"u\":1}"
        val position = header.indexOf("\"u\"") + 1
        val ciphertext = b64(original.encrypted_plaintext)
        ciphertext[position] = (ciphertext[position].toInt() xor ('u'.code xor 'b'.code)).toByte()
        val tampered = original.copy(encrypted_plaintext = java.util.Base64.getEncoder().encodeToString(ciphertext))
        val api = mockk<RatchetApi>()
        coEvery { api.fetch_plaintext_escrow(MessageEscrow.bound_key(dedupe_key)) } returns tampered
        coEvery { api.fetch_plaintext_escrow(dedupe_key) } returns null

        assertNull(MessageEscrow(bound_state_store(), api).fetch_bound(dedupe_key, "peer@astermail.org", "conv_1"))
    }

    @Test
    fun `a bound copy with any changed ciphertext byte fails to open`() = runTest {
        val original = bound_entry("peer@astermail.org", "conv_1", "bound body", false)
        val ciphertext = b64(original.encrypted_plaintext)
        ciphertext[0] = (ciphertext[0].toInt() xor 1).toByte()
        val api = mockk<RatchetApi>()
        coEvery { api.fetch_plaintext_escrow(MessageEscrow.bound_key(dedupe_key)) } returns
            original.copy(encrypted_plaintext = java.util.Base64.getEncoder().encodeToString(ciphertext))
        coEvery { api.fetch_plaintext_escrow(dedupe_key) } returns null

        assertNull(MessageEscrow(bound_state_store(), api).fetch_bound(dedupe_key, "peer@astermail.org", "conv_1"))
    }

    @Test
    fun `a legacy copy never reads as account bound`() = runTest {
        val api = mockk<RatchetApi>()
        coEvery { api.fetch_plaintext_escrow(MessageEscrow.bound_key(dedupe_key)) } returns null
        coEvery { api.fetch_plaintext_escrow(dedupe_key) } returns PlaintextEscrowEntry(
            message_id = dedupe_key,
            encrypted_plaintext = ciphertext_b64,
            plaintext_nonce = nonce_b64,
        )

        val fetched = MessageEscrow(bound_state_store(), api).fetch_bound(dedupe_key, "peer@astermail.org", "conv_1")

        assertEquals(false, fetched?.account_bound)
        assertEquals(false, fetched?.verified)
    }

    @Test
    fun `upload_bound seals the bound bit inside the authenticated header`() = runTest {
        org.astermail.android.api.keys.BoundWriteSwitches.record("{\"bound_escrow_writes\":true}")
        val api = mockk<RatchetApi>()
        val uploaded = mutableListOf<PlaintextEscrowEntry>()
        coEvery { api.upload_plaintext_escrow_durable(capture(uploaded)) } returns EscrowUpload.Stored(true)

        assertTrue(
            MessageEscrow(bound_state_store(), api).upload_bound(
                dedupe_key,
                "body",
                "peer@astermail.org",
                "conv_1",
                false,
                account_bound = true,
            ),
        )

        val opened = org.astermail.android.crypto.ratchet.RatchetCrypto.aes_gcm_decrypt(
            b64(uploaded.first().encrypted_plaintext),
            b64(escrow_key_b64),
            b64(uploaded.first().plaintext_nonce),
            MessageEscrow.bound_aad_for(dedupe_key),
        )
        assertEquals(true, MessageEscrow.decode_bound_payload(opened)?.account_bound)
    }

    @Test
    fun `the bound bit is written only for a confirmed opening on a bound session`() {
        fun writes(
            session_bound: Boolean = true,
            unconfirmed: Boolean = false,
            downgraded: Boolean = false,
            standing: SenderKeyStanding? = null,
            continuity: SenderIdentityContinuity = SenderIdentityContinuity.KNOWN,
        ) = MessageEscrow.writes_bound_bit(session_bound, unconfirmed, downgraded, standing, continuity)

        assertTrue(writes())
        assertTrue(writes(standing = SenderKeyStanding.CURRENT))
        assertTrue(writes(standing = SenderKeyStanding.IN_WINDOW))
        assertFalse(writes(session_bound = false))
        assertFalse(writes(unconfirmed = true))
        assertFalse(writes(downgraded = true))
        assertFalse(writes(standing = SenderKeyStanding.RETIRED))
        assertFalse(writes(standing = SenderKeyStanding.UNDATED))
        assertFalse(writes(standing = SenderKeyStanding.UNLISTED))
        assertFalse(writes(standing = SenderKeyStanding.UNAVAILABLE))
        assertFalse(writes(continuity = SenderIdentityContinuity.NEW))
        assertFalse(writes(continuity = SenderIdentityContinuity.CHANGED))
    }
    private suspend fun store_with_owner(uploaded: MutableList<PlaintextEscrowEntry>, owner: () -> String?): MessageEscrow.Stored {
        org.astermail.android.api.keys.BoundWriteSwitches.record("{\"bound_escrow_writes\":false}")
        val escrow = durable_store(listOf(EscrowUpload.Stored(true), EscrowUpload.Stored(true)), uploaded)
        return kotlinx.coroutines.withContext(SavedCopyOwner("user-a", owner)) {
            escrow.store_bound(dedupe_key, "body", "peer@astermail.org", "conv_1", true)
        }
    }

    @Test
    fun `a copy is not uploaded or counted as saved once another account is active`() = runTest {
        val uploaded = mutableListOf<PlaintextEscrowEntry>()

        val result = store_with_owner(uploaded) { "user-b" }

        assertFalse(result.stored)
        assertFalse(result.durable)
        assertTrue(uploaded.isEmpty())
    }

    @Test
    fun `the owner is checked again before the second row`() = runTest {
        val uploaded = mutableListOf<PlaintextEscrowEntry>()

        val result = store_with_owner(uploaded) { if (uploaded.isEmpty()) "user-a" else "user-b" }

        assertTrue(result.stored)
        assertFalse(result.durable)
        assertEquals(listOf(MessageEscrow.bound_key(dedupe_key)), uploaded.map { it.message_id })
    }

    @Test
    fun `the same account still uploads both rows`() = runTest {
        val uploaded = mutableListOf<PlaintextEscrowEntry>()

        val result = store_with_owner(uploaded) { "user-a" }

        assertTrue(result.durable)
        assertEquals(2, uploaded.size)
    }

    @Test
    fun `forgetting a message deletes each of its stored copies and no others`() = runTest {
        val api = io.mockk.mockk<org.astermail.android.api.ratchet.RatchetApi>(relaxed = true)
        val row = { key: String -> org.astermail.android.api.ratchet.PlaintextEscrowEntry(key, "c", "n") }
        io.mockk.coEvery { api.list_plaintext_escrows(null) } returns
            org.astermail.android.api.ratchet.PlaintextEscrowPage(listOf(row("aa:dh:1"), row("b:dh:2")), "next")
        io.mockk.coEvery { api.list_plaintext_escrows("next") } returns
            org.astermail.android.api.ratchet.PlaintextEscrowPage(listOf(row("v3:aa:dh:1")), null)

        MessageEscrow(io.mockk.mockk(relaxed = true), api).forget(listOf("aa"))

        io.mockk.coVerify(exactly = 1) { api.delete_plaintext_escrows(listOf("aa:dh:1", "v3:aa:dh:1")) }
    }
}
