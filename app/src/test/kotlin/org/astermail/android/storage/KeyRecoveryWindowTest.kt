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

package org.astermail.android.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyRecoveryWindowTest {

    private val vault = "vault" to "nonce"

    private fun store() = SessionKeyStore().apply {
        put_user_id("user-a")
        put_encrypted_vault(vault.first, vault.second)
    }

    @Test
    fun keys_are_unsettled_only_while_recovery_runs() {
        val store = store()
        assertTrue(store.keys_settled())
        val epoch = store.begin_key_recovery()
        assertFalse(store.keys_settled())
        val readiness = store.key_readiness_epoch()
        store.finish_key_recovery(epoch)
        assertTrue(store.keys_settled())
        assertTrue(store.key_readiness_epoch() > readiness)
    }

    @Test
    fun an_account_change_ends_the_window() {
        val store = store()
        val epoch = store.begin_key_recovery()
        store.clear()
        store.put_user_id("user-b")
        assertTrue(store.keys_settled())
        val newer = store.begin_key_recovery()
        store.finish_key_recovery(epoch)
        assertFalse(store.keys_settled())
        store.finish_key_recovery(newer)
        assertTrue(store.keys_settled())
    }

    @Test
    fun recovered_keys_are_written_only_for_the_same_session_and_vault() {
        val store = store()
        val epoch = store.account_session_epoch()
        var writes = 0
        assertTrue(store.write_recovered_keys(epoch, vault) { writes += 1 })
        assertFalse(store.write_recovered_keys(epoch, "other" to "nonce") { writes += 1 })
        store.clear()
        assertFalse(store.write_recovered_keys(epoch, vault) { writes += 1 })
        assertEquals(1, writes)
    }
}
