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

package org.astermail.android.storage

import android.app.Application
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class session_key_store_contention_test {

    private val readers = Executors.newSingleThreadExecutor()
    private val writers = Executors.newSingleThreadExecutor()
    private val commit_started = CountDownLatch(1)
    private val commit_may_finish = CountDownLatch(1)
    private val opened = HashMap<String, SharedPreferences>()

    @Volatile
    private var hold_commits = false

    private inner class slow_prefs(private val held: SharedPreferences) : SharedPreferences by held {
        override fun edit(): SharedPreferences.Editor {
            val editor = held.edit()
            return object : SharedPreferences.Editor by editor {
                override fun putString(key: String?, value: String?) = apply { editor.putString(key, value) }
                override fun putInt(key: String?, value: Int) = apply { editor.putInt(key, value) }
                override fun putLong(key: String?, value: Long) = apply { editor.putLong(key, value) }
                override fun putBoolean(key: String?, value: Boolean) = apply { editor.putBoolean(key, value) }
                override fun remove(key: String?) = apply { editor.remove(key) }
                override fun clear() = apply { editor.clear() }
                override fun commit(): Boolean {
                    if (hold_commits) {
                        commit_started.countDown()
                        commit_may_finish.await(20, TimeUnit.SECONDS)
                    }
                    return editor.commit()
                }
            }
        }
    }

    @Before
    fun set_up() {
        LockKeyHolder.close()
        SecurePrefs.open_override = { _, name ->
            synchronized(opened) { opened.getOrPut(name) { slow_prefs(fake_prefs()) } }
        }
        SecurePrefs.forget_for_test("aster_session_keys_v1")
    }

    @After
    fun tear_down() {
        commit_may_finish.countDown()
        readers.shutdownNow()
        writers.shutdownNow()
        SecurePrefs.open_override = null
        for (name in opened.keys) SecurePrefs.forget_for_test(name)
    }

    private fun <T> read_while_a_commit_is_stuck(
        store: SessionKeyStore,
        write: (SessionKeyStore) -> Unit,
        read: (SessionKeyStore) -> T,
    ): T {
        hold_commits = true
        val writing = writers.submit { write(store) }
        assertTrue("nothing was committed", commit_started.await(5, TimeUnit.SECONDS))
        val value = readers.submit<T> { read(store) }.get(2, TimeUnit.SECONDS)
        commit_may_finish.countDown()
        writing.get(5, TimeUnit.SECONDS)
        return value
    }

    @Test
    fun a_read_does_not_wait_for_another_threads_commit() {
        val store = SessionKeyStore(ApplicationProvider.getApplicationContext())
        store.put_user_id("user-1")
        store.put_identity_key("identity")
        val seen = read_while_a_commit_is_stuck(store, { it.put_previous_keys(listOf("older")) }) {
            listOf(it.get_user_id(), it.get_identity_key())
        }
        assertEquals(listOf("user-1", "identity"), seen)
        assertEquals(listOf("older"), store.get_previous_keys())
    }

    @Test
    fun a_read_during_a_clear_never_sees_part_of_the_old_session() {
        val store = SessionKeyStore(ApplicationProvider.getApplicationContext())
        store.put_user_id("user-1")
        store.put_identity_key("identity")
        store.put_passphrase(byteArrayOf(1, 2, 3))
        val seen = read_while_a_commit_is_stuck(store, { it.clear() }) {
            listOf(it.get_user_id(), it.get_identity_key(), it.get_passphrase())
        }
        assertEquals(listOf(null, null, null), seen)
    }

    @Test
    fun a_new_store_reads_back_what_the_last_one_committed() {
        val first = SessionKeyStore(ApplicationProvider.getApplicationContext())
        first.put_user_id("user-1")
        first.put_identity_key("identity")
        first.put_passphrase(byteArrayOf(1, 2, 3))
        val second = SessionKeyStore(ApplicationProvider.getApplicationContext())
        assertEquals("user-1", second.get_user_id())
        assertEquals("identity", second.get_identity_key())
        assertEquals(listOf<Byte>(1, 2, 3), second.get_passphrase()?.toList())
    }
}
