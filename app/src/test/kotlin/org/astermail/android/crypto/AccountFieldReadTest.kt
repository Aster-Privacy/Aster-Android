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

import io.mockk.every
import io.mockk.mockk
import java.security.SecureRandom
import org.astermail.android.storage.SessionKeyStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AccountFieldReadTest {
    private val store = mockk<SessionKeyStore>(relaxed = true) {
        every { get_user_id() } returns "owner"
    }
    private val random = SecureRandom()
    private val key = ByteArray(32).also(random::nextBytes)
    private val nonce = ByteArray(12).also(random::nextBytes)
    private val value = "news".toByteArray()

    @Test
    fun the_alias_purpose_and_record_must_match() {
        val aad = "aster-field-v2|kind=alias|field=local_part|record=owner/a".toByteArray()
        val data = AesGcm.encrypt(key, nonce, value, aad)
        val row = AccountFieldRead(store, "a")
        assertArrayEquals(value, row.open(AccountField.LOCAL_PART, key, nonce, data))
        assertThrows(Exception::class.java) { row.open(AccountField.DISPLAY_NAME, key, nonce, data) }
        assertThrows(Exception::class.java) {
            AccountFieldRead(store, "b").open(AccountField.LOCAL_PART, key, nonce, data)
        }
    }

    @Test
    fun switching_away_and_back_discards_the_result() {
        every { store.account_session_epoch() } returnsMany listOf(1L, 1L, 3L)
        val row = AccountFieldRead(store, "a")
        val data = AesGcm.encrypt(key, nonce, value)
        assertThrows(IllegalStateException::class.java) { row.open(AccountField.LOCAL_PART, key, nonce, data) }
    }

    @Test
    fun a_resealed_alias_requires_the_expected_context() {
        val aad = "aster-resealed-field-v2:ASTERR02".toByteArray()
        val data = "ASTERR02".toByteArray() + AesGcm.encrypt(key, nonce, value, aad)
        val row = AccountFieldRead(store, "a")
        assertArrayEquals(value, row.open(AccountField.DISPLAY_NAME, key, nonce, data))
        data[data.lastIndex] = (data.last().toInt() xor 1).toByte()
        assertThrows(Exception::class.java) { row.open(AccountField.DISPLAY_NAME, key, nonce, data) }
    }
}
