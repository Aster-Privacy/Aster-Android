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

import kotlinx.coroutines.runBlocking
import org.astermail.android.crypto.PgpDecryptor
import org.astermail.android.crypto.PgpEncryptor
import org.astermail.android.crypto.PgpKeyGenerator
import org.astermail.android.ui.mail.MessageAttachment
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DecryptedMimeRetentionTest {

    @After
    fun reset() {
        DecryptedMimeAttachments.clear()
    }

    private fun part(name: String) = MimeAttachmentPart(
        filename = name,
        content_type = "application/pdf",
        content_id = null,
        is_inline = false,
        data = byteArrayOf(1, 2, 3),
    )

    private fun server_row(id: String, name: String, type: String, size: Long) = MessageAttachment(
        id = id,
        filename = name,
        content_type = type,
        size_bytes = size,
    )

    private fun fill_with_other_messages() {
        repeat(60) { DecryptedMimeAttachments.put("other-$it", listOf(part("other.pdf"))) }
    }

    @Test
    fun an_older_message_still_lists_its_attachments() {
        DecryptedMimeAttachments.put("first", listOf(part("invoice.pdf")))

        fill_with_other_messages()

        assertTrue(DecryptedMimeAttachments.has("first"))
        assertEquals(listOf("invoice.pdf"), DecryptedMimeAttachments.attachments_for("first").map { it.filename })
    }

    @Test
    fun an_older_message_is_read_again_when_a_file_is_opened() = runBlocking {
        DecryptedMimeAttachments.put("first", listOf(part("invoice.pdf")))
        val id = DecryptedMimeAttachments.attachments_for("first").single().id
        fill_with_other_messages()
        assertNull(DecryptedMimeAttachments.bytes_for(id))
        val restored = mutableListOf<String>()

        val loaded = DecryptedMimeAttachments.load(id) { mail_item_id ->
            restored.add(mail_item_id)
            DecryptedMimeAttachments.put(mail_item_id, listOf(part("invoice.pdf")))
        }

        assertEquals(listOf("first"), restored)
        assertArrayEquals(byteArrayOf(1, 2, 3), loaded!!.second)
        assertEquals("invoice.pdf", loaded.first.filename)
    }

    @Test
    fun a_held_file_is_returned_without_reading_the_message_again() = runBlocking {
        DecryptedMimeAttachments.put("first", listOf(part("invoice.pdf")))
        val id = DecryptedMimeAttachments.attachments_for("first").single().id

        val loaded = DecryptedMimeAttachments.load(id) { error("not expected") }

        assertArrayEquals(byteArrayOf(1, 2, 3), loaded!!.second)
    }

    @Test
    fun wrapper_rows_are_hidden_once_the_content_is_readable() {
        DecryptedMimeAttachments.put("first", listOf(part("invoice.pdf")))
        val server = listOf(
            server_row("a", "version.txt", "application/pgp-encrypted", 11),
            server_row("b", "encrypted.asc", "application/octet-stream", 900),
            server_row("c", "kept.txt", "text/plain", 5),
        )

        val merged = DecryptedMimeAttachments.merge_into("first", server)

        assertEquals(listOf("kept.txt", "invoice.pdf"), merged.map { it.filename })
    }

    @Test
    fun wrapper_rows_stay_when_nothing_was_read() {
        val server = listOf(server_row("b", "encrypted.asc", "application/octet-stream", 900))

        assertEquals(server, DecryptedMimeAttachments.merge_into("first", server))
    }

    @Test
    fun keeps_bytes_that_are_not_utf8() {
        val passphrase = "throwaway test key".toCharArray()
        val key = PgpKeyGenerator.generate("Test Key", "test-key@example.invalid", passphrase)
        val content = byteArrayOf(0x63, 0x61, 0x66, 0xe9.toByte(), 0x0d, 0x0a, 0x6f, 0x6b)
        val head = (
            "Content-Type: multipart/mixed; boundary=\"b\"\r\n\r\n" +
                "--b\r\nContent-Type: text/plain\r\n\r\nbody\r\n" +
                "--b\r\nContent-Type: text/plain; charset=iso-8859-1\r\n" +
                "Content-Transfer-Encoding: 8bit\r\n" +
                "Content-Disposition: attachment; filename=\"latin.txt\"\r\n\r\n"
            ).toByteArray(Charsets.UTF_8)
        val inner = head + content + "\r\n--b--\r\n".toByteArray(Charsets.UTF_8)
        val armored = PgpEncryptor.encrypt_bytes_to_keys(inner, listOf(key.armored_public_key))!!

        val result = PgpDecryptor.decrypt_with_status(armored, key.armored_private_key, passphrase, null)
        DecryptedMimeAttachments.keep_from_plaintext("latin", result.plaintext!!, result.plaintext_bytes)

        val id = DecryptedMimeAttachments.attachments_for("latin").single().id
        assertArrayEquals(content, DecryptedMimeAttachments.bytes_for(id))
    }

    @Test
    fun wrapper_rows_are_hidden_after_a_text_only_message_is_read() {
        val server = listOf(
            server_row("a", "version.txt", "application/pgp-encrypted", 11),
            server_row("b", "encrypted.asc", "application/octet-stream", 900),
        )
        DecryptedMimeAttachments.keep_from_plaintext(
            "text-only",
            "Content-Type: text/plain; charset=utf-8\r\n\r\nhello\r\n",
        )

        assertEquals(emptyList<MessageAttachment>(), DecryptedMimeAttachments.merge_into("text-only", server))
    }

    @Test
    fun a_list_shown_before_the_body_was_read_picks_up_the_inner_files() {
        val wrappers = listOf(
            server_row("a", "version.txt", "application/pgp-encrypted", 11),
            server_row("b", "encrypted.asc", "application/octet-stream", 900),
        )
        val untouched = listOf(server_row("c", "notes.txt", "text/plain", 5))
        val shown = mapOf("late" to wrappers, "other" to untouched)
        DecryptedMimeAttachments.put("late", listOf(part("report.pdf"), part("photo.png")))

        val next = DecryptedMimeAttachments.reconcile(shown, listOf("late", "other"))

        assertEquals(listOf("report.pdf", "photo.png"), next["late"]!!.map { it.filename })
        assertTrue(next["late"]!!.all { DecryptedMimeAttachments.is_local(it.id) })
        assertEquals(untouched, next["other"])
    }
}
