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

import org.astermail.android.ui.mail.MessageAttachment
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test

class HeldAttachmentRowsTest {

    private val message = "open-message"

    private fun row(id: String, seq: Int?, owner: String? = message) = MessageAttachment(
        id = id,
        filename = "$id.bin",
        content_type = "application/octet-stream",
        size_bytes = 4,
        encrypted_data = "AAAA",
        data_nonce = "AAAA",
        mail_item_id = owner,
        seq_num = seq,
    )

    @Before
    fun setup() {
        InboundAttachmentKeyStore.attach_seal_marks(null, null)
        InboundAttachmentKeyStore.clear()
    }

    @After
    fun teardown() {
        InboundAttachmentKeyStore.attach_seal_marks(null, null)
        InboundAttachmentKeyStore.clear()
    }

    @Test
    fun a_held_row_missing_from_the_list_leaves_once_the_list_arrives() {
        val held = mapOf(message to listOf(row("listed", 0), row("injected", 99)))
        InboundAttachmentKeyStore.register_sealed_manifest(
            message,
            JSONArray().put(JSONObject().put("seq", 0).put("key", "a2V5")),
        )

        val shown = drop_unlisted_attachments(held, setOf(message))

        assertEquals(listOf("listed"), shown[message].orEmpty().map { it.id })
    }

    @Test
    fun a_held_row_without_a_seq_or_naming_another_message_leaves() {
        val held = mapOf(message to listOf(row("no-seq", null), row("other", 0, owner = "other-message")))
        InboundAttachmentKeyStore.register_sealed_manifest(
            message,
            JSONArray().put(JSONObject().put("seq", 0).put("key", "a2V5")),
        )

        val shown = drop_unlisted_attachments(held, setOf(message))

        assertEquals(emptyList<String>(), shown[message].orEmpty().map { it.id })
    }

    @Test
    fun files_read_from_the_decrypted_body_stay() {
        DecryptedMimeAttachments.put(
            message,
            listOf(MimeAttachmentPart("a.pdf", "application/pdf", null, false, "data".toByteArray())),
        )
        val local = DecryptedMimeAttachments.attachments_for(message)
        val held = mapOf(message to local)
        InboundAttachmentKeyStore.register_sealed_manifest(message, JSONArray())

        val shown = drop_unlisted_attachments(held, setOf(message))
        DecryptedMimeAttachments.clear()

        assertEquals(local, shown[message])
    }

    @Test
    fun rows_stay_until_a_list_is_known() {
        val held = mapOf(message to listOf(row("pending", 99)))

        assertSame(held, drop_unlisted_attachments(held, setOf(message)))
    }

    @Test
    fun other_messages_in_the_thread_are_left_alone() {
        val held = mapOf("elsewhere" to listOf(row("kept", 5, owner = "elsewhere")))
        InboundAttachmentKeyStore.register_sealed_manifest("elsewhere", JSONArray())

        assertSame(held, drop_unlisted_attachments(held, setOf(message)))
    }
}
