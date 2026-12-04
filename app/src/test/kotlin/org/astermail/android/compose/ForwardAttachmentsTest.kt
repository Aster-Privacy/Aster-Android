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

package org.astermail.android.compose

import org.astermail.android.ui.compose.is_embedded_in_quote
import org.astermail.android.ui.compose.plan_forward_attachments
import org.astermail.android.ui.mail.MessageAttachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForwardAttachmentsTest {

    private fun attachment(
        id: String,
        size: Long = 100L,
        content_id: String? = null,
        name: String = "$id.pdf",
    ) = MessageAttachment(
        id = id,
        filename = name,
        content_type = "application/pdf",
        size_bytes = size,
        content_id = content_id,
    )

    private fun plan(
        listed: List<MessageAttachment>,
        references: Set<String> = emptySet(),
        existing_count: Int = 0,
        existing_bytes: Long = 0L,
        max_count: Int = 50,
        max_file: Long = 1000L,
        max_total: Long = 1000L,
    ) = plan_forward_attachments(
        listed = listed,
        inline_references = references,
        existing_count = existing_count,
        existing_bytes = existing_bytes,
        max_count = max_count,
        max_file_bytes = max_file,
        max_total_bytes = max_total,
    )

    @Test
    fun carries_every_listed_attachment_within_limits() {
        val result = plan(listOf(attachment("a"), attachment("b")))
        assertEquals(listOf("a", "b"), result.carried.map { it.id })
        assertEquals(emptyList<String>(), result.dropped)
    }

    @Test
    fun skips_attachments_shown_inline_in_the_body() {
        val result = plan(
            listOf(attachment("a", content_id = "<logo@x>"), attachment("b")),
            references = setOf("logo@x"),
        )
        assertEquals(listOf("b"), result.carried.map { it.id })
        assertEquals(emptyList<String>(), result.dropped)
    }

    @Test
    fun drops_a_file_over_the_per_file_limit() {
        val result = plan(listOf(attachment("big", size = 2000L), attachment("ok")))
        assertEquals(listOf("ok"), result.carried.map { it.id })
        assertEquals(listOf("big.pdf"), result.dropped)
    }

    @Test
    fun drops_files_that_would_pass_the_total_limit() {
        val result = plan(
            listOf(attachment("a", 600L), attachment("b", 600L), attachment("c", 300L)),
            existing_bytes = 100L,
        )
        assertEquals(listOf("a", "c"), result.carried.map { it.id })
        assertEquals(listOf("b.pdf"), result.dropped)
    }

    @Test
    fun drops_files_past_the_count_limit() {
        val result = plan(
            listOf(attachment("a"), attachment("b"), attachment("c")),
            existing_count = 1,
            max_count = 3,
        )
        assertEquals(listOf("a", "b"), result.carried.map { it.id })
        assertEquals(listOf("c.pdf"), result.dropped)
    }

    @Test
    fun recognizes_an_image_the_quote_already_embeds() {
        val bytes = byteArrayOf(1, 2, 3, 4)
        val quote = "<p>Hi</p><img src=\"data:image/png;base64,AQIDBA==\">"
        assertTrue(is_embedded_in_quote("image/png", "<pasted@x>", bytes, quote))
    }

    @Test
    fun keeps_images_the_quote_does_not_embed() {
        val bytes = byteArrayOf(1, 2, 3, 4)
        val quote = "<p>Hi</p><img src=\"data:image/png;base64,AQIDBA==\">"
        assertFalse(is_embedded_in_quote("image/png", "pasted@x", byteArrayOf(9, 9, 9), quote))
        assertFalse(is_embedded_in_quote("image/png", null, bytes, quote))
        assertFalse(is_embedded_in_quote("application/pdf", "pasted@x", bytes, quote))
        assertFalse(is_embedded_in_quote("image/png", "pasted@x", byteArrayOf(1, 2, 3), quote))
        assertFalse(is_embedded_in_quote("image/png", "pasted@x", bytes, "<p>Hi</p>"))
        assertFalse(is_embedded_in_quote("image/png", "pasted@x", byteArrayOf(), quote))
    }
}
