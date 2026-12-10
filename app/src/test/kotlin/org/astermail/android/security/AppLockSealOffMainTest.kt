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

package org.astermail.android.security

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.astermail.android.storage.LockKeyHolder
import org.astermail.android.storage.LockSeal
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.SessionSnapshotStore
import org.astermail.android.storage.main_thread_io_guard
import org.junit.After
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AppLockSealOffMainTest {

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

    @Test
    fun opening_the_lock_key_on_the_main_thread_seals_the_stores_on_another_thread() {
        val reached = CountDownLatch(1)
        val sealing_thread = java.util.concurrent.atomic.AtomicReference<Thread>()
        val key_store = dagger.Lazy<SessionKeyStore> {
            sealing_thread.set(Thread.currentThread())
            reached.countDown()
            error("not under test")
        }
        val snapshot_store = dagger.Lazy<SessionSnapshotStore> { error("not under test") }
        AppLockStore(ApplicationProvider.getApplicationContext(), key_store, snapshot_store)
        main_thread_io_guard.is_main = { true }
        val caller = Thread.currentThread()

        LockKeyHolder.open(LockSeal.new_lock_key())

        assertTrue(reached.await(5, TimeUnit.SECONDS))
        assertNotEquals(caller, sealing_thread.get())
    }
}
