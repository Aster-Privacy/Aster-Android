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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.common.overscroll_stretch
import org.astermail.android.ui.common.remember_aster_pull_refresh_state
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
class HeaderScrollTest {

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

    private lateinit var offset: MutableFloatState
    private var show_list by mutableStateOf(false)

    private fun set_page() {
        rule.setContent {
            AsterTheme {
                offset = remember { mutableFloatStateOf(0f) }
                val header = remember {
                    inbox_header_scroll(offset, { 200f }, { false }, { _, _ -> })
                }
                val pull = remember_aster_pull_refresh_state(refreshing = false, enabled = true, on_refresh = {})
                Box(Modifier.fillMaxSize().testTag("page").nestedScroll(header)) {
                    Box(Modifier.fillMaxSize().nestedScroll(pull)) {
                        if (show_list) {
                            inbox_header_list_binding(header) { offset.floatValue = 0f }
                            LazyColumn(Modifier.fillMaxSize()) {
                                items(60) { Box(Modifier.fillMaxWidth().height(60.dp)) }
                            }
                        } else {
                            overscroll_stretch {
                                Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()))
                            }
                        }
                    }
                }
            }
        }
    }

    private fun swipe_up() {
        rule.onNodeWithTag("page").performTouchInput { swipeUp() }
        rule.waitForIdle()
    }

    @Test
    fun header_stays_put_when_an_empty_page_is_scrolled() {
        set_page()
        swipe_up()
        assertEquals(0f, offset.floatValue, 0f)
        rule.onNodeWithTag("page").performTouchInput { swipeDown() }
        rule.waitForIdle()
        assertEquals(0f, offset.floatValue, 0f)
    }

    @Test
    fun header_collapses_with_a_list_and_returns_when_the_list_is_replaced() {
        show_list = true
        set_page()
        swipe_up()
        assertTrue(offset.floatValue < 0f)
        show_list = false
        rule.waitForIdle()
        assertEquals(0f, offset.floatValue, 0f)
        swipe_up()
        assertEquals(0f, offset.floatValue, 0f)
    }

    @Test
    fun short_list_cannot_collapse_a_shown_header() {
        assertEquals(0f, collapsing_header_offset(0f, -80f, 200f, list_scrollable = false), 0f)
    }

    @Test
    fun long_list_collapses_the_header_within_its_height() {
        assertEquals(-80f, collapsing_header_offset(0f, -80f, 200f, list_scrollable = true), 0f)
        assertEquals(-200f, collapsing_header_offset(-180f, -80f, 200f, list_scrollable = true), 0f)
    }

    @Test
    fun short_list_cannot_collapse_the_header_further() {
        assertEquals(-120f, collapsing_header_offset(-120f, -40f, 200f, list_scrollable = false), 0f)
    }

    @Test
    fun collapsed_header_comes_back_on_a_short_list() {
        assertEquals(-40f, collapsing_header_offset(-120f, 80f, 200f, list_scrollable = false), 0f)
    }
}
