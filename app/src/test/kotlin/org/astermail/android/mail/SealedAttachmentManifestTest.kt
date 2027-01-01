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
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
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

class SealedAttachmentManifestTest {

    private val item = "item-sealed"
    private val sealed_key = ByteArray(32) { (it + 3).toByte() }
    private val nonce = ByteArray(12) { (it + 9).toByte() }
    private val payload = "quarterly figures".toByteArray(Charsets.UTF_8)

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

    private fun seal(plaintext: ByteArray, key: ByteArray, aad: ByteArray? = MailRepository.attachment_data_aad(0)): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        if (aad != null) cipher.updateAAD(aad)
        return cipher.doFinal(plaintext)
    }

    private fun sha256_hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun manifest_entry(
        seq: Int,
        key: ByteArray = sealed_key,
        content: ByteArray = payload,
        size: Long = content.size.toLong(),
        digest: String = sha256_hex(content),
    ): JSONObject = JSONObject().apply {
        put("seq", seq)
        put("key", b64(key))
        put("size", size)
        put("sha256", digest.uppercase())
        put("filename", "figures.txt")
        put("content_type", "text/plain")
        put("is_inline", false)
    }

    private fun open(ciphertext: ByteArray, seq: Int = 0, session_key: String = ""): ByteArray =
        MailRepository.decrypt_attachment_bytes(b64(ciphertext), b64(nonce), session_key, item, seq)

    @Test
    fun opens_a_listed_attachment_and_ignores_the_envelope_key() {
        assertTrue(InboundAttachmentKeyStore.register_sealed_manifest(item, JSONArray().put(manifest_entry(0))))
        InboundAttachmentKeyStore.register(item, 0, b64(ByteArray(32) { 1 }))

        val entry = InboundAttachmentKeyStore.entry(item, 0)!!
        assertTrue(entry.sealed)
        assertEquals(b64(sealed_key), entry.key)
        assertEquals(sha256_hex(payload), entry.sha256)
        assertEquals("figures.txt", entry.filename)
        assertArrayEquals(payload, open(seal(payload, sealed_key), session_key = b64(ByteArray(32) { 1 })))
    }

    @Test
    fun opens_an_attachment_bound_to_its_position() {
        InboundAttachmentKeyStore.register_sealed_manifest(item, JSONArray().put(manifest_entry(2)))

        val bound = seal(payload, sealed_key, MailRepository.attachment_data_aad(2))

        assertArrayEquals(payload, open(bound, seq = 2))
        org.junit.Assert.assertThrows(AttachmentIntegrityException::class.java) {
            open(seal(payload, sealed_key, null), seq = 2)
        }
    }

    @Test
    fun older_ciphertext_needs_the_verified_slot_key_and_digest() {
        val legacy = seal(payload, sealed_key, null)
        val manifest = JSONArray().put(manifest_entry(2)).put(manifest_entry(3, digest = "0".repeat(64)))
            .put(manifest_entry(4, key = ByteArray(32) { 7 }))
            .put(manifest_entry(5).apply { remove("sha256") })
        assertTrue(InboundAttachmentKeyStore.register_sealed_manifest(item, manifest, verified_sender = true))
        assertArrayEquals(payload, open(legacy, seq = 2))
        org.junit.Assert.assertThrows(AttachmentKeyUnavailableException::class.java) {
            MailRepository.decrypt_attachment_bytes(b64(legacy), b64(nonce), b64(sealed_key), item, null)
        }
        for (seq in 3..5) {
            org.junit.Assert.assertThrows(AttachmentIntegrityException::class.java) { open(legacy, seq) }
        }
        org.junit.Assert.assertThrows(AttachmentIntegrityException::class.java) { open(payload, seq = 2) }
        org.junit.Assert.assertThrows(AttachmentIntegrityException::class.java) {
            open(seal(payload, sealed_key, MailRepository.attachment_data_aad(1)), seq = 2)
        }
    }

    @Test
    fun hides_and_refuses_an_unlisted_attachment() {
        InboundAttachmentKeyStore.register_sealed_manifest(item, JSONArray().put(manifest_entry(0)))

        assertTrue(InboundAttachmentKeyStore.is_row_listed(item, 0))
        assertFalse(InboundAttachmentKeyStore.is_row_listed(item, 1))
        assertTrue(InboundAttachmentKeyStore.is_row_listed("other-item", 1))
        try {
            open(seal(payload, sealed_key), seq = 1)
            fail("expected AttachmentKeyUnavailableException")
        } catch (_: AttachmentKeyUnavailableException) {
        }
    }

    @Test
    fun refuses_swapped_content_under_the_same_key() {
        InboundAttachmentKeyStore.register_sealed_manifest(item, JSONArray().put(manifest_entry(0)))

        val swapped = "quarterly figureZ".toByteArray(Charsets.UTF_8)
        try {
            open(seal(swapped, sealed_key))
            fail("expected AttachmentIntegrityException")
        } catch (_: AttachmentIntegrityException) {
        }
    }

    @Test
    fun refuses_content_with_a_different_size() {
        InboundAttachmentKeyStore.register_sealed_manifest(
            item,
            JSONArray().put(manifest_entry(0, size = payload.size.toLong() + 1)),
        )

        try {
            open(seal(payload, sealed_key))
            fail("expected AttachmentIntegrityException")
        } catch (_: AttachmentIntegrityException) {
        }
    }

    @Test
    fun refuses_content_sealed_with_another_key() {
        InboundAttachmentKeyStore.register_sealed_manifest(item, JSONArray().put(manifest_entry(0)))

        try {
            open(seal(payload, ByteArray(32) { 7 }))
            fail("expected AttachmentIntegrityException")
        } catch (_: AttachmentIntegrityException) {
        }
    }

    @Test
    fun ignores_a_malformed_manifest() {
        val bad_seq = JSONArray().put(manifest_entry(0)).put(JSONObject().put("seq", "1").put("key", "abc"))
        val no_key = JSONArray().put(JSONObject().put("seq", 0))
        val fraction = JSONArray().put(JSONObject().put("seq", 0.5).put("key", "abc"))

        assertFalse(InboundAttachmentKeyStore.register_sealed_manifest(item, bad_seq))
        assertFalse(InboundAttachmentKeyStore.register_sealed_manifest(item, no_key))
        assertFalse(InboundAttachmentKeyStore.register_sealed_manifest(item, fraction))
        assertFalse(InboundAttachmentKeyStore.register_sealed_manifest(null, JSONArray().put(manifest_entry(0))))
        assertFalse(InboundAttachmentKeyStore.is_sealed(item))

        InboundAttachmentKeyStore.register(item, 0, b64(sealed_key))
        assertArrayEquals(payload, open(seal(payload, sealed_key)))
    }

    @Test
    fun clear_forgets_sealed_manifests() {
        InboundAttachmentKeyStore.register_sealed_manifest(item, JSONArray().put(manifest_entry(0)))
        InboundAttachmentKeyStore.clear()

        assertFalse(InboundAttachmentKeyStore.is_sealed(item))
        assertNull(InboundAttachmentKeyStore.entry(item, 0))
    }

    @Test
    fun bundle_parser_keeps_only_the_outer_manifest() {
        val inner_manifest = JSONArray().put(manifest_entry(5))
        val inner = ASTER_SUBJECT_BUNDLE_PREFIX + JSONObject().apply {
            put("s", "inner")
            put("b", "body")
            put("attachment_manifest", inner_manifest)
        }.toString()
        val outer_manifest = JSONArray().put(manifest_entry(0))
        val outer = ASTER_SUBJECT_BUNDLE_PREFIX + JSONObject().apply {
            put("s", "outer")
            put("b", inner)
            put("attachment_manifest", outer_manifest)
        }.toString()
        val bare_outer = ASTER_SUBJECT_BUNDLE_PREFIX + JSONObject().apply {
            put("s", "outer")
            put("b", inner)
        }.toString()

        val parsed = extract_subject_bundle(outer)
        assertEquals("body", parsed.body)
        assertEquals(1, parsed.attachment_manifest!!.length())
        assertEquals(0, parsed.attachment_manifest!!.getJSONObject(0).getInt("seq"))
        assertNull(extract_subject_bundle(bare_outer).attachment_manifest)
    }

    private fun outgoing(content: ByteArray, name: String, content_id: String? = null) =
        org.astermail.android.api.send.ExternalAttachmentPayload(
            data = b64(content),
            filename = name,
            content_type = if (content_id != null) "image/png" else "",
            size_bytes = content.size.toLong(),
            content_id = content_id,
        )

    private fun java_decode(data: String): ByteArray = java.util.Base64.getDecoder().decode(data)

    @Test
    fun a_sent_bundle_carries_a_manifest_that_opens_each_attachment() {
        val image = byteArrayOf(1, 2, 3, 4, 5)
        val plan = plan_sealed_attachments(
            listOf(outgoing(payload, "figures.txt"), outgoing(image, "logo.png", "cid-logo")),
            ::java_decode,
        )!!
        val first_key = plan.key_for(0)
        val second_key = plan.key_for(1)
        val text = build_subject_bundle_text(
            "Figures",
            "<p>Attached</p>",
            build_sealed_details("Me", listOf("you@astermail.org"), emptyList()),
            plan.manifest,
        )
        plan.wipe()

        val parsed = extract_subject_bundle(text)
        assertEquals("<p>Attached</p>", parsed.body)
        assertTrue(InboundAttachmentKeyStore.register_sealed_manifest(item, parsed.attachment_manifest))

        val first = InboundAttachmentKeyStore.entry(item, 0)!!
        assertTrue(first.sealed)
        assertEquals("figures.txt", first.filename)
        assertEquals("application/octet-stream", first.content_type)
        assertEquals(payload.size.toLong(), first.size)
        assertEquals(sha256_hex(payload), first.sha256)
        assertFalse(first.is_inline)
        val second = InboundAttachmentKeyStore.entry(item, 1)!!
        assertEquals("cid-logo", second.content_id)
        assertTrue(second.is_inline)

        assertArrayEquals(payload, open(seal(payload, first_key, MailRepository.attachment_data_aad(0))))
        assertArrayEquals(image, open(seal(image, second_key, MailRepository.attachment_data_aad(1)), seq = 1))
        try {
            open(seal(image, first_key, MailRepository.attachment_data_aad(0)))
            fail("expected AttachmentIntegrityException")
        } catch (_: AttachmentIntegrityException) {
        }
    }

    @Test
    fun a_seeded_plan_repeats_its_keys_until_the_contents_change() {
        val seed = ByteArray(32) { 5 }
        val files = listOf(outgoing(payload, "a.txt"), outgoing(payload, "a.txt"))
        val edited = listOf(outgoing(byteArrayOf(9), "a.txt"), outgoing(payload, "a.txt"))

        val first = plan_sealed_attachments(files, ::java_decode, sent_file_seed = seed)!!
        val second = plan_sealed_attachments(files, ::java_decode, sent_file_seed = seed)!!
        val third = plan_sealed_attachments(edited, ::java_decode, sent_file_seed = seed)!!

        assertEquals(first.manifest.toString(), second.manifest.toString())
        assertArrayEquals(first.key_for(0), second.key_for(0))
        assertFalse(first.key_for(0).contentEquals(first.key_for(1)))
        assertFalse(first.key_for(0).contentEquals(third.key_for(0)))
        assertArrayEquals(first.key_for(1), third.key_for(1))
    }

    @Test
    fun wiping_a_plan_clears_its_keys_but_keeps_handed_out_copies() {
        val plan = plan_sealed_attachments(listOf(outgoing(payload, "figures.txt")), ::java_decode)!!
        val copy = plan.key_for(0)

        plan.wipe()

        assertTrue(plan.session_keys[0].all { it == 0.toByte() })
        assertFalse(copy.all { it == 0.toByte() })
    }

    @Test
    fun a_bundle_without_attachments_writes_an_empty_list() {
        assertNull(plan_sealed_attachments(emptyList(), ::java_decode))

        val text = build_subject_bundle_text("Hi", "<p>Hi</p>", null, null)
        val empty = build_subject_bundle_text("Hi", "<p>Hi</p>", null, JSONArray())

        assertEquals(text, empty)
        val payload = JSONObject(text.removePrefix(ASTER_SUBJECT_BUNDLE_PREFIX))
        assertFalse(payload.has("details"))
        assertEquals(0, payload.getJSONArray("attachment_manifest").length())
        assertEquals(0, extract_subject_bundle(text).attachment_manifest?.length())
    }

    @Test
    fun an_empty_list_keeps_every_attachment_row_out() {
        assertTrue(InboundAttachmentKeyStore.register_sealed_manifest(item, JSONArray()))

        assertTrue(InboundAttachmentKeyStore.is_sealed(item))
        assertFalse(InboundAttachmentKeyStore.is_row_listed(item, 0))
        assertTrue(InboundAttachmentKeyStore.listed_entries(item).isEmpty())
        InboundAttachmentKeyStore.register(item, 0, b64(sealed_key))
        assertNull(InboundAttachmentKeyStore.key(item, 0))
        try {
            open(seal(payload, sealed_key), session_key = b64(sealed_key))
            fail("expected AttachmentKeyUnavailableException")
        } catch (_: AttachmentKeyUnavailableException) {
        }
    }

    @Test
    fun details_without_a_list_keep_the_older_path() {
        val details = build_sealed_details("Me", listOf("you@astermail.org"), emptyList())
        val older = ASTER_SUBJECT_BUNDLE_PREFIX + JSONObject()
            .put("s", "Hi")
            .put("b", "<p>Hi</p>")
            .put("details", serialize_sealed_details(details))
            .toString()
        val bundle = extract_subject_bundle(older)

        assertNotNull(bundle.details)
        assertNull(bundle.attachment_manifest)
        assertFalse(InboundAttachmentKeyStore.register_sealed_manifest(item, bundle.attachment_manifest))
        assertFalse(InboundAttachmentKeyStore.is_sealed(item))
        assertTrue(InboundAttachmentKeyStore.is_row_listed(item, 0))
    }
}
