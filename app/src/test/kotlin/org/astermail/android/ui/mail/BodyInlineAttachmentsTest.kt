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

import org.junit.Assert.assertEquals
import org.junit.Test

class BodyInlineAttachmentsTest {

    private val pasted_cid = "img_11111111-2222-3333-4444-555555555555@astermail.org"

    private val embedded_body = "<p>Hi</p><img alt=\"a\" src=\"data:image/png;base64,AAAA\">"

    private fun attachment(
        id: String,
        content_id: String? = null,
        filename: String = "$id.png",
        content_type: String = "image/png",
        is_unverified: Boolean = false,
    ) = MessageAttachment(
        id = id,
        filename = filename,
        content_type = content_type,
        size_bytes = 3,
        content_id = content_id,
        is_unverified = is_unverified,
    )

    private fun listed(
        attachments: List<MessageAttachment>,
        body_html: String?,
        sent: Boolean = false,
    ) = without_body_inline_attachments(attachments, body_html, sent).map { it.id }

    @Test
    fun hides_an_image_the_body_references_by_content_id() {
        val result = listed(
            listOf(attachment("a", "<$pasted_cid>"), attachment("b", filename = "report.pdf", content_type = "application/pdf")),
            "<img src=\"cid:$pasted_cid\">",
        )
        assertEquals(listOf("b"), result)
    }

    @Test
    fun hides_an_image_referenced_by_filename() {
        assertEquals(emptyList<String>(), listed(listOf(attachment("logo")), "<img src='cid:logo.png'>"))
    }

    @Test
    fun hides_a_pasted_image_from_a_sent_copy_that_embeds_it() {
        assertEquals(emptyList<String>(), listed(listOf(attachment("a", pasted_cid)), embedded_body, sent = true))
    }

    @Test
    fun keeps_a_generated_content_id_on_a_received_message_without_a_reference() {
        assertEquals(listOf("a"), listed(listOf(attachment("a", pasted_cid)), embedded_body))
    }

    @Test
    fun keeps_an_unreferenced_inline_file_in_a_sent_copy() {
        val result = listed(
            listOf(attachment("a", "photo@example.com"), attachment("b")),
            embedded_body,
            sent = true,
        )
        assertEquals(listOf("a", "b"), result)
    }

    @Test
    fun keeps_a_referenced_file_that_is_not_an_image() {
        val result = listed(
            listOf(attachment("a", "doc@example.com", "doc.pdf", "application/pdf")),
            "<img src=\"cid:doc@example.com\">",
        )
        assertEquals(listOf("a"), result)
    }

    @Test
    fun keeps_an_unverified_image() {
        val result = listed(
            listOf(attachment("a", pasted_cid, is_unverified = true)),
            "<img src=\"cid:$pasted_cid\">",
        )
        assertEquals(listOf("a"), result)
    }

    @Test
    fun keeps_everything_when_no_html_is_shown() {
        assertEquals(listOf("a"), listed(listOf(attachment("a", pasted_cid)), null, sent = true))
    }
}
