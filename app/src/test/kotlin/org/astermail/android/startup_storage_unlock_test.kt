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


package org.astermail.android

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.MutableStateFlow
import org.astermail.android.contacts.sync.ContactSyncAccountState
import org.astermail.android.contacts.sync.ContactSyncAccounts
import org.astermail.android.storage.SecurePrefs
import org.astermail.android.storage.fake_prefs
import org.astermail.android.storage.prefs_keyset_names
import org.astermail.android.storage.rewrap_keysets
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class startup_storage_unlock_test {

    private val slow_unlock_ms = 3_000L

    private val warm_names = (1..6).map { "startup_unlock_test_$it" }

    @After
    fun tear_down() {
        ContactSyncAccounts.reset_for_test()
        SecurePrefs.open_override = null
        warm_names.forEach { SecurePrefs.forget_for_test(it) }
    }

    @Test
    fun contact_sync_start_returns_while_storage_unlock_is_slow() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        app.getSharedPreferences("contact_sync", Context.MODE_PRIVATE).edit().putBoolean("enabled", true).commit()
        ContactSyncAccounts.reset_for_test()
        val resolved = CountDownLatch(1)
        ContactSyncAccounts.account_state_source = {
            Thread.sleep(slow_unlock_ms)
            resolved.countDown()
            ContactSyncAccountState(MutableStateFlow(false), MutableStateFlow(null))
        }

        val started_at = System.nanoTime()
        ContactSyncAccounts.start(app)
        val elapsed_ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started_at)
        println("contact sync start returned in $elapsed_ms ms while storage unlock takes $slow_unlock_ms ms")

        assertTrue("start waited $elapsed_ms ms for storage unlock", elapsed_ms < 1_000L)
        assertTrue(resolved.await(10, TimeUnit.SECONDS))
    }

    @Test
    fun warm_and_concurrent_callers_build_each_store_once() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val builds = ConcurrentHashMap<String, AtomicInteger>()
        SecurePrefs.open_override = { _, name ->
            builds.getOrPut(name) { AtomicInteger() }.incrementAndGet()
            Thread.sleep(50)
            fake_prefs()
        }
        val warmers = (1..3).map {
            Thread { SecurePrefs.warm(app, warm_names) }.apply { start() }
        }
        val readers = warm_names.reversed().map { name ->
            Thread { SecurePrefs.open(app, name) }.apply { start() }
        }
        (warmers + readers).forEach { it.join(10_000) }

        assertEquals(warm_names.toSet(), builds.keys)
        warm_names.forEach { assertEquals("built $it more than once", 1, builds.getValue(it).get()) }
    }

    @Test
    fun rewrap_moves_only_keysets_still_on_the_old_key() {
        val on_new = mutableSetOf(prefs_keyset_names[0])
        val moved = mutableListOf<String>()
        val done = rewrap_keysets(
            names = prefs_keyset_names,
            stored = { true },
            opens_with_new = { it in on_new },
            move_from_old = { moved.add(it); on_new.add(it) },
        )
        assertTrue(done)
        assertEquals(listOf(prefs_keyset_names[1]), moved)
    }

    @Test
    fun rewrap_skips_keysets_that_do_not_exist_yet() {
        val done = rewrap_keysets(
            names = prefs_keyset_names,
            stored = { false },
            opens_with_new = { error("not stored") },
            move_from_old = { error("not stored") },
        )
        assertTrue(done)
    }

    @Test
    fun rewrap_reports_failure_when_the_old_key_cannot_read_a_keyset() {
        val done = rewrap_keysets(
            names = prefs_keyset_names,
            stored = { true },
            opens_with_new = { throw java.security.GeneralSecurityException("wrong key") },
            move_from_old = { throw java.security.GeneralSecurityException("unreadable") },
        )
        assertFalse(done)
    }
}
