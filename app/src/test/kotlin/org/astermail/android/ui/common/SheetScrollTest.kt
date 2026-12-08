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
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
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

private class recording_overscroll : OverscrollEffect {
    var pulled_y = 0f
    var fling_calls = 0
    var absorbed_y = 0f

    override val isInProgress: Boolean get() = false

    override fun applyToScroll(
        delta: Offset,
        source: NestedScrollSource,
        performScroll: (Offset) -> Offset,
    ): Offset {
        val consumed = performScroll(delta)
        pulled_y += (delta - consumed).y
        return delta
    }

    override suspend fun applyToFling(velocity: Velocity, performFling: suspend (Velocity) -> Velocity) {
        fling_calls += 1
        val consumed = performFling(velocity)
        absorbed_y += (velocity - consumed).y
    }
}

private class recording_sheet : NestedScrollConnection {
    var post_scroll_y = mutableListOf<Float>()
    var post_fling_y = mutableListOf<Float>()

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (available.y != 0f) post_scroll_y += available.y
        return available
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        if (available.y != 0f) post_fling_y += available.y
        return available
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
class SheetScrollTest {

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

    private val effect = recording_overscroll()
    private val sheet = recording_sheet()
    private lateinit var state: ScrollState

    private fun set_sheet() {
        rule.setContent {
            state = rememberScrollState()
            val connection = remember { sheet_bottom_overscroll_connection(effect) }
            Box(Modifier.fillMaxSize().nestedScroll(sheet)) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .testTag("content")
                        .nestedScroll(connection)
                        .verticalScroll(state, overscrollEffect = null),
                ) {
                    repeat(40) { Box(Modifier.fillMaxWidth().height(60.dp)) }
                }
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun bottom_edge_leftover_goes_to_the_overscroll_effect_and_never_to_the_sheet() {
        set_sheet()
        rule.runOnIdle { runBlocking { state.scrollTo(state.maxValue) } }
        rule.onNodeWithTag("content").performTouchInput { swipeUp() }
        rule.waitForIdle()
        assertEquals(state.maxValue, state.value)
        assertTrue(sheet.post_scroll_y.none { it < 0f })
        assertTrue(sheet.post_fling_y.none { it < 0f })
        assertTrue(effect.pulled_y < 0f)
        assertTrue(effect.fling_calls > 0)
    }

    @Test
    fun top_edge_drag_down_still_reaches_the_sheet() {
        set_sheet()
        rule.onNodeWithTag("content").performTouchInput { swipeDown() }
        rule.waitForIdle()
        assertEquals(0, state.value)
        assertTrue(sheet.post_scroll_y.any { it > 0f })
        assertEquals(0f, effect.pulled_y, 0f)
        assertEquals(0f, effect.absorbed_y, 0f)
    }
}
