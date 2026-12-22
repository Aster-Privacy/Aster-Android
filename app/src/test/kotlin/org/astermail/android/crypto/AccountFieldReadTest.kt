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
import org.astermail.android.crypto.storage_rotation.gcm_open
import org.astermail.android.mail.LevelTwoEnvelope
import org.astermail.android.storage.SessionKeyStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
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

    private fun resealed(with: ByteArray = key): ByteArray =
        "ASTERR02".toByteArray() +
            AesGcm.encrypt(with, nonce, value, "aster-resealed-field-v2:ASTERR02".toByteArray())

    @Test
    fun a_stored_row_opens_in_both_formats() {
        assertArrayEquals(value, AccountFieldRead.open_stored(key, nonce, AesGcm.encrypt(key, nonce, value)))
        assertArrayEquals(value, AccountFieldRead.open_stored(key, nonce, resealed()))
    }

    @Test
    fun a_resealed_row_needs_its_marker_its_key_and_a_full_tag() {
        val row = resealed()
        assertThrows(Exception::class.java) {
            AccountFieldRead.open_stored(key, nonce, row.copyOfRange(8, row.size))
        }
        assertThrows(Exception::class.java) { AccountFieldRead.open_stored(ByteArray(32), nonce, row) }
        assertThrows(Exception::class.java) { AccountFieldRead.open_stored(key, nonce, row.copyOf(23)) }
    }

    @Test
    fun a_resealed_row_never_opens_under_a_shared_key() {
        val shared = StorageWriteKey.public_mail_kek_raws().first()
        assertThrows(IllegalArgumentException::class.java) {
            AccountFieldRead.open_stored(shared, nonce, resealed(shared))
        }
    }

    @Test
    fun the_storage_reseal_reads_resealed_rows() {
        assertArrayEquals(value, gcm_open(key, resealed(), nonce))
        assertNull(gcm_open(key, resealed(), nonce, "other".toByteArray()))
    }

    @Test
    fun a_resealed_mail_envelope_opens() {
        val encoder = java.util.Base64.getEncoder()
        val marker = ByteArray(LevelTwoEnvelope.META_MARKER_LENGTH).also(random::nextBytes)
        val sealed = "ASTERR02".toByteArray() +
            AesGcm.encrypt(key, marker, value, "aster-resealed-field-v2:ASTERR02".toByteArray())
        assertArrayEquals(value, LevelTwoEnvelope.open_raw_b64(encoder.encodeToString(sealed), marker, listOf(key)))
    }

    @Test
    fun a_row_opened_with_its_binding_is_written_back_with_it() {
        val aad = "aster-field-v2|kind=contact|field=data|record=owner/bound-row".toByteArray()
        val data = AesGcm.encrypt(key, nonce, value, aad)
        AccountFieldRead(store, "bound-row").open(AccountField.DATA, key, nonce, data)
        val written = AccountFieldRead.seal(store, AccountField.DATA, "bound-row", key, nonce, value)
        assertArrayEquals(value, AesGcm.decrypt(key, nonce, written, aad))
        assertThrows(Exception::class.java) { AesGcm.decrypt(key, nonce, written) }
    }

    @Test
    fun a_plain_row_is_written_back_plain() {
        AccountFieldRead(store, "plain-row").open(AccountField.DATA, key, nonce, AesGcm.encrypt(key, nonce, value))
        val written = AccountFieldRead.seal(store, AccountField.DATA, "plain-row", key, nonce, value)
        assertArrayEquals(value, AesGcm.decrypt(key, nonce, written))
    }
}
