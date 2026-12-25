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
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.keys.PublicKeyResponse
import org.astermail.android.auth.AuthRepository
import org.astermail.android.crypto.PgpEncryptor
import org.astermail.android.crypto.PgpKeyGenerator
import org.astermail.android.crypto.PgpKeyPairResult
import org.astermail.android.crypto.PgpSignatureStatus
import org.astermail.android.mail.ratchet.RatchetDecryptor
import org.astermail.android.mail.ratchet.RatchetIdentityPinStore
import org.astermail.android.mail.ratchet.RatchetPlaintextCache
import org.astermail.android.mail.ratchet.SavedKeyCheck
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.ui.mail.thread_body_parts_of
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MessagePartStatusTest {

    private lateinit var repo: MailRepository

    private val signed_details = build_sealed_details("Ana Real", listOf("bo@astermail.org"), emptyList())

    private fun b64(bytes: ByteArray) = java.util.Base64.getEncoder().encodeToString(bytes)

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
        val keys_api = mockk<KeysApi>(relaxed = true)
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse(username = "ana", public_key = ana_keys.armored_public_key)
        val ratchet_decryptor = mockk<RatchetDecryptor>(relaxed = true)
        every { ratchet_decryptor.looks_like_ratchet_envelope(any()) } returns false
        val plaintext_cache = mockk<RatchetPlaintextCache>(relaxed = true)
        every { plaintext_cache.is_sender_unauthenticated(any()) } returns false
        every { plaintext_cache.is_sender_unconfirmed(any()) } returns false
        val pins = mockk<RatchetIdentityPinStore>(relaxed = true)
        coEvery { pins.check_sender_key(any(), any(), any()) } returns SavedKeyCheck.FIRST
        repo = MailRepository(
            mail_api = mockk(relaxed = true),
            send_api = mockk(relaxed = true),
            snooze_api = mockk(relaxed = true),
            labels_api = mockk(relaxed = true),
            keys_api = keys_api,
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
            identity_pins_provider = dagger.Lazy { pins },
        )
    }

    @After
    fun teardown() {
        InboundAttachmentKeyStore.attach_seal_marks(null, null)
        InboundAttachmentKeyStore.clear()
        unmockkAll()
    }

    private fun signed(text: String, signer: PgpKeyPairResult = ana_keys): String = PgpEncryptor.encrypt_and_sign(
        text,
        listOf(owner_keys.armored_public_key),
        signer.armored_private_key,
        "pw".toCharArray(),
    )!!

    private fun unsigned(text: String): String =
        PgpEncryptor.encrypt_to_keys(text, listOf(owner_keys.armored_public_key))!!

    private fun bundle(body: String, details: SealedMessageDetails? = signed_details): String =
        build_subject_bundle_text("Signed subject", body, details, null)

    private fun envelope_json(body_text: String, body_html: String?): String = JSONObject()
        .put("from", JSONObject().put("name", "Served name").put("email", "ana@astermail.org"))
        .put("to", JSONArray().put(JSONObject().put("name", "").put("email", "served@astermail.org")))
        .put("subject", "Served subject")
        .put("sent_at", "2001-01-01T00:00:00Z")
        .put("body_text", body_text)
        .apply { if (body_html != null) put("body_html", body_html) }
        .toString()

    private fun open_message(id: String, body_text: String, body_html: String? = null): DecryptedEnvelope {
        val armored = signed(envelope_json(body_text, body_html), owner_keys)
        return repo.decrypt_envelope_public(b64(armored.toByteArray()), "", id)!!
    }

    private fun assert_signed_details(opened: DecryptedEnvelope) {
        assertTrue(opened.details_sealed)
        assertEquals("Signed subject", opened.subject)
        assertEquals("Ana Real", opened.from_name)
        assertEquals(listOf("bo@astermail.org"), opened.to.map { it.second })
        assertEquals(signed_details.sent_at, opened.sent_at)
    }

    @Test
    fun an_unsigned_html_part_is_not_shown_beside_signed_text() {
        val opened = open_message("m1", signed("Signed text"), unsigned("<p>Other</p>"))

        assertEquals("Signed text", opened.body_text.trim())
        assertNull(opened.body_html)
        assertTrue(opened.pgp_encrypted)
        assertEquals(PgpSignatureStatus.VALID, opened.pgp_signature)

        val shown = thread_body_parts_of(
            ThreadMessageDecrypted(
                id = "m1",
                sender_name = opened.from_name,
                sender_email = opened.from_email,
                to_label = "",
                timestamp = "2001-01-01T00:00:00Z",
                body_text = opened.body_text,
                body_html = opened.body_html,
                is_encrypted = true,
                is_read = true,
                raw_item = mockk(relaxed = true),
            ),
        )
        assertNull(shown.body_html)
        assertEquals("Signed text", shown.body.trim())
    }

    @Test
    fun an_html_part_signed_by_another_key_is_not_shown_beside_signed_text() {
        val opened = open_message("m2", signed("Signed text"), signed("<p>Other</p>", other_keys))

        assertEquals("Signed text", opened.body_text.trim())
        assertNull(opened.body_html)
    }

    @Test
    fun an_unsigned_text_part_is_not_shown_beside_signed_html() {
        val opened = open_message("m3", unsigned("Other"), signed("<p>Signed</p>"))

        assertEquals("Signed", opened.body_text.trim())
        assertEquals("<p>Signed</p>", opened.body_html?.trim())
        assertEquals(PgpSignatureStatus.VALID, opened.pgp_signature)
    }

    @Test
    fun an_unsigned_inner_message_does_not_take_the_status_of_its_envelope() {
        val opened = open_message("m4", unsigned("Hello"))

        assertEquals("Hello", opened.body_text.trim())
        assertTrue(opened.pgp_encrypted)
        assertEquals(PgpSignatureStatus.NONE, opened.pgp_signature)
    }

    @Test
    fun signed_details_apply_when_the_signed_part_arrives_as_html() {
        for ((index, body_text) in listOf("", "Served text", unsigned("Other")).withIndex()) {
            val opened = open_message("m5_$index", body_text, signed(bundle("<p>Signed</p>")))

            assertEquals("<p>Signed</p>", opened.body_text)
            assertEquals("<p>Signed</p>", opened.body_html)
            assertEquals(PgpSignatureStatus.VALID, opened.pgp_signature)
            assert_signed_details(opened)
        }
    }

    @Test
    fun signed_details_apply_when_an_unsigned_html_part_repeats_the_text() {
        val text = bundle("Signed text")
        val opened = open_message("m6", signed(text), unsigned(text))

        assertEquals("Signed text", opened.body_text)
        assertNull(opened.body_html)
        assertEquals(PgpSignatureStatus.VALID, opened.pgp_signature)
        assert_signed_details(opened)
    }

    @Test
    fun signed_details_from_an_unauthenticated_envelope_are_not_presented_as_signed() {
        val served = envelope_json(signed(bundle("Signed text")), null)
        val opened = repo.decrypt_envelope_public(b64(served.toByteArray()), "", "m7")!!

        assertEquals("Signed text", opened.body_text)
        assertFalse(opened.details_sealed)
        assertEquals("Served subject", opened.subject)
        assertEquals(PgpSignatureStatus.UNVERIFIED, opened.pgp_signature)
    }

    @Test
    fun signed_details_that_cannot_be_read_leave_the_message_unverified() {
        val unreadable = ASTER_SUBJECT_BUNDLE_PREFIX + JSONObject()
            .put("s", "Signed subject")
            .put("b", "Signed text")
            .put("details", JSONObject().put("v", 999))
            .toString()
        val opened = open_message("m8", signed(unreadable))

        assertEquals("Signed text", opened.body_text)
        assertFalse(opened.details_sealed)
        assertEquals(PgpSignatureStatus.UNVERIFIED, opened.pgp_signature)
    }

    @Test
    fun a_signed_message_in_the_text_field_keeps_its_details() {
        val opened = open_message("m9", signed(bundle("Signed text")), "")

        assertEquals("Signed text", opened.body_text)
        assertEquals(PgpSignatureStatus.VALID, opened.pgp_signature)
        assert_signed_details(opened)
    }

    @Test
    fun the_same_signed_message_in_both_fields_keeps_both_parts_and_its_details() {
        val armored = signed(bundle("<p>Signed</p>"))
        val opened = open_message("m10", armored, armored)

        assertEquals("<p>Signed</p>", opened.body_html)
        assertEquals(PgpSignatureStatus.VALID, opened.pgp_signature)
        assert_signed_details(opened)
    }

    @Test
    fun an_older_signed_message_without_details_stays_valid() {
        val opened = open_message("m11", signed(bundle("Signed text", null)))

        assertEquals("Signed text", opened.body_text)
        assertFalse(opened.details_sealed)
        assertEquals("Served subject", opened.subject)
        assertEquals(PgpSignatureStatus.VALID, opened.pgp_signature)
    }

    @Test
    fun an_unsigned_message_still_opens_with_both_parts() {
        val opened = open_message("m12", unsigned("Hello"), unsigned("<p>Hello</p>"))

        assertEquals("Hello", opened.body_text.trim())
        assertEquals("<p>Hello</p>", opened.body_html?.trim())
        assertEquals(PgpSignatureStatus.NONE, opened.pgp_signature)
    }

    @Test
    fun a_plain_message_keeps_what_its_envelope_established() {
        val opened = open_message("m13", "Hello", "<p>Hello</p>")

        assertEquals("Hello", opened.body_text)
        assertEquals("<p>Hello</p>", opened.body_html)
        assertFalse(opened.pgp_encrypted)
        assertEquals(PgpSignatureStatus.VALID, opened.pgp_signature)
    }

    companion object {
        private val owner_keys: PgpKeyPairResult by lazy {
            PgpKeyGenerator.generate("Owner", "me@astermail.org", "pw".toCharArray())
        }
        private val ana_keys: PgpKeyPairResult by lazy {
            PgpKeyGenerator.generate("Ana", "ana@astermail.org", "pw".toCharArray())
        }
        private val other_keys: PgpKeyPairResult by lazy {
            PgpKeyGenerator.generate("Other", "other@astermail.org", "pw".toCharArray())
        }
    }
}
