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

package org.astermail.android.mail_rules.sieve

import org.junit.Assert.assertEquals
import org.junit.Test

class RuleScriptTextTest {
    private fun read(bytes: ByteArray) = read_script(bytes.inputStream())

    @Test
    fun an_imported_file_loses_its_byte_order_mark_and_carriage_returns() {
        assertEquals(ImportedScript.Text("keep;\nstop;\n"), read("\uFEFFkeep;\r\nstop;\r".toByteArray()))
    }

    @Test
    fun an_imported_file_must_be_utf8_text_within_the_limit() {
        assertEquals(ImportedScript.Unreadable, read(byteArrayOf(0x6b, 0xff.toByte(), 0x65)))
        assertEquals(ImportedScript.Text("a".repeat(SieveLimits.SCRIPT_BYTES)), read(ByteArray(SieveLimits.SCRIPT_BYTES) { 'a'.code.toByte() }))
        assertEquals(ImportedScript.TooLarge, read(ByteArray(SieveLimits.SCRIPT_BYTES + 1) { 'a'.code.toByte() }))
    }

    @Test
    fun an_exported_script_uses_one_line_ending() {
        assertEquals("a\r\nb\r\nc", script_crlf("a\r\nb\nc"))
    }

    @Test
    fun a_line_is_found_by_its_number() {
        val source = "one\ntwo\n\nfour"
        assertEquals(0..3, script_line_range(source, 1))
        assertEquals(4..7, script_line_range(source, 2))
        assertEquals(8..8, script_line_range(source, 3))
        assertEquals(9..13, script_line_range(source, 4))
        assertEquals(9..13, script_line_range(source, 40))
        assertEquals(0..0, script_line_range("", 1))
    }
}
