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

import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class InboundAttachmentKeyTest {

    @Before
    fun setup() {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getDecoder().decode(firstArg<String>())
        }
        every { android.util.Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg<ByteArray>())
        }
        InboundAttachmentKeyStore.clear()
    }

    @After
    fun teardown() {
        InboundAttachmentKeyStore.clear()
        unmockkAll()
    }

    private fun b64(bytes: ByteArray) = java.util.Base64.getEncoder().encodeToString(bytes)

    private fun seal(plaintext: ByteArray, key: ByteArray, nonce: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(MailRepository.attachment_data_aad(2))
        return cipher.doFinal(plaintext)
    }

    @Test
    fun registers_and_looks_up_a_key() {
        InboundAttachmentKeyStore.register("item-1", 0, "abc")

        assertEquals("abc", InboundAttachmentKeyStore.key("item-1", 0))
        assertNull(InboundAttachmentKeyStore.key("item-1", 1))
        assertNull(InboundAttachmentKeyStore.key("item-2", 0))
        assertNull(InboundAttachmentKeyStore.key(null, 0))
        assertNull(InboundAttachmentKeyStore.key("item-1", null))
    }

    @Test
    fun rejects_blank_identifiers_and_keys() {
        InboundAttachmentKeyStore.register("", 0, "abc")
        InboundAttachmentKeyStore.register("item-1", null, "abc")
        InboundAttachmentKeyStore.register("item-1", 0, "")
        InboundAttachmentKeyStore.register(null, 0, "abc")

        assertEquals(0, InboundAttachmentKeyStore.size())
    }

    @Test
    fun re_registering_overwrites_without_growing() {
        InboundAttachmentKeyStore.register("item-1", 3, "first")
        InboundAttachmentKeyStore.register("item-1", 3, "second")

        assertEquals(1, InboundAttachmentKeyStore.size())
        assertEquals("second", InboundAttachmentKeyStore.key("item-1", 3))
    }

    @Test
    fun evicts_the_oldest_entries_past_the_bound() {
        for (seq in 0 until 5000) {
            InboundAttachmentKeyStore.register("item-1", seq, "k$seq")
        }

        assertEquals(4096, InboundAttachmentKeyStore.size())
        assertNull(InboundAttachmentKeyStore.key("item-1", 0))
        assertNull(InboundAttachmentKeyStore.key("item-1", 903))
        assertEquals("k904", InboundAttachmentKeyStore.key("item-1", 904))
        assertEquals("k4999", InboundAttachmentKeyStore.key("item-1", 4999))
    }

    @Test
    fun harvests_attachment_keys_from_an_envelope() {
        val json = """
            {"subject":"hi","attachment_keys":[{"seq":0,"key":"aaaa"},{"seq":2,"key":"bbbb"}]}
        """.trimIndent()

        InboundAttachmentKeyStore.register_from_envelope_json("item-9", json)

        assertEquals("aaaa", InboundAttachmentKeyStore.key("item-9", 0))
        assertEquals("bbbb", InboundAttachmentKeyStore.key("item-9", 2))
        assertEquals(2, InboundAttachmentKeyStore.size())
    }

    @Test
    fun ignores_envelopes_without_usable_attachment_keys() {
        InboundAttachmentKeyStore.register_from_envelope_json("item-9", """{"subject":"hi"}""")
        InboundAttachmentKeyStore.register_from_envelope_json("item-9", "not json at all")
        InboundAttachmentKeyStore.register_from_envelope_json(null, """{"attachment_keys":[{"seq":0,"key":"a"}]}""")
        InboundAttachmentKeyStore.register_from_envelope_json("item-9", null)
        InboundAttachmentKeyStore.register_from_envelope_json(
            "item-9",
            """{"attachment_keys":[{"key":"no-seq"},{"seq":1,"key":""}]}""",
        )

        assertEquals(0, InboundAttachmentKeyStore.size())
    }

    @Test
    fun an_unencrypted_envelope_never_replaces_a_sealed_key() {
        InboundAttachmentKeyStore.register_from_envelope_json(
            "item-mixed",
            """{"attachment_keys":[{"seq":0,"key":"sealed-key"}]}""",
        )
        InboundAttachmentKeyStore.register_from_envelope_json(
            "item-mixed",
            """{"attachment_keys":[{"seq":0,"key":"swapped-key"}]}""",
            unencrypted = true,
        )

        assertEquals("sealed-key", InboundAttachmentKeyStore.key("item-mixed", 0))
    }

    @Test
    fun an_unencrypted_envelope_still_supplies_its_own_keys() {
        InboundAttachmentKeyStore.register_from_envelope_json(
            "item-plain",
            """{"attachment_keys":[{"seq":0,"key":"server-key"}]}""",
            unencrypted = true,
        )

        assertEquals("server-key", InboundAttachmentKeyStore.key("item-plain", 0))
    }

    @Test
    fun a_sealed_envelope_replaces_an_unencrypted_key() {
        InboundAttachmentKeyStore.register_from_envelope_json(
            "item-upgrade",
            """{"attachment_keys":[{"seq":0,"key":"server-key"}]}""",
            unencrypted = true,
        )
        InboundAttachmentKeyStore.register_from_envelope_json(
            "item-upgrade",
            """{"attachment_keys":[{"seq":0,"key":"sealed-key"}]}""",
        )
        InboundAttachmentKeyStore.register_from_envelope_json(
            "item-upgrade",
            """{"attachment_keys":[{"seq":0,"key":"swapped-key"}]}""",
            unencrypted = true,
        )

        assertEquals("sealed-key", InboundAttachmentKeyStore.key("item-upgrade", 0))
    }

    @Test
    fun clear_drops_every_entry() {
        InboundAttachmentKeyStore.register("item-1", 0, "k")
        InboundAttachmentKeyStore.clear()

        assertEquals(0, InboundAttachmentKeyStore.size())
        assertNull(InboundAttachmentKeyStore.key("item-1", 0))
    }

    @Test
    fun unencrypted_marker_accepts_only_twelve_zero_bytes() {
        assertTrue(MailRepository.is_unencrypted_stored_attachment(b64(ByteArray(12))))
        assertFalse(MailRepository.is_unencrypted_stored_attachment(b64(ByteArray(16))))
        assertFalse(MailRepository.is_unencrypted_stored_attachment(b64(ByteArray(11))))
        assertFalse(MailRepository.is_unencrypted_stored_attachment(b64(ByteArray(12) { 7 })))
        assertFalse(MailRepository.is_unencrypted_stored_attachment(""))
    }

    @Test
    fun missing_key_throws_instead_of_returning_ciphertext() {
        val ciphertext = b64("not-plaintext".toByteArray())
        val nonce = b64(ByteArray(12) { (it + 1).toByte() })

        try {
            MailRepository.decrypt_attachment_bytes(ciphertext, nonce, "", "item-1", 0)
            fail("expected AttachmentKeyUnavailableException")
        } catch (_: AttachmentKeyUnavailableException) {
        }
    }

    private fun open_stored(
        payload: ByteArray,
        nonce: ByteArray = ByteArray(12),
        key: String = "",
        item: String? = "item-import",
        seq: Int? = 0,
    ): ByteArray = MailRepository.decrypt_attachment_bytes(b64(payload), b64(nonce), key, item, seq)

    private fun assert_refused(open: () -> ByteArray) {
        org.junit.Assert.assertThrows(Exception::class.java) { open() }
    }

    @Test
    fun an_imported_file_opens_once_its_message_was_opened() {
        val payload = "stored-as-is".toByteArray()
        org.junit.Assert.assertThrows(AttachmentKeyUnavailableException::class.java) { open_stored(payload) }

        InboundAttachmentKeyStore.note_body_checked("item-import")

        assertArrayEquals(payload, open_stored(payload))
        assert_refused { open_stored(ByteArray(0)) }
        assert_refused { open_stored(payload, nonce = ByteArray(12) { 3 }) }
        assert_refused { open_stored(payload, key = b64(ByteArray(32) { 5 })) }
        assert_refused { open_stored(payload, item = null) }
        assert_refused { open_stored(payload, seq = null) }
    }

    @Test
    fun an_imported_file_opens_with_its_envelope_entry() {
        val key = b64(ByteArray(32) { (it + 9).toByte() })
        for (payload in listOf("%PDF-1.7 imported file".toByteArray(), "tiny".toByteArray())) {
            InboundAttachmentKeyStore.clear()
            InboundAttachmentKeyStore.note_body_checked("item-import")
            InboundAttachmentKeyStore.register(
                "item-import", 0, key, "a.pdf", "application/pdf", null, payload.size.toLong(),
            )

            assertArrayEquals(payload, open_stored(payload))
            assertArrayEquals(payload, open_stored(payload, key = key))
            assert_refused { open_stored(payload + 1) }
            assert_refused { open_stored(payload, nonce = ByteArray(12) { 3 }) }
            assert_refused { open_stored(payload, seq = 1) }
        }
    }

    @Test
    fun an_imported_file_with_an_entry_waits_for_its_message() {
        val payload = "%PDF-1.7 imported file".toByteArray()
        InboundAttachmentKeyStore.register("item-import", 0, b64(ByteArray(32) { 9 }))
        org.junit.Assert.assertThrows(AttachmentKeyUnavailableException::class.java) { open_stored(payload) }

        InboundAttachmentKeyStore.note_body_checked("item-import")

        assertArrayEquals(payload, open_stored(payload))
    }

    @Test
    fun an_imported_file_is_refused_when_its_message_has_a_list() {
        val payload = "%PDF-1.7 imported".toByteArray()
        val entry = org.json.JSONObject().put("seq", 0).put("key", b64(ByteArray(32) { 9 })).put("size", payload.size)
        for (list in listOf(org.json.JSONArray(), org.json.JSONArray().put(entry))) {
            InboundAttachmentKeyStore.clear()
            org.junit.Assert.assertTrue(InboundAttachmentKeyStore.register_sealed_manifest("item-import", list))
            assert_refused { open_stored(payload) }
        }
    }

    @Test
    fun a_metadata_key_never_opens_zero_nonce_plaintext() {
        val payload = "%PDF-1.7 swapped".toByteArray()
        val key = b64(ByteArray(32) { (it + 9).toByte() })

        try {
            MailRepository.decrypt_attachment_bytes(b64(payload), b64(ByteArray(12)), key, "item-meta", 0)
            fail("expected a decryption failure")
        } catch (_: AttachmentKeyUnavailableException) {
            fail("expected a decryption failure")
        } catch (_: Exception) {
        }
    }

    @Test
    fun a_metadata_key_that_differs_from_the_envelope_key_never_opens_zero_nonce_plaintext() {
        val payload = "%PDF-1.7 swapped".toByteArray()
        InboundAttachmentKeyStore.register("item-mixed", 0, b64(ByteArray(32) { 4 }))

        try {
            MailRepository.decrypt_attachment_bytes(
                b64(payload),
                b64(ByteArray(12)),
                b64(ByteArray(32) { 5 }),
                "item-mixed",
                0,
            )
            fail("expected a decryption failure")
        } catch (_: AttachmentKeyUnavailableException) {
            fail("expected a decryption failure")
        } catch (_: Exception) {
        }
    }

    @Test
    fun wrong_key_with_a_real_nonce_still_fails() {
        val key = ByteArray(32) { (it + 3).toByte() }
        val nonce = ByteArray(12) { (it + 5).toByte() }
        val sealed = seal("secret".toByteArray(), key, nonce)

        try {
            MailRepository.decrypt_attachment_bytes(b64(sealed), b64(nonce), b64(ByteArray(32) { 1 }))
            fail("expected a decryption failure")
        } catch (_: AttachmentKeyUnavailableException) {
            fail("expected a decryption failure")
        } catch (_: Exception) {
        }
    }

    @Test
    fun registered_key_decrypts_when_the_metadata_session_key_is_empty() {
        val key = ByteArray(32) { (it + 3).toByte() }
        val nonce = ByteArray(12) { (it + 5).toByte() }
        val plaintext = "attachment-bytes".toByteArray()
        val sealed = seal(plaintext, key, nonce)

        InboundAttachmentKeyStore.register("item-7", 2, b64(key))

        val out = MailRepository.decrypt_attachment_bytes(b64(sealed), b64(nonce), "", "item-7", 2)

        assertArrayEquals(plaintext, out)
    }

    @Test
    fun metadata_session_key_wins_over_the_registry() {
        val key = ByteArray(32) { (it + 3).toByte() }
        val nonce = ByteArray(12) { (it + 5).toByte() }
        val plaintext = "metadata-keyed".toByteArray()
        val sealed = seal(plaintext, key, nonce)

        InboundAttachmentKeyStore.register("item-7", 2, b64(ByteArray(32) { 9 }))

        val out = MailRepository.decrypt_attachment_bytes(
            b64(sealed),
            b64(nonce),
            b64(key),
            "item-7",
            2,
        )

        assertArrayEquals(plaintext, out)
    }
}
