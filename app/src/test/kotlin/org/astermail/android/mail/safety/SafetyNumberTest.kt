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

package org.astermail.android.mail.safety

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyNumberTest {

    private fun bytes(value: Int, size: Int = 20) = ByteArray(size) { value.toByte() }

    @Test
    fun matches_web_vector_for_alice_and_bob() {
        assertEquals(
            listOf("12843", "20230", "68605", "60691", "72650", "40318", "91730", "31516", "89762", "50633", "89762", "68949"),
            SafetyNumber.compute(bytes(0x11), bytes(0x33)),
        )
    }

    @Test
    fun matches_web_vector_when_remote_key_changes() {
        assertEquals(
            listOf("02528", "47745", "63679", "41282", "11626", "05197", "91730", "31516", "89762", "50633", "89762", "68949"),
            SafetyNumber.compute(bytes(0x11), bytes(0x34)),
        )
    }

    @Test
    fun is_symmetric() {
        assertEquals(
            SafetyNumber.compute(bytes(0x11), bytes(0x33)),
            SafetyNumber.compute(bytes(0x33), bytes(0x11)),
        )
    }

    @Test
    fun produces_twelve_five_digit_groups() {
        val groups = SafetyNumber.compute(bytes(0x01, 32), bytes(0x02, 64))
        assertEquals(12, groups.size)
        groups.forEach {
            assertEquals(5, it.length)
            assertTrue(it.all(Char::isDigit))
        }
    }

    @Test
    fun refuses_short_fingerprint() {
        assertThrows(SafetyNumberInputException::class.java) {
            SafetyNumber.compute(bytes(0x11, 19), bytes(0x33))
        }
    }

    @Test
    fun refuses_long_fingerprint() {
        assertThrows(SafetyNumberInputException::class.java) {
            SafetyNumber.compute(bytes(0x11), bytes(0x33, 65))
        }
    }

    @Test
    fun encodes_party_with_domain_version_and_length() {
        val encoded = SafetyNumber.encode_party(bytes(0x11))
        val prefix = "aster-safety-number".toByteArray(Charsets.UTF_8)
        assertArrayEquals(prefix, encoded.copyOfRange(0, prefix.size))
        assertArrayEquals(byteArrayOf(0, 2, 20), encoded.copyOfRange(prefix.size, prefix.size + 3))
        assertEquals(prefix.size + 3 + 20, encoded.size)
    }

    @Test
    fun parses_hex_fingerprints() {
        assertArrayEquals(byteArrayOf(0x0a, 0xff.toByte()), SafetyNumber.hex_fingerprint_bytes("0A FF"))
        assertNull(SafetyNumber.hex_fingerprint_bytes("abc"))
        assertNull(SafetyNumber.hex_fingerprint_bytes("zz"))
        assertNull(SafetyNumber.hex_fingerprint_bytes(""))
        assertNull(SafetyNumber.hex_fingerprint_bytes(null))
    }
}
