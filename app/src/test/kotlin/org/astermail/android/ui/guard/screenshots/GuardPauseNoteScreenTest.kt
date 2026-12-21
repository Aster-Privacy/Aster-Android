//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the AGPLv3 as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// AGPLv3 for more details.
//
// You should have received a copy of the AGPLv3
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//

package org.astermail.android.ui.guard.screenshots

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.test.core.app.ApplicationProvider
import java.time.Instant
import org.astermail.android.R
import org.astermail.android.api.guard.GuardDeviceInfo
import org.astermail.android.api.guard.GuardStatus
import org.astermail.android.api.guard.GuardThisDevice
import org.astermail.android.design.AsterTheme
import org.astermail.android.guard.guard_format_instant
import org.astermail.android.ui.guard.GUARD_ALL_SCOPES
import org.astermail.android.ui.guard.GUARD_DEFAULT_SWITCHES
import org.astermail.android.ui.guard.guard_switches_screen
import org.astermail.android.ui.guard.guard_switches_ui
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GuardPauseNoteScreenTest {

    @get:Rule(order = 0)
    val activity_rule = object : TestWatcher() {
        override fun starting(description: Description) {
            val app = ApplicationProvider.getApplicationContext<Application>()
            val info = ActivityInfo().apply {
                name = ComponentActivity::class.java.name
                packageName = app.packageName
            }
            shadowOf(app.packageManager).addOrUpdateActivity(info)
        }
    }

    @get:Rule(order = 1)
    val compose_rule = createComposeRule()

    private val start = Instant.parse("2026-12-20T12:00:00Z")
    private val paused_until = start.plusSeconds(90)
    private val approved_at = start.minusSeconds(86_400L * 40).toString()
    private var clock_origin = 0L

    private val status = GuardStatus(
        switches = GUARD_DEFAULT_SWITCHES,
        hold_scopes = GUARD_ALL_SCOPES,
        version = 3,
        enrolled_at = approved_at,
        has_rescue_code = true,
        this_device = GuardThisDevice(id = "d1", long_trusted = true, approved_at = approved_at),
        devices = listOf(GuardDeviceInfo("d1", "Pixel 9", "android", approved_at, true)),
    )

    private val state = guard_switches_ui(
        loading = false,
        status = status,
        draft_switches = status.switches,
        draft_scopes = status.hold_scopes,
        paused_until = paused_until.toString(),
    )

    private fun read_clock(): Instant =
        start.plusMillis(compose_rule.mainClock.currentTime - clock_origin)

    private fun show_screen() {
        compose_rule.mainClock.autoAdvance = false
        clock_origin = compose_rule.mainClock.currentTime
        compose_rule.setContent {
            AsterTheme(use_dark_theme = false) {
                guard_switches_screen(
                    state = state,
                    on_back = {},
                    on_toggle = {},
                    on_toggle_scope = {},
                    on_save = {},
                    on_discard = {},
                    on_remove = {},
                    on_retry = {},
                    on_open = {},
                    now = ::read_clock,
                )
            }
        }
        compose_rule.mainClock.advanceTimeByFrame()
    }

    private fun assert_note_count(expected: Int) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val text = app.getString(R.string.guard_switches_paused, guard_format_instant(paused_until))
        compose_rule.onAllNodesWithText(text).assertCountEquals(expected)
    }

    @Test
    fun `the pause note leaves the screen when the pause ends`() {
        show_screen()
        assert_note_count(1)

        compose_rule.mainClock.advanceTimeBy(80_000)
        assert_note_count(1)

        compose_rule.mainClock.advanceTimeBy(11_000)
        assert_note_count(0)
    }
}
