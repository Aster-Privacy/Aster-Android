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

package org.astermail.android.ui.guard

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class GuardPauseTimerTest {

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
    private var clock_origin = 0L
    private var clock_reads = 0
    private var shown by mutableStateOf(true)
    private var left = false
    private var active: Instant? = null

    private fun read_clock(): Instant {
        clock_reads++
        return start.plusMillis(compose_rule.mainClock.currentTime - clock_origin)
    }

    private fun show_pause() {
        compose_rule.mainClock.autoAdvance = false
        clock_origin = compose_rule.mainClock.currentTime
        compose_rule.setContent {
            if (shown) {
                active = remember_active_pause(paused_until.toString(), ::read_clock)
                DisposableEffect(Unit) { onDispose { left = true } }
            }
        }
        compose_rule.mainClock.advanceTimeByFrame()
    }

    @Test
    fun `an active pause clears when it ends`() {
        show_pause()
        assertEquals(paused_until, active)

        compose_rule.mainClock.advanceTimeBy(80_000)
        assertEquals(paused_until, active)

        compose_rule.mainClock.advanceTimeBy(11_000)
        assertNull(active)
    }

    @Test
    fun `the pause timer stops when the screen leaves composition`() {
        show_pause()
        val reads_on_open = clock_reads
        compose_rule.mainClock.advanceTimeBy(61_000)
        val reads_while_shown = clock_reads
        assertTrue("the timer never ran", reads_while_shown > reads_on_open)

        compose_rule.runOnUiThread {
            shown = false
            Snapshot.sendApplyNotifications()
        }
        compose_rule.mainClock.advanceTimeBy(1_000)
        assertTrue("the screen never left", left)
        val reads_on_leave = clock_reads
        compose_rule.mainClock.advanceTimeBy(300_000)

        assertEquals(reads_on_leave, clock_reads)
    }
}
