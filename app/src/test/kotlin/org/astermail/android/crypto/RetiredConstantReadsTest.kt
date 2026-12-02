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

package org.astermail.android.crypto

import java.util.Base64
import org.astermail.android.mail.readable_identity_keys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RetiredConstantReadsTest {

    private val real_key = ByteArray(32) { (it + 9).toByte() }
    private val real_encoded = Base64.getEncoder().encodeToString(real_key)

    @Test
    fun `the fallback list drops every constant once they are retired`() {
        val retired = StorageWriteKey.with_public_fallback(listOf(real_encoded), true)

        assertEquals(listOf(real_encoded), retired)
        val open = StorageWriteKey.with_public_fallback(listOf(real_encoded), false)
        assertTrue(open.size > 1)
    }

    @Test
    fun `a value sealed under a constant does not open after retirement`() {
        val constant = StorageWriteKey.public_mail_kek_raws().first()
        var noted = 0

        val opened = StorageWriteKey.open_with_decrypt_keks(listOf(real_encoded), true, { noted += 1 }) { key ->
            if (key.contentEquals(constant)) byteArrayOf(1) else null
        }

        assertNull(opened)
        assertEquals(0, noted)
        val before = StorageWriteKey.open_with_decrypt_keks(listOf(real_encoded), false, { noted += 1 }) { key ->
            if (key.contentEquals(constant)) byteArrayOf(1) else null
        }
        assertTrue(before != null)
        assertEquals(1, noted)
    }

    @Test
    fun `lookup keys leave out the constants once they are retired`() {
        val retired = StorageWriteKey.lookup_keys(real_key.copyOf(), emptyList(), true)

        assertTrue(retired.none(StorageWriteKey::is_public_mail_kek))
        assertEquals(1, retired.size)
        val open = StorageWriteKey.lookup_keys(real_key.copyOf(), emptyList(), false)
        assertTrue(open.any(StorageWriteKey::is_public_mail_kek))
    }

    @Test
    fun `placeholder identity keys stop deriving read keys once retired`() {
        val keys = listOf("secret-identity", "", "undefined", "null", " NULL ")

        assertEquals(listOf("secret-identity"), readable_identity_keys(keys, true))
        assertEquals(keys, readable_identity_keys(keys, false))
    }
}
