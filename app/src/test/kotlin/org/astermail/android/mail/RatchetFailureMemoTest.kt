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

import org.astermail.android.crypto.AesGcm
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RatchetFailureMemoTest {

    private var now = 1_000_000L
    private val memo = RatchetFailureMemo(clock = { now })

    @Test
    fun failure_that_is_not_an_authentication_failure_is_not_remembered() {
        memo.record("m1", authentication_failure = false, key_epoch = 3)
        assertFalse(memo.is_recent("m1", 3))
    }

    @Test
    fun authentication_failure_is_remembered_for_at_most_sixty_seconds() {
        memo.record("m1", authentication_failure = true, key_epoch = 3)
        now += 59_000
        assertTrue(memo.is_recent("m1", 3))
        now += 1_000
        assertFalse(memo.is_recent("m1", 3))
    }

    @Test
    fun authentication_failure_is_forgotten_when_the_keys_change() {
        memo.record("m1", authentication_failure = true, key_epoch = 3)
        assertFalse(memo.is_recent("m1", 4))
    }

    @Test
    fun later_non_authentication_failure_replaces_an_earlier_mark() {
        memo.record("m1", authentication_failure = true, key_epoch = 3)
        memo.record("m1", authentication_failure = false, key_epoch = 3)
        assertFalse(memo.is_recent("m1", 3))
    }

    @Test
    fun wrong_key_on_aes_gcm_counts_as_an_authentication_failure() {
        val nonce = ByteArray(12) { 1 }
        val sealed = AesGcm.encrypt(ByteArray(32) { 2 }, nonce, "hello".toByteArray())
        val error = runCatching { AesGcm.decrypt(ByteArray(32) { 3 }, nonce, sealed) }.exceptionOrNull()
        assertTrue(is_authentication_failure(IllegalStateException("wrapped", error)))
        assertFalse(is_authentication_failure(java.io.IOException("offline")))
        assertFalse(is_authentication_failure(IllegalStateException("no session")))
    }
}
