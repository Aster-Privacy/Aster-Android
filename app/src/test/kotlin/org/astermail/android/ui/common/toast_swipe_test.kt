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

package org.astermail.android.ui.common

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Resources
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.design.AsterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
class toast_swipe_test {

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

    @Suppress("DEPRECATION")
    private class named_resources(base: Resources) : Resources(base.assets, base.displayMetrics, base.configuration) {
        override fun getText(id: Int): CharSequence = "Close"
    }

    private class named_context(base: Context) : ContextWrapper(base) {
        private val named = named_resources(base.resources)
        override fun getResources(): Resources = named
    }

    private val message = "Message archived"
    private var state by mutableStateOf<TopToastState?>(null)
    private var closes = 0

    private fun render(edge: ToastEdge) {
        state = TopToastState(message = message, on_close = { closes++ }, key = 7L)
        compose_rule.setContent {
            val context = named_context(LocalContext.current)
            AsterTheme {
                CompositionLocalProvider(LocalContext provides context, LocalResources provides context.resources) {
                    top_toast_overlay(state = state, on_dismiss = { state = null }, edge = edge)
                }
            }
        }
        compose_rule.waitForIdle()
        compose_rule.mainClock.autoAdvance = false
    }

    private fun top(): Float? =
        compose_rule.onAllNodesWithText(message, useUnmergedTree = true)
            .fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.top

    private fun drag(distance: Float, duration_ms: Long) {
        compose_rule.onNodeWithText(message, useUnmergedTree = true).performTouchInput {
            swipe(start = center, end = center + Offset(0f, distance), durationMillis = duration_ms)
        }
    }

    private fun tops_after_release(): List<Float> = buildList {
        repeat(40) {
            top()?.let { add(it) }
            compose_rule.mainClock.advanceTimeByFrame()
        }
    }

    @Test
    fun a_short_flick_down_closes_the_bottom_toast_without_turning_back() {
        render(ToastEdge.bottom)
        drag(distance = 40f, duration_ms = 48)
        val tops = tops_after_release()
        assertEquals("the flick must close the toast", 1, closes)
        assertTrue("the toast moved back up: $tops", tops.zipWithNext().all { (before, after) -> after >= before - 0.5f })
    }

    @Test
    fun a_short_flick_up_closes_the_top_toast_without_turning_back() {
        render(ToastEdge.top)
        drag(distance = -40f, duration_ms = 48)
        val tops = tops_after_release()
        assertEquals("the flick must close the toast", 1, closes)
        assertTrue("the toast moved back down: $tops", tops.zipWithNext().all { (before, after) -> after <= before + 0.5f })
    }

    @Test
    fun a_long_swipe_leaves_at_a_steady_speed() {
        render(ToastEdge.bottom)
        drag(distance = 90f, duration_ms = 120)
        val steps = tops_after_release().zipWithNext { before, after -> after - before }.filter { it > 0.5f }
        assertEquals(1, closes)
        assertTrue("uneven exit: $steps", steps.size >= 3 && steps.max() <= steps.sorted()[steps.size / 2] * 1.8f)
    }

    @Test
    fun a_slow_short_drag_returns_the_toast_to_its_place() {
        render(ToastEdge.bottom)
        val resting = top()!!
        drag(distance = 34f, duration_ms = 900)
        compose_rule.mainClock.advanceTimeBy(1500)
        assertEquals(0, closes)
        assertEquals(resting, top()!!, 1f)
    }
}
