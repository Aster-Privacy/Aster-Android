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

package org.astermail.android.crypto

import java.security.MessageDigest
import java.util.Base64
import org.astermail.android.storage.SessionKeyStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PreferenceRecordTest {
    private val owner = "00112233-4455-6677-8899-aabbccddeeff"
    private val key = MessageDigest.getInstance("SHA-256").digest("ik-1astermail-preferences-v1".toByteArray())
    private val iv = ByteArray(12) { 7 }
    private val data = """{"calendar_v3_only":true}""".toByteArray()
    private val fixture = "QVNURVJQMDKXP+m1FFtjkVdACJgddX+EZsOKPI+PTDaMziE8a6ikBwLV3ovUdjH/8g=="
    private val ciphertext = Base64.getDecoder().decode(fixture)
    private val store = SessionKeyStore(null).apply { put_user_id(owner) }

    @Test
    fun matches_desktop_and_web() {
        val record = PreferenceRecord(store)
        assertArrayEquals(ciphertext, PreferenceRecord.seal(key, iv, data, owner, 7))
        assertArrayEquals(data, record.open(ciphertext, iv, 7, listOf("ik-1")))
        assertEquals(7, record.revision(fixture, 7))
        assertThrows(IllegalArgumentException::class.java) { record.revision(fixture, null) }
        assertThrows(IllegalArgumentException::class.java) { record.revision(fixture, 0) }
        assertThrows(ArithmeticException::class.java) { record.next(key, iv, data, Int.MAX_VALUE) }
        assertNull(record.open(ciphertext, iv, 8, listOf("ik-1")))
        assertNull(record.open(ciphertext.drop(8).toByteArray(), iv, 7, listOf("ik-1")))
        store.put_user_id("other")
        assertNull(PreferenceRecord(store).open(ciphertext, iv, 7, listOf("ik-1")))
        assertFalse(store.requires_preference_revision())
    }

    @Test
    fun only_the_preferences_context_can_read_account_records() {
        val root = ByteArray(32) { it.toByte() }
        store.put_account_keks(AccountKey.derive_context_keks(root), store.account_kek_generation())
        val record = PreferenceRecord(store)
        fun sealed(context: String): ByteArray =
            PreferenceRecord.seal(AccountKey.derive_context_key(root, context), iv, data, owner, 7)
        assertArrayEquals(data, record.open(sealed(AccountDataWriter.PREFERENCES_CONTEXT), iv, 7, emptyList()))
        assertNull(record.open(sealed(AccountDataWriter.DRAFT_CONTEXT), iv, 7, emptyList()))
    }

    @Test
    fun remembers_only_this_accounts_authenticated_copy() {
        val record = PreferenceRecord(store)
        assertNull(record.revision("YWJj", 1))
        record.accept(ciphertext, 7)
        record.accept(ciphertext, 7)
        assertThrows(IllegalStateException::class.java) { record.revision("YWJj", 9) }
        assertThrows(IllegalStateException::class.java) { record.revision(null, null) }
        val other = PreferenceRecord.seal(key, ByteArray(12) { 8 }, data, owner, 7)
        assertThrows(IllegalStateException::class.java) { record.accept(other, 7) }
        val next = record.next(key, ByteArray(12) { 9 }, data, 7)
        assertArrayEquals(data, record.open(next, ByteArray(12) { 9 }, 8, listOf("ik-1")))
        record.accept(next, 8)
        assertThrows(IllegalStateException::class.java) { record.accept(ciphertext, 7) }
        store.clear()
        store.put_user_id("other")
        assertFalse(store.requires_preference_revision())
        store.put_user_id(owner)
        assertTrue(store.requires_preference_revision())
        assertThrows(IllegalStateException::class.java) { record.accept(next, 8) }
        PreferenceRecord(store).accept(next, 8)
    }
}
