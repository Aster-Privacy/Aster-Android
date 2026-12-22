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
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.astermail.android.storage.LockKeyHolder
import org.astermail.android.storage.SecurePrefs
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.SessionSnapshotStore
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AppLockRevealTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val app_lock_prefs = "aster_app_lock"
    private lateinit var store: AppLockStore

    @Before
    fun set_up() {
        LockKeyHolder.close()
        val real = context.getSharedPreferences("app_lock_reveal_test", Context.MODE_PRIVATE)
        real.edit().clear().commit()
        mockkObject(SecurePrefs)
        every { SecurePrefs.open(any(), any()) } answers {
            val name = secondArg<String>()
            if (name == app_lock_prefs) real else context.getSharedPreferences("other_$name", Context.MODE_PRIVATE)
        }
        val key_store = mockk<SessionKeyStore>(relaxed = true)
        every { key_store.has_sealed_values() } returns false
        val snapshot_store = mockk<SessionSnapshotStore>(relaxed = true)
        every { snapshot_store.has_sealed_values() } returns false
        store = AppLockStore(
            context,
            dagger.Lazy<SessionKeyStore> { key_store },
            dagger.Lazy<SessionSnapshotStore> { snapshot_store },
        )
    }

    @After
    fun tear_down() {
        LockKeyHolder.close()
        unmockkObject(SecurePrefs)
    }

    private fun lock_and_enter_pin(): Long {
        assertTrue(store.setup_pin("482916", "numeric", 6))
        store.lock()
        val token = store.reveal_token()
        assertTrue(store.verify_pin("482916", unlock_session = false))
        return token
    }

    @Test
    fun an_uninterrupted_reveal_unlocks() {
        val token = lock_and_enter_pin()
        assertTrue(store.begin_reveal(token))
        assertTrue(store.reveal_started.value)
        assertTrue(store.complete_reveal(token))
        assertFalse(store.is_locked.value)
    }

    @Test
    fun leaving_during_the_reveal_asks_again() {
        val token = lock_and_enter_pin()
        assertTrue(store.begin_reveal(token))
        store.on_background()
        assertFalse(store.reveal_started.value)
        assertFalse(LockKeyHolder.is_open())
        store.check_on_foreground()
        assertFalse(store.complete_reveal(token))
        assertTrue(store.is_locked.value)
    }

    @Test
    fun leaving_while_the_pin_is_checked_asks_again() {
        val token = lock_and_enter_pin()
        store.on_background()
        assertFalse(store.begin_reveal(token))
        assertTrue(store.is_locked.value)
        assertFalse(store.reveal_started.value)
        assertFalse(LockKeyHolder.is_open())
    }

    @Test
    fun the_next_pin_after_leaving_unlocks() {
        val stale = lock_and_enter_pin()
        assertTrue(store.begin_reveal(stale))
        store.on_background()
        store.check_on_foreground()
        assertFalse(store.complete_reveal(stale))
        val token = store.reveal_token()
        assertTrue(store.verify_pin("482916", unlock_session = false))
        assertTrue(store.begin_reveal(token))
        assertTrue(store.complete_reveal(token))
        assertFalse(store.is_locked.value)
    }
}
