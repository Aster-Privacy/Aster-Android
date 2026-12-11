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

package org.astermail.android.settings

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class settings_write_off_main_test {

    private val commit_threads = CopyOnWriteArraySet<Thread>()

    private inner class watched_context(base: Context) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this

        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences {
            val prefs = super.getSharedPreferences(name, mode)
            return object : SharedPreferences by prefs {
                override fun edit(): SharedPreferences.Editor {
                    val editor = prefs.edit()
                    return object : SharedPreferences.Editor by editor {
                        override fun putString(key: String?, value: String?) = apply { editor.putString(key, value) }
                        override fun putBoolean(key: String?, value: Boolean) = apply { editor.putBoolean(key, value) }
                        override fun remove(key: String?) = apply { editor.remove(key) }
                        override fun commit(): Boolean {
                            commit_threads += Thread.currentThread()
                            return editor.commit()
                        }
                    }
                }
            }
        }
    }

    private val context = watched_context(ApplicationProvider.getApplicationContext())

    private fun pump_until(done: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!done() && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertTrue("timed out", done())
    }

    private fun stored_flag(): Boolean? = context
        .getSharedPreferences("aster_crash_reports", Context.MODE_PRIVATE)
        .all["crash_reports_enabled"] as? Boolean

    @Test
    fun the_crash_report_choice_is_committed_off_the_main_thread() {
        crash_reports.set(context, true)
        pump_until { stored_flag() == true }
        crash_reports.set(context, false)
        pump_until { stored_flag() == false }
        assertTrue(commit_threads.isNotEmpty())
        assertFalse(Thread.currentThread() in commit_threads)
    }

    @Test
    fun the_language_is_committed_off_the_main_thread() {
        app_language.store_code(context, "de")
        val stored = context.getSharedPreferences("aster_app_language", Context.MODE_PRIVATE)
        pump_until { stored.getString("code", null) == "de" }
        assertTrue(commit_threads.isNotEmpty())
        assertFalse(Thread.currentThread() in commit_threads)
    }
}
