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

package org.astermail.android.storage_prime

import android.content.SharedPreferences
import org.astermail.android.mail.ratchet.RatchetStateStore
import org.astermail.android.storage.InMemoryPrefs
import org.astermail.android.storage.LockKeyHolder
import org.astermail.android.storage.LockSeal
import org.astermail.android.storage.SealedPrefs
import org.astermail.android.storage.main_thread_io_guard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SealedPrefsIncrementalTest {

    private class counting_prefs(private val inner: InMemoryPrefs = InMemoryPrefs()) : SharedPreferences by inner {
        var reads = 0
        override fun getAll(): MutableMap<String, *> {
            reads += 1
            return inner.all
        }
    }

    @Before
    fun start() {
        LockKeyHolder.close()
        main_thread_io_guard.reset_for_test()
    }

    @After
    fun end() {
        LockKeyHolder.close()
        main_thread_io_guard.reset_for_test()
    }

    private fun primed(vararg entries: Pair<String, String>): Pair<counting_prefs, SealedPrefs> {
        val disk = counting_prefs()
        val editor = disk.edit()
        for ((name, value) in entries) editor.putString(name, value)
        editor.commit()
        SealedPrefs.prime(disk)
        return disk to SealedPrefs(disk, "aster_session_keys_v1")
    }

    @Test
    fun ratchet_cleanup_is_scoped_and_removes_unowned_state() {
        val first = RatchetStateStore.account_prefix("one") + "ratchet_state_chat"
        val second = RatchetStateStore.account_prefix("one:two") + "ratchet_state_chat"
        val store = InMemoryPrefs()
        store.edit().putString(first, "a").putString(second, "b").putString("ratchet_state_chat", "old").commit()
        RatchetStateStore.clear_account(store, "one")
        org.junit.Assert.assertEquals(setOf(second), store.all.keys)
        RatchetStateStore.clear_account(store, null)
        org.junit.Assert.assertTrue(store.all.isEmpty())
    }

    @Test
    fun a_plain_write_after_priming_does_not_rescan_the_store() {
        val (disk, store) = primed("k" to "ls1:abc")
        val reads = disk.reads
        store.edit().putString("other", "value").commit()
        store.edit().putInt("count", 3).apply()
        assertTrue(store.has_sealed_values())
        assertEquals(reads, disk.reads)
    }

    @Test
    fun a_sealed_write_after_priming_is_seen_without_a_rescan() {
        val (disk, store) = primed("k" to "plain")
        assertFalse(store.has_sealed_values())
        val reads = disk.reads
        LockKeyHolder.open(LockSeal.new_lock_key())
        store.edit().putString("passphrase", "correct horse").commit()
        assertTrue(store.has_sealed_values())
        store.edit().remove("passphrase").commit()
        assertFalse(store.has_sealed_values())
        assertEquals(reads, disk.reads)
    }

    @Test
    fun seal_all_and_unseal_all_keep_the_answer_without_a_rescan() {
        val (disk, store) = primed("passphrase" to "correct horse")
        val lock_key = LockSeal.new_lock_key()
        LockKeyHolder.open(lock_key)
        assertFalse(store.has_sealed_values())
        assertTrue(store.seal_all())
        val reads = disk.reads
        assertTrue(store.has_sealed_values())
        assertEquals(reads, disk.reads)
        assertTrue(store.unseal_all(lock_key))
        val after_unseal = disk.reads
        assertFalse(store.has_sealed_values())
        assertEquals(after_unseal, disk.reads)
    }

    @Test
    fun clear_is_seen_without_a_rescan() {
        val (disk, store) = primed("k" to "ls1:abc")
        val reads = disk.reads
        store.edit().clear().apply()
        assertFalse(store.has_sealed_values())
        assertEquals(reads, disk.reads)
    }

    @Test
    fun has_sealed_values_after_a_write_never_reads_the_store_on_the_main_thread() {
        val (_, store) = primed("k" to "ls1:abc")
        main_thread_io_guard.is_main = { true }
        main_thread_io_guard.mode = main_thread_io_guard.Mode.fail
        store.edit().putString("theme", "dark").apply()
        assertTrue(store.has_sealed_values())
        assertTrue(main_thread_io_guard.violations().isEmpty())
    }
}
