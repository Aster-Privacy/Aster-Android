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


package org.astermail.android.mail

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.runBlocking
import org.astermail.android.api.mail.AttachmentListResponse
import org.astermail.android.api.mail.AttachmentResponse
import org.astermail.android.api.mail.MailApi
import org.astermail.android.auth.AuthRepository
import org.astermail.android.crypto.PgpEncryptor
import org.astermail.android.crypto.PgpKeyGenerator
import org.astermail.android.crypto.PgpKeyPairResult
import org.astermail.android.mail.ratchet.RatchetDecryptor
import org.astermail.android.mail.ratchet.RatchetPlaintextCache
import org.astermail.android.storage.SessionKeyStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class UnconfirmedSenderSealedListTest {

    private lateinit var mail_api: MailApi
    private lateinit var ratchet_decryptor: RatchetDecryptor
    private lateinit var plaintext_cache: RatchetPlaintextCache
    private lateinit var repo: MailRepository
    private val sender = "ana@astermail.org"
    private val ratchet_candidate = "ratchet-envelope-candidate"
    private val other_candidate = "ratchet-envelope-other"
    private val stored_bytes = "MZ swapped".toByteArray()

    private fun b64(bytes: ByteArray) = java.util.Base64.getEncoder().encodeToString(bytes)

    private val plain_meta = b64(
        JSONObject().put("filename", "report.pdf").put("content_type", "application/pdf")
            .put("session_key", "").toString().toByteArray(),
    )

    @Before
    fun setup() {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getMimeDecoder().decode(firstArg<String>())
        }
        every { android.util.Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg<ByteArray>())
        }
        InboundAttachmentKeyStore.clear()
        val keys = mockk<SessionKeyStore>(relaxed = true)
        every { keys.get_data_kek() } returns null
        every { keys.get_decrypt_keks() } returns emptyList()
        every { keys.get_user_email() } returns "me@astermail.org"
        every { keys.get_identity_key() } returns owner_keys.armored_private_key
        every { keys.get_passphrase() } answers { "pw".toByteArray(Charsets.UTF_8) }
        mail_api = mockk(relaxed = true)
        ratchet_decryptor = mockk(relaxed = true)
        plaintext_cache = mockk(relaxed = true)
        every { ratchet_decryptor.looks_like_ratchet_envelope(any()) } answers {
            firstArg<String>().startsWith("ratchet-envelope")
        }
        every { plaintext_cache.is_sender_unauthenticated(any()) } returns false
        repo = MailRepository(
            mail_api = mail_api,
            send_api = mockk(relaxed = true),
            snooze_api = mockk(relaxed = true),
            labels_api = mockk(relaxed = true),
            keys_api = mockk(relaxed = true),
            session_key_store = keys,
            scheduled_api = mockk(relaxed = true),
            ratchet_decryptor = ratchet_decryptor,
            ratchet_encryptor = mockk(relaxed = true),
            ratchet_plaintext_cache = plaintext_cache,
            system_folder_bootstrap = mockk(relaxed = true),
            pending_send_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            message_body_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            thread_snapshot_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            context = mockk(relaxed = true),
            auth_repository = dagger.Lazy { mockk<AuthRepository>(relaxed = true) },
        )
    }

    @After
    fun teardown() {
        InboundAttachmentKeyStore.attach_seal_marks(null, null)
        InboundAttachmentKeyStore.clear()
        unmockkAll()
    }

    private fun bundle(listing: List<Int>?): String = ASTER_SUBJECT_BUNDLE_PREFIX + JSONObject().apply {
        put("s", "Hi")
        put("b", "hello")
        put(
            "details",
            serialize_sealed_details(build_sealed_details("Ana Real", listOf("bo@astermail.org"), emptyList())),
        )
        if (listing != null) {
            put(
                "attachment_manifest",
                JSONArray().apply {
                    listing.forEach { seq ->
                        put(
                            JSONObject()
                                .put("seq", seq)
                                .put("key", b64(ByteArray(32) { 7 }))
                                .put("filename", "plan-$seq.pdf")
                                .put("content_type", "application/pdf")
                                .put("is_inline", false),
                        )
                    }
                },
            )
        }
    }.toString()

    private fun envelope_json(served: String = ratchet_candidate): String = JSONObject()
        .put("from", JSONObject().put("name", "Ana").put("email", sender))
        .put("subject", "")
        .put("body_text", served)
        .toString()

    private fun open_message(
        id: String,
        listing: List<Int>?,
        unconfirmed: Boolean,
        served: String = ratchet_candidate,
    ): DecryptedEnvelope {
        coEvery { plaintext_cache.get(id, any()) } returns bundle(listing)
        every { plaintext_cache.is_sender_unconfirmed(id) } returns unconfirmed
        val armored = PgpEncryptor.encrypt_and_sign(
            envelope_json(served),
            listOf(owner_keys.armored_public_key),
            owner_keys.armored_private_key,
            "pw".toCharArray(),
        )!!
        return repo.decrypt_envelope_public(b64(armored.toByteArray()), "", id)!!
    }

    private fun open_unauthenticated(id: String, listing: List<Int>?): DecryptedEnvelope {
        coEvery { plaintext_cache.get(id, any()) } returns bundle(listing)
        every { plaintext_cache.is_sender_unconfirmed(id) } returns false
        return repo.decrypt_envelope_public(b64(envelope_json().toByteArray()), "", id)!!
    }

    private fun row(owner: String, seq: Int) = AttachmentResponse(
        id = "att-$owner-$seq",
        mail_item_id = owner,
        encrypted_data = b64(stored_bytes),
        data_nonce = b64(ByteArray(12)),
        encrypted_meta = plain_meta,
        meta_nonce = null,
        size_bytes = stored_bytes.size.toLong(),
        seq_num = seq,
    )

    private fun shown_rows(id: String): List<String> = runBlocking {
        coEvery { mail_api.list_attachments(id) } returns AttachmentListResponse(
            attachments = listOf(row(id, 0), row(id, 1)),
        )
        repo.fetch_attachments_for_message(id).getOrThrow().map { it.id }
    }

    private fun zero_nonce_open(id: String, seq: Int = 0): ByteArray =
        MailRepository.decrypt_attachment_bytes(b64(stored_bytes), b64(ByteArray(12)), "", id, seq)

    private fun assert_refused(id: String, seq: Int = 0) {
        try {
            zero_nonce_open(id, seq)
            fail("expected AttachmentKeyUnavailableException")
        } catch (_: AttachmentKeyUnavailableException) {
        }
    }

    @Test
    fun an_unconfirmed_sender_still_registers_the_sealed_list() {
        val id = "unconfirmed-listed"
        val opened = open_message(id, listing = listOf(1), unconfirmed = true)

        assertTrue(opened.is_unconfirmed_sender)
        assertFalse(opened.details_sealed)
        assertTrue(InboundAttachmentKeyStore.is_sealed(id))
        assertTrue(InboundAttachmentKeyStore.is_row_listed(id, 1))
        assertFalse(InboundAttachmentKeyStore.is_row_listed(id, 0))
        assertEquals("plan-1.pdf", InboundAttachmentKeyStore.entry(id, 1)?.filename)
    }

    @Test
    fun an_unlisted_zero_nonce_row_from_an_unconfirmed_sender_is_hidden_and_refused() {
        val id = "unconfirmed-injected"
        open_message(id, listing = listOf(1), unconfirmed = true)

        assertEquals(listOf("att-$id-1"), shown_rows(id))
        assert_refused(id)
    }

    @Test
    fun an_unauthenticated_ratchet_body_still_registers_the_sealed_list() {
        val id = "unauthenticated-listed"
        val opened = open_unauthenticated(id, listing = listOf(1))

        assertTrue(opened.is_unauthenticated)
        assertFalse(opened.details_sealed)
        assertEquals(listOf("att-$id-1"), shown_rows(id))
        assert_refused(id)
    }

    @Test
    fun a_message_without_a_list_still_shows_the_server_rows() {
        for (unconfirmed in listOf(true, false)) {
            InboundAttachmentKeyStore.clear()
            val id = "no-list-$unconfirmed"
            open_message(id, listing = null, unconfirmed = unconfirmed)

            assertFalse(InboundAttachmentKeyStore.is_sealed(id))
            assertEquals(listOf("att-$id-0", "att-$id-1"), shown_rows(id))
            assertArrayEquals(stored_bytes, zero_nonce_open(id))
        }
    }

    @Test
    fun a_trusted_message_is_unchanged() {
        val id = "trusted-listed"
        val opened = open_message(id, listing = listOf(1), unconfirmed = false)

        assertFalse(opened.is_unconfirmed_sender)
        assertFalse(opened.is_unauthenticated)
        assertTrue(opened.details_sealed)
        assertEquals("Ana Real", opened.from_name)
        assertEquals(listOf("bo@astermail.org"), opened.to.map { it.second })
        assertTrue(InboundAttachmentKeyStore.is_sealed(id))
        assertEquals(listOf("att-$id-1"), shown_rows(id))
        assert_refused(id)
    }

    @Test
    fun sender_trust_still_gates_the_sealed_details() {
        val id = "unconfirmed-details"
        val opened = open_message(id, listing = null, unconfirmed = true)

        assertFalse(opened.details_sealed)
        assertNotNull(opened.body_text)
        assertNull(InboundAttachmentKeyStore.entry(id, 0))
    }

    @Test
    fun the_same_body_opened_again_keeps_its_list() {
        val id = "reopened"
        open_message(id, listing = listOf(1), unconfirmed = true)
        open_message(id, listing = listOf(1), unconfirmed = true)

        assertEquals(listOf("att-$id-1"), shown_rows(id))
        assertEquals("plan-1.pdf", InboundAttachmentKeyStore.entry(id, 1)?.filename)
    }

    @Test
    fun another_body_under_the_same_message_hides_every_row() {
        val id = "swapped"
        open_message(id, listing = listOf(1), unconfirmed = true)
        open_message(id, listing = listOf(0), unconfirmed = true, served = other_candidate)

        assertTrue(InboundAttachmentKeyStore.is_sealed(id))
        assertFalse(InboundAttachmentKeyStore.is_row_listed(id, 0))
        assertFalse(InboundAttachmentKeyStore.is_row_listed(id, 1))
        assertEquals(emptyList<String>(), shown_rows(id))
        assert_refused(id)
    }

    @Test
    fun the_first_body_opened_after_a_swap_stays_hidden() {
        val id = "swapped-back"
        open_message(id, listing = listOf(1), unconfirmed = true)
        open_message(id, listing = listOf(0), unconfirmed = true, served = other_candidate)
        open_message(id, listing = listOf(1), unconfirmed = true)

        assertEquals(emptyList<String>(), shown_rows(id))
        assertNull(InboundAttachmentKeyStore.entry(id, 1))
    }

    @Test
    fun another_body_without_a_list_hides_every_row() {
        val id = "swapped-unlisted"
        open_message(id, listing = listOf(1), unconfirmed = false)
        open_message(id, listing = null, unconfirmed = false, served = other_candidate)

        assertEquals(emptyList<String>(), shown_rows(id))
        assert_refused(id, 1)
    }

    @Test
    fun another_body_after_many_other_messages_still_hides_every_row() {
        val id = "flushed"
        open_message(id, listing = listOf(1), unconfirmed = true)
        for (index in 0 until 1100) {
            InboundAttachmentKeyStore.register_sealed_manifest("flood-$index", JSONArray(), "flood-source-$index")
        }
        open_message(id, listing = listOf(0), unconfirmed = true, served = other_candidate)

        assertEquals(emptyList<String>(), shown_rows(id))
        assert_refused(id)
    }

    companion object {
        private val owner_keys: PgpKeyPairResult by lazy {
            PgpKeyGenerator.generate("Owner", "me@astermail.org", "pw".toCharArray())
        }
    }
}
