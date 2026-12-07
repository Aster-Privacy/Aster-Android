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

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PgpMimeLeafShapesTest {

    private fun mixed(boundary: String, vararg parts: String): String =
        "Content-Type: multipart/mixed; boundary=\"$boundary\"\r\n\r\n" +
            parts.joinToString("") { "--$boundary\r\n$it\r\n" } +
            "--$boundary--\r\n"

    private val body_part = "Content-Type: text/plain; charset=utf-8\r\n\r\nBody text."

    @Test
    fun keeps_a_file_part_that_has_no_name_and_no_disposition() {
        val raw = mixed(
            "outer",
            body_part,
            "Content-Type: application/zip\r\nContent-Transfer-Encoding: base64\r\n\r\nUEsDBAo=",
        )

        val parts = MimeAttachmentExtractor.extract(raw)

        assertEquals(listOf("attachment.zip"), parts.map { it.filename })
        assertEquals(5, parts.single().data.size)
    }

    @Test
    fun keeps_unencoded_accented_text_as_utf8_bytes() {
        val content = "café naïve"
        val raw = mixed(
            "outer",
            body_part,
            "Content-Type: text/plain; charset=utf-8; name=\"accents.txt\"\r\n" +
                "Content-Transfer-Encoding: 8bit\r\n" +
                "Content-Disposition: attachment; filename=\"accents.txt\"\r\n\r\n" + content,
        )

        val parts = MimeAttachmentExtractor.extract(raw)

        assertArrayEquals(content.toByteArray(Charsets.UTF_8), parts.single().data)
    }

    @Test
    fun a_message_that_is_one_file_has_no_body_text() {
        val raw = "Content-Type: application/pdf; name=\"only.pdf\"\r\n" +
            "Content-Disposition: attachment; filename=\"only.pdf\"\r\n\r\nraw file contents"

        val parsed = MimeParser.parse(raw)

        assertEquals("", parsed.text)
        assertNull(parsed.html)
    }

    @Test
    fun a_message_that_is_one_attached_text_file_has_no_body_text() {
        val raw = "Content-Type: text/plain; charset=utf-8\r\n" +
            "Content-Disposition: attachment; filename=\"notes.txt\"\r\n\r\nfile contents"

        val parsed = MimeParser.parse(raw)

        assertEquals("", parsed.text)
        assertNull(parsed.html)
    }

    @Test
    fun reads_the_body_when_nested_boundaries_contain_spaces() {
        val raw = mixed(
            "part outer",
            "Content-Type: multipart/alternative; boundary=\"part inner\"\r\n\r\n" +
                "--part inner\r\nContent-Type: text/plain\r\n\r\nPlain body.\r\n" +
                "--part inner\r\nContent-Type: text/html\r\n\r\n<p>Rich body.</p>\r\n" +
                "--part inner--",
        )

        val parsed = MimeParser.parse(raw)

        assertEquals("<p>Rich body.</p>", parsed.html)
        assertEquals("Plain body.", parsed.text)
    }

    @Test
    fun keeps_the_final_line_break_that_belongs_to_a_file() {
        val raw = mixed(
            "outer",
            body_part,
            "Content-Type: text/plain\r\nContent-Disposition: attachment; filename=\"notes.txt\"\r\n\r\n" +
                "line one\r\nline two\r\n",
        )

        val parts = MimeAttachmentExtractor.extract(raw)

        assertArrayEquals("line one\r\nline two\r\n".toByteArray(Charsets.UTF_8), parts.single().data)
    }
}
