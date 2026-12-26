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

package org.astermail.android.ui.mail

import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkAll
import org.astermail.android.mail.DecryptedMimeAttachments
import org.astermail.android.mail.InboundAttachmentKeyStore
import org.astermail.android.mail.MailRepository
import org.astermail.android.mail.MimeAttachmentPart
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class InlineImageOwnershipTest {

    private val sealed_id = "item-sealed"
    private val sibling_id = "item-sibling"
    private val legacy_id = "item-legacy"
    private val body = """<img src="cid:logo">"""

    @Before
    fun setup() {
        InboundAttachmentKeyStore.attach_seal_marks(null, null)
        InboundAttachmentKeyStore.clear()
        DecryptedMimeAttachments.clear()
        inline_images_memo.clear()
        mockkObject(MailRepository.Companion)
        every {
            MailRepository.decrypt_attachment_bytes(any(), any(), any(), any(), any())
        } answers { ByteArray(firstArg<String>().length) }
    }

    @After
    fun teardown() {
        unmockkAll()
        InboundAttachmentKeyStore.clear()
        DecryptedMimeAttachments.clear()
        inline_images_memo.clear()
    }

    private fun seal(mail_item_id: String, vararg seqs: Int) {
        val manifest = JSONArray()
        seqs.forEach { seq ->
            manifest.put(
                JSONObject()
                    .put("seq", seq)
                    .put("key", "c2VhbGVk")
                    .put("filename", "logo.png")
                    .put("content_type", "image/png")
                    .put("content_id", "logo"),
            )
        }
        assertTrue(InboundAttachmentKeyStore.register_sealed_manifest(mail_item_id, manifest))
    }

    private fun row(
        id: String,
        owner: String?,
        seq: Int?,
        content_id: String? = "logo",
        data: String = "abcd",
    ) = MessageAttachment(
        id = id,
        filename = "$id.png",
        content_type = "image/png",
        size_bytes = data.length.toLong(),
        encrypted_data = data,
        data_nonce = "nonce",
        session_key = "key",
        content_id = content_id,
        mail_item_id = owner,
        seq_num = seq,
    )

    private fun local_parts(owner: String): List<MessageAttachment> {
        DecryptedMimeAttachments.put(
            owner,
            listOf(MimeAttachmentPart("logo.png", "image/png", "logo", true, ByteArray(6))),
        )
        return DecryptedMimeAttachments.attachments_for(owner)
    }

    @Test
    fun sealed_message_without_its_own_image_row_ignores_a_sibling_with_the_same_content_id() {
        seal(sealed_id, 0)
        val sibling = row("sib-1", sibling_id, 0)

        val out = inline_image_sources(body, sealed_id, emptyList(), listOf(sibling))

        assertTrue("a sealed message must not show another message's image: $out", out.isEmpty())
    }

    @Test
    fun sealed_message_whose_own_row_fails_to_open_does_not_fall_back_to_a_sibling() {
        seal(sealed_id, 0)
        every {
            MailRepository.decrypt_attachment_bytes(any(), any(), any(), sealed_id, any())
        } throws IllegalStateException("integrity")
        val own = row("own-1", sealed_id, 0)
        val sibling = row("sib-1", sibling_id, 0, data = "abcdefgh")

        val out = inline_image_sources(body, sealed_id, listOf(own), listOf(own, sibling))

        assertTrue("a sealed message must not show another message's image: $out", out.isEmpty())
    }

    @Test
    fun sealed_message_still_resolves_its_own_listed_row() {
        seal(sealed_id, 0)
        val own = row("own-1", sealed_id, 0)
        val sibling = row("sib-1", sibling_id, 0, data = "abcdefgh")

        val out = inline_image_sources(body, sealed_id, listOf(own), listOf(own, sibling))

        val src = out.getValue("logo")
        assertEquals(4, InlineImageStore.entry_for_source(src)?.bytes?.size)
    }

    @Test
    fun sealed_message_refuses_its_own_row_when_the_seq_is_not_in_the_sealed_list() {
        seal(sealed_id, 0)
        val unlisted = row("own-9", sealed_id, 9)

        val out = inline_image_sources(body, sealed_id, listOf(unlisted), emptyList())

        assertTrue(out.isEmpty())
    }

    @Test
    fun sealed_message_refuses_a_row_whose_owner_id_differs_only_by_case() {
        seal(sealed_id, 0)
        val variant = row("own-1", sealed_id.uppercase(), 0)

        val out = inline_image_sources(body, sealed_id, listOf(variant), emptyList())

        assertTrue(out.isEmpty())
    }

    @Test
    fun local_part_owned_by_another_message_is_refused() {
        seal(sealed_id, 0)
        val foreign = local_parts(sibling_id)
        val relabeled = foreign.map { it.copy(mail_item_id = sealed_id) }

        val out = inline_image_sources(body, sealed_id, relabeled, foreign)

        assertTrue("a local part from another message must not be shown: $out", out.isEmpty())
    }

    @Test
    fun local_part_owned_by_another_message_is_refused_for_an_unsealed_message() {
        val foreign = local_parts(sibling_id).map { it.copy(mail_item_id = legacy_id) }

        val candidates = inline_image_candidates(legacy_id, foreign, emptyList(), sealed = false)

        assertTrue(candidates.isEmpty())
    }

    @Test
    fun sealed_message_resolves_its_own_listed_local_part() {
        seal(sealed_id, 0)
        val own = local_parts(sealed_id)

        val out = inline_image_sources(body, sealed_id, own, own)

        val src = out.getValue("logo")
        assertEquals(6, InlineImageStore.entry_for_source(src)?.bytes?.size)
    }

    @Test
    fun unsealed_legacy_thread_still_resolves_a_quoted_image_from_a_sibling() {
        val own = row("legacy-1", legacy_id, 0, content_id = "reply_logo")
        val sibling = row("sib-1", sibling_id, 0)

        val out = inline_image_sources(body, legacy_id, listOf(own), listOf(own, sibling))

        val src = out.getValue("logo")
        assertEquals(4, InlineImageStore.entry_for_source(src)?.bytes?.size)
    }

    @Test
    fun unsealed_legacy_message_keeps_its_own_row_ahead_of_a_sibling() {
        val own = row("legacy-1", legacy_id, 0)
        val sibling = row("sib-1", sibling_id, 0, data = "abcdefgh")

        val out = inline_image_sources(body, legacy_id, listOf(own), listOf(own, sibling))

        assertEquals(4, InlineImageStore.entry_for_source(out.getValue("logo"))?.bytes?.size)
    }

    @Test
    fun memo_does_not_seed_a_sealed_message_from_a_result_built_without_the_seal() {
        inline_images_memo.put(sealed_id, body, mapOf("logo" to "https://mail-content.invalid/x"), sealed = false)

        assertNull(inline_images_memo.get(sealed_id, body, sealed_known = true))
    }

    @Test
    fun memo_drops_an_older_result_when_a_newer_one_is_empty() {
        inline_images_memo.put(sealed_id, body, mapOf("logo" to "https://mail-content.invalid/x"), sealed = false)
        inline_images_memo.put(sealed_id, body, emptyMap(), sealed = true)

        assertNull(inline_images_memo.get(sealed_id, body))
    }

    @Test
    fun a_signed_message_shows_inline_images_from_its_own_parts_only() {
        DecryptedMimeAttachments.put(
            legacy_id,
            listOf(MimeAttachmentPart("logo.png", "image/png", "logo", true, byteArrayOf(1, 2, 3))),
        )
        DecryptedMimeAttachments.set_signed_parts_only(legacy_id, true)
        val stored_row = MessageAttachment(
            id = "row-1",
            filename = "other.png",
            content_type = "image/png",
            size_bytes = 3,
            content_id = "logo",
        )
        val merged = DecryptedMimeAttachments.merge_into(legacy_id, listOf(stored_row))

        val candidates = inline_image_candidates(legacy_id, merged, listOf(stored_row), sealed = false)

        assertEquals(2, merged.size)
        assertEquals(DecryptedMimeAttachments.attachments_for(legacy_id), candidates)
    }
}
