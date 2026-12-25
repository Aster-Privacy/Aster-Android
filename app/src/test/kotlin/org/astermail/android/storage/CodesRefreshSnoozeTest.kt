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
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.astermail.android.ui.onboarding.codes_refresh_snooze_ms
import org.astermail.android.ui.onboarding.should_show_codes_refresh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CodesRefreshSnoozeTest {

    private val now_ms = 1_800_000_000_000L

    private fun shown(now: Long, snooze_until: Long, dismissed: Boolean = false) = should_show_codes_refresh(
        outdated = true,
        setup_pending = false,
        dismissed = dismissed,
        now_ms = now,
        snooze_until_ms = snooze_until,
    )

    @Test
    fun choosing_later_still_hides_the_card_after_the_app_restarts() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val until = now_ms + codes_refresh_snooze_ms
        val before_restart = ThemeStore(app)
        before_restart.snooze_codes_refresh(until)
        runBlocking { withTimeout(10_000) { before_restart.codes_refresh_snooze_until.first { it == until } } }

        val after_restart = ThemeStore(app).codes_refresh_snooze_until.value

        assertEquals(until, after_restart)
        assertFalse(shown(now_ms, after_restart))
    }

    @Test
    fun the_card_returns_once_the_wait_is_over() {
        val until = now_ms + codes_refresh_snooze_ms

        assertFalse(shown(until - 1, until))
        assertTrue(shown(until, until))
    }

    @Test
    fun the_card_shows_when_later_was_never_chosen() {
        assertTrue(shown(now_ms, 0L))
        assertFalse(shown(now_ms, 0L, dismissed = true))
    }

    @Test
    fun the_card_stays_hidden_when_codes_are_current_or_setup_is_running() {
        assertFalse(should_show_codes_refresh(false, false, false, now_ms, 0L))
        assertFalse(should_show_codes_refresh(true, true, false, now_ms, 0L))
    }
}
