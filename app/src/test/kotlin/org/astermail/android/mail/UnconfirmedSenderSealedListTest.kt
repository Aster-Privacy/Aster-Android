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

    private fun bundle(listing: List<Int>?, raw_list: Any? = null): String = ASTER_SUBJECT_BUNDLE_PREFIX + JSONObject().apply {
        put("s", "Hi")
        put("b", "hello")
        put(
            "details",
            serialize_sealed_details(build_sealed_details("Ana Real", listOf("bo@astermail.org"), emptyList())),
        )
        if (raw_list != null) put("attachment_manifest", raw_list)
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
            org.junit.Assert.assertArrayEquals(stored_bytes, zero_nonce_open(id))
            org.junit.Assert.assertThrows(AttachmentKeyUnavailableException::class.java) {
                MailRepository.decrypt_attachment_bytes(b64(stored_bytes), b64(ByteArray(12) { 3 }), "", id, 0)
            }
        }
    }

    @Test
    fun a_list_that_cannot_be_read_keeps_unkeyed_files_closed() {
        val lists = listOf(JSONObject.NULL, "x", JSONArray().put(1), JSONArray().put(JSONObject().put("seq", 0)))
        lists.forEachIndexed { index, raw_list ->
            val id = "unreadable-list-$index"
            coEvery { plaintext_cache.get(id, any()) } returns bundle(null, raw_list)
            every { plaintext_cache.is_sender_unconfirmed(id) } returns false
            repo.decrypt_envelope_public(b64(envelope_json().toByteArray()), "", id)!!

            assertFalse(InboundAttachmentKeyStore.is_sealed(id))
            assertFalse(InboundAttachmentKeyStore.is_opened_without_list(id))
            assert_refused(id)
        }
    }

    @Test
    fun a_cut_off_list_keeps_unkeyed_files_closed() {
        val whole = bundle(listOf(0))
        val cut = whole.substring(0, whole.length - 3)
        val quoted = ASTER_SUBJECT_BUNDLE_PREFIX + JSONObject().put("s", "Hi").put("b", "\"attachment_manifest\"")
        for ((id, body, opens) in listOf(Triple("cut-off", cut, false), Triple("quoted", quoted, true))) {
            coEvery { plaintext_cache.get(id, any()) } returns body
            every { plaintext_cache.is_sender_unconfirmed(id) } returns false
            repo.decrypt_envelope_public(b64(envelope_json().toByteArray()), "", id)!!

            assertEquals(opens, InboundAttachmentKeyStore.is_opened_without_list(id))
            if (opens) org.junit.Assert.assertArrayEquals(stored_bytes, zero_nonce_open(id)) else assert_refused(id)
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

    private fun open_plain(id: String, body: String) {
        repo.decrypt_envelope_public(b64(envelope_json(body).toByteArray()), "", id)!!
    }

    @Test
    fun a_file_keyed_in_its_row_is_listed_and_opens_with_its_message() {
        val id = "keyed-row"
        val key = ByteArray(32) { 4 }
        val nonce = ByteArray(12) { 8 }
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            javax.crypto.Cipher.ENCRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(key, "AES"),
            javax.crypto.spec.GCMParameterSpec(128, nonce),
        )
        val data = cipher.doFinal("older file".toByteArray())
        val meta = JSONObject().put("filename", "older.pdf").put("content_type", "application/pdf").put("session_key", b64(key))
        val stored = row(id, 0).copy(
            encrypted_data = b64(data),
            data_nonce = b64(nonce),
            encrypted_meta = b64(meta.toString().toByteArray()),
            meta_nonce = b64(ByteArray(12)),
        )
        coEvery { mail_api.list_attachments(id) } returns AttachmentListResponse(attachments = listOf(stored))
        fun shown() = runBlocking { repo.fetch_attachments_for_message(id).getOrThrow().single() }

        assertFalse(shown().filename == "older.pdf")
        open_message(id, listing = null, unconfirmed = false)

        val opened = shown()
        assertEquals("older.pdf", opened.filename)
        org.junit.Assert.assertArrayEquals(
            "older file".toByteArray(),
            MailRepository.decrypt_attachment_bytes(b64(data), b64(nonce), opened.session_key.orEmpty(), id, 0),
        )
        open_message(id, listing = listOf(1), unconfirmed = false)
        org.junit.Assert.assertThrows(AttachmentKeyUnavailableException::class.java) {
            MailRepository.decrypt_attachment_bytes(b64(data), b64(nonce), opened.session_key.orEmpty(), id, 0)
        }
    }

    @Test
    fun a_count_without_a_list_is_an_unusable_list() {
        val counted = ASTER_SUBJECT_BUNDLE_PREFIX + JSONObject().put("s", "Hi").put("b", "hello").put("attachment_count", 2)
        val plain = ASTER_SUBJECT_BUNDLE_PREFIX + JSONObject().put("s", "Hi").put("b", "hello")

        assertNotNull(extract_subject_bundle(counted).attachment_manifest)
        assertNull(extract_subject_bundle(plain).attachment_manifest)
    }

    @Test
    fun a_plain_body_opens_its_files_unless_it_declares_a_list() {
        open_plain("plain-body", "hello there")
        assertTrue(InboundAttachmentKeyStore.is_opened_without_list("plain-body"))

        open_plain("plain-list", bundle(listOf(0)))
        assertFalse(InboundAttachmentKeyStore.is_opened_without_list("plain-list"))
        assert_refused("plain-list")
    }

    @Test
    fun a_body_that_is_still_encrypted_does_not_open_its_files() {
        val armored = "-----BEGIN PGP MESSAGE-----\n\nabc\n-----END PGP MESSAGE-----"
        val wrapped = "Content-Type: multipart/encrypted; protocol=\"application/pgp-encrypted\"; boundary=\"x\"\n\n--x\n"
        assertTrue(is_body_still_encrypted(armored, null))
        assertTrue(is_body_still_encrypted("", armored))
        assertTrue(is_body_still_encrypted(wrapped, null))
        assertFalse(is_body_still_encrypted("hello", "<p>hello</p>"))

        open_plain("still-encrypted", armored)
        assertFalse(InboundAttachmentKeyStore.is_opened("still-encrypted"))
        assert_refused("still-encrypted")
    }

    companion object {
        private val owner_keys: PgpKeyPairResult by lazy {
            PgpKeyGenerator.generate("Owner", "me@astermail.org", "pw".toCharArray())
        }
    }

    @Test
    fun a_mime_body_opens_its_files() {
        fun open_mime(id: String, text: String) {
            val mime = "Content-Type: text/plain; charset=utf-8\r\nMIME-Version: 1.0\r\n\r\n$text\r\n"
            val armored = PgpEncryptor.encrypt_and_sign(
                mime,
                listOf(owner_keys.armored_public_key),
                owner_keys.armored_private_key,
                "pw".toCharArray(),
            )!!
            assertTrue(repo.decrypt_envelope_public(b64(armored.toByteArray()), "", id)!!.body_text.contains(text.take(5)))
        }

        open_mime("mime-body", "hello there")
        assertTrue(InboundAttachmentKeyStore.is_opened_without_list("mime-body"))

        open_mime("mime-list", bundle(listOf(0)))
        assertFalse(InboundAttachmentKeyStore.is_opened_without_list("mime-list"))
    }
}
