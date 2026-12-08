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

import android.content.Context
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.astermail.android.di.database_open_gate
import org.astermail.android.storage.MainThreadIoViolation
import org.astermail.android.storage.SecurePrefs
import org.astermail.android.storage.late_warm_names
import org.astermail.android.storage.main_thread_io_guard
import org.astermail.android.storage.warm_index_limit
import org.astermail.android.ui.common.WebViewGuard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MainThreadIoGuardTest {

    private lateinit var main_thread: Thread

    @Before
    fun set_up() {
        main_thread = Thread.currentThread()
        main_thread_io_guard.reset_for_test()
        main_thread_io_guard.is_main = { Thread.currentThread() === main_thread }
        main_thread_io_guard.reporter = { _, _ -> }
        main_thread_io_guard.mode = main_thread_io_guard.Mode.fail
        database_open_gate.opened = false
        WebViewGuard.reset_for_test()
    }

    @After
    fun tear_down() {
        main_thread_io_guard.reset_for_test()
        database_open_gate.opened = false
        WebViewGuard.reset_for_test()
    }

    @Test(expected = MainThreadIoViolation::class)
    fun guard_fails_main_thread_io_in_fail_mode() {
        main_thread_io_guard.check("probe")
    }

    @Test
    fun guard_ignores_background_threads() {
        var failure: Throwable? = null
        Thread { failure = runCatching { main_thread_io_guard.check("probe") }.exceptionOrNull() }
            .apply { start(); join() }
        assertNull(failure)
        assertTrue(main_thread_io_guard.violations().isEmpty())
    }

    @Test
    fun guard_only_records_in_log_mode() {
        main_thread_io_guard.mode = main_thread_io_guard.Mode.log
        main_thread_io_guard.check("probe")
        main_thread_io_guard.check("probe")
        assertEquals(listOf("probe"), main_thread_io_guard.violations())
    }

    @Test(expected = MainThreadIoViolation::class)
    fun opening_an_uncached_secure_store_on_main_fails() {
        SecurePrefs.open(mockk<Context>(relaxed = true), "aster_guard_probe_uncached")
    }

    @Test(expected = MainThreadIoViolation::class)
    fun synchronous_dao_lookup_before_the_database_opens_fails_on_main() {
        database_open_gate.get("probe", dagger.Lazy { "dao" })
    }

    @Test
    fun synchronous_dao_lookup_after_the_database_opens_is_allowed() {
        database_open_gate.opened = true
        assertEquals("dao", database_open_gate.get("probe", dagger.Lazy { "dao" }))
    }

    @Test
    fun awaited_dao_lookup_before_open_never_blocks_main() {
        var provider_thread: Thread? = null
        val dao = runBlocking {
            database_open_gate.await("probe", dagger.Lazy { provider_thread = Thread.currentThread(); "dao" })
        }
        assertEquals("dao", dao)
        assertNotSame(main_thread, provider_thread)
        assertTrue(main_thread_io_guard.violations().isEmpty())
    }

    @Test
    fun web_view_availability_is_resolved_off_main() {
        var probe_thread: Thread? = null
        WebViewGuard.probe = { probe_thread = Thread.currentThread(); true }
        assertNull(WebViewGuard.peek())
        val usable = runBlocking { WebViewGuard.resolve(mockk<Context>(relaxed = true)) }
        assertTrue(usable)
        assertNotSame(main_thread, probe_thread)
        assertEquals(true, WebViewGuard.peek())
        assertTrue(main_thread_io_guard.violations().isEmpty())
    }

    @Test(expected = MainThreadIoViolation::class)
    fun probing_web_view_on_main_fails() {
        WebViewGuard.probe = { true }
        WebViewGuard.usable(mockk<Context>(relaxed = true))
    }

    @Test
    fun unavailable_web_view_is_probed_again_later() {
        var calls = 0
        WebViewGuard.probe = { calls++; calls > 1 }
        assertFalse(runBlocking { WebViewGuard.resolve(mockk<Context>(relaxed = true)) })
        assertEquals(false, WebViewGuard.peek())
        assertTrue(runBlocking { WebViewGuard.resolve(mockk<Context>(relaxed = true)) })
        assertEquals(2, calls)
    }

    @Test
    fun stores_opened_on_a_previous_launch_are_warmed_if_their_file_exists() {
        val names = late_warm_names(
            indexed = listOf("b", "a", "gone", "open"),
            already_open = setOf("open"),
        ) { it != "gone" }
        assertEquals(listOf("a", "b"), names)
    }

    @Test
    fun late_warm_list_is_capped() {
        val indexed = (0 until warm_index_limit * 2).map { "store_%03d".format(it) }
        assertEquals(warm_index_limit, late_warm_names(indexed, emptySet()) { true }.size)
    }

    @Test
    fun strict_mode_filter_flags_app_frames_only() {
        val framework = arrayOf(StackTraceElement("android.app.SharedPreferencesImpl", "getAll", null, 1))
        val app = framework + StackTraceElement("org.astermail.android.mail.MailRepository", "load", null, 1)
        val runner = framework + StackTraceElement("org.astermail.android.StrictMainThreadRunner", "x", null, 1)
        assertFalse(is_app_strict_violation(framework))
        assertTrue(is_app_strict_violation(app))
        assertFalse(is_app_strict_violation(runner))
    }
}
