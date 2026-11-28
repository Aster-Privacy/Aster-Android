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

package org.astermail.android.ui.mail

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import kotlin.math.abs
import org.astermail.android.design.AsterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
class SwipeRemovalTimingTest {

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
    val rule = createComposeRule()

    private val rows = mutableStateListOf<Int>()
    private val content_x = mutableMapOf<Int, Float>()
    private val content_width = mutableMapOf<Int, Float>()
    private val travel_before_removal = mutableMapOf<Int, Float>()
    private val removal_calls = mutableMapOf<Int, Int>()

    private fun remove_row(id: Int) {
        removal_calls[id] = (removal_calls[id] ?: 0) + 1
        rows.remove(id)
    }

    private fun record_position(id: Int, x: Float, width: Float) {
        if (!rows.contains(id)) return
        content_x[id] = x
        content_width[id] = width
        travel_before_removal[id] = maxOf(travel_before_removal[id] ?: 0f, abs(x))
    }

    private fun show_list() {
        rows.clear()
        rows.addAll(0 until 8)
        rule.setContent {
            AsterTheme(use_dark_theme = false) {
                LazyColumn(Modifier.fillMaxSize().background(Color.White)) {
                    items(rows, key = { it }, contentType = { "thread_row" }) { id ->
                        swipe_action_row(
                            start_action = "archive",
                            end_action = "trash",
                            start_label = "archive",
                            end_label = "trash",
                            start_icon = Icons.Filled.Delete,
                            end_icon = Icons.Filled.Delete,
                            start_color = Color.Blue,
                            end_color = Color.Red,
                            on_swipe_start = { remove_row(id) },
                            on_swipe_end = { remove_row(id) },
                            haptic_enabled = false,
                            modifier = Modifier
                                .animateItem(fadeInSpec = spring(stiffness = Spring.StiffnessMediumLow))
                                .testTag("row_$id"),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(72.dp)
                                    .background(Color.LightGray)
                                    .onGloballyPositioned { coordinates ->
                                        record_position(id, coordinates.positionInRoot().x, coordinates.size.width.toFloat())
                                    },
                            )
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun swipe_row(id: Int, from_fraction: Float, to_fraction: Float, duration_ms: Long) {
        rule.onNodeWithTag("row_$id").performTouchInput {
            swipe(
                start = Offset(width * from_fraction, centerY),
                end = Offset(width * to_fraction, centerY),
                durationMillis = duration_ms,
            )
        }
    }

    private fun assert_row_left_its_bounds_before_removal(id: Int) {
        val width = content_width.getValue(id)
        val travelled = travel_before_removal.getValue(id)
        assertTrue("row $id was removed after travelling $travelled of $width px", travelled >= width - 2f)
    }

    private fun assert_removed_once(id: Int) {
        assertEquals(1, removal_calls[id])
        assertFalse(rows.contains(id))
    }

    private fun assert_live_rows_at_rest() {
        rows.forEach { id ->
            val x = content_x[id] ?: return@forEach
            assertEquals("row $id is displaced", 0f, x, 0.5f)
        }
    }

    @Test
    fun fast_short_fling_left_slides_row_out_before_removal() {
        show_list()
        swipe_row(2, 0.7f, 0.35f, 20)
        rule.waitForIdle()
        assert_removed_once(2)
        assert_row_left_its_bounds_before_removal(2)
        assert_live_rows_at_rest()
    }

    @Test
    fun quick_fling_left_slides_row_out_before_removal() {
        show_list()
        swipe_row(2, 0.7f, 0.35f, 40)
        rule.waitForIdle()
        assert_removed_once(2)
        assert_row_left_its_bounds_before_removal(2)
        assert_live_rows_at_rest()
    }

    @Test
    fun medium_fling_left_slides_row_out_before_removal() {
        show_list()
        swipe_row(2, 0.7f, 0.4f, 80)
        rule.waitForIdle()
        assert_removed_once(2)
        assert_row_left_its_bounds_before_removal(2)
        assert_live_rows_at_rest()
    }

    @Test
    fun slow_long_swipe_left_slides_row_out_before_removal() {
        show_list()
        swipe_row(2, 0.95f, 0.1f, 300)
        rule.waitForIdle()
        assert_removed_once(2)
        assert_row_left_its_bounds_before_removal(2)
        assert_live_rows_at_rest()
    }

    @Test
    fun fast_fling_right_slides_row_out_before_removal() {
        show_list()
        swipe_row(2, 0.3f, 0.65f, 20)
        rule.waitForIdle()
        assert_removed_once(2)
        assert_row_left_its_bounds_before_removal(2)
        assert_live_rows_at_rest()
    }

    @Test
    fun undo_after_fast_fling_restores_row_at_rest() {
        show_list()
        swipe_row(2, 0.7f, 0.35f, 20)
        rule.waitForIdle()
        assert_removed_once(2)
        assert_row_left_its_bounds_before_removal(2)
        content_x.remove(2)
        rows.add(2, 2)
        rule.waitForIdle()
        assertEquals(1, rows.count { it == 2 })
        assertEquals(0f, content_x.getValue(2), 0.5f)
        rule.onNodeWithTag("row_2").assertExists()
        assert_live_rows_at_rest()
    }

    @Test
    fun adjacent_rows_flung_back_to_back_both_slide_out_before_removal() {
        show_list()
        swipe_row(2, 0.7f, 0.35f, 20)
        swipe_row(3, 0.7f, 0.35f, 20)
        rule.waitForIdle()
        assert_removed_once(2)
        assert_removed_once(3)
        assert_row_left_its_bounds_before_removal(2)
        assert_row_left_its_bounds_before_removal(3)
        assert_live_rows_at_rest()
    }
}
