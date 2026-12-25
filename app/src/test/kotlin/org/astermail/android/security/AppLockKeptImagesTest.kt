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
import io.mockk.mockk
import java.io.File
import org.astermail.android.storage.SecurePrefs
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.SessionSnapshotStore
import org.astermail.android.storage.main_thread_io_guard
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
class AppLockKeptImagesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun set_up() {
        main_thread_io_guard.is_main = { false }
        SecurePrefs.forget_for_test("aster_app_lock")
        SecurePrefs.open_override = { app, name -> app.getSharedPreferences("${name}_test", Context.MODE_PRIVATE) }
    }

    @After
    fun tear_down() {
        SecurePrefs.open_override = null
        SecurePrefs.forget_for_test("aster_app_lock")
        main_thread_io_guard.reset_for_test()
    }

    private fun kept_image(): File = File(context.noBackupFilesDir, "remote_image_cache/account/image").apply {
        parentFile?.mkdirs()
        writeText("image")
    }

    private fun set_up_lock() {
        context.getSharedPreferences("aster_app_lock_test", Context.MODE_PRIVATE)
            .edit().putString("pin_hash", "hash").commit()
        context.getSharedPreferences("aster_app_lock_presence", Context.MODE_PRIVATE)
            .edit().putBoolean("configured", true).commit()
    }

    private fun new_store() = AppLockStore(
        context,
        dagger.Lazy { mockk<SessionKeyStore>(relaxed = true) },
        dagger.Lazy { mockk<SessionSnapshotStore>(relaxed = true) },
    )

    @Test
    fun kept_images_are_cleared_each_time_the_app_locks() {
        set_up_lock()
        val before_start = kept_image()
        val store = new_store()
        assertFalse(before_start.exists())
        store.mark_session_unlocked()
        val while_open = kept_image()
        assertTrue(while_open.exists())
        store.lock()
        assertTrue(store.is_locked.value)
        assertFalse(while_open.exists())
    }

    @Test
    fun kept_images_stay_when_there_is_no_app_lock() {
        val image = kept_image()
        val store = new_store()
        store.lock()
        assertFalse(store.is_locked.value)
        assertTrue(image.exists())
    }
}
