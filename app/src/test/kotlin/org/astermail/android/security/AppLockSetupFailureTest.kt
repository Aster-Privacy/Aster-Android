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
import android.content.SharedPreferences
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AppLockSetupFailureTest {

    private class FailingEditor(
        private val real: SharedPreferences.Editor,
        private val fails: () -> Boolean,
    ) : SharedPreferences.Editor by real {
        override fun putString(key: String?, value: String?) = apply { real.putString(key, value) }
        override fun putInt(key: String?, value: Int) = apply { real.putInt(key, value) }
        override fun putLong(key: String?, value: Long) = apply { real.putLong(key, value) }
        override fun remove(key: String?) = apply { real.remove(key) }
        override fun commit(): Boolean {
            val saved = real.commit()
            return saved && !fails()
        }
    }

    private class FailingPrefs(private val real: SharedPreferences) : SharedPreferences by real {
        var fails = false
        override fun edit(): SharedPreferences.Editor = FailingEditor(real.edit()) { fails }
    }

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val app_lock_prefs = "aster_app_lock"
    private lateinit var prefs: FailingPrefs
    private lateinit var store: AppLockStore

    @Before
    fun set_up() {
        LockKeyHolder.close()
        val real = context.getSharedPreferences("app_lock_failure_test", Context.MODE_PRIVATE)
        real.edit().clear().commit()
        prefs = FailingPrefs(real)
        mockkObject(SecurePrefs)
        every { SecurePrefs.open(any(), any()) } answers {
            val name = secondArg<String>()
            if (name == app_lock_prefs) prefs else context.getSharedPreferences("other_$name", Context.MODE_PRIVATE)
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

    @Test
    fun a_saved_pin_reports_success() {
        assertTrue(store.setup_pin("482916", "numeric", 6))
        assertTrue(store.is_configured())
        assertTrue(store.verify_pin("482916"))
    }

    @Test
    fun a_pin_that_is_not_saved_reports_failure_and_leaves_no_lock() {
        prefs.fails = true

        assertFalse(store.setup_pin("482916", "numeric", 6))

        assertFalse(store.is_configured())
        assertFalse(LockKeyHolder.is_open())
        assertEquals(0, store.config_version.value)
    }

    @Test
    fun a_failed_pin_change_keeps_the_previous_pin() {
        assertTrue(store.setup_pin("482916", "numeric", 6))
        val saved = prefs.all.toMap()
        prefs.fails = true

        assertFalse(store.setup_pin("a longer phrase", "text", null))

        prefs.fails = false
        assertEquals(saved, prefs.all.toMap())
        assertTrue(store.is_configured())
        assertTrue(store.verify_pin("482916"))
        assertFalse(store.verify_pin("a longer phrase"))
    }
}
