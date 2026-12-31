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

package org.astermail.android.ui.search.screenshots

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.api.mail.MailItem
import org.astermail.android.design.AsterTheme
import org.astermail.android.mail.InboxItem
import org.astermail.android.ui.mail.flat_thread_rows
import org.astermail.android.ui.mail.inbox_item_to_email
import org.astermail.android.ui.search.search_results_list
import org.junit.Assert.assertEquals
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
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SearchResultsDragTest {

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

    private var count by mutableStateOf(30)
    private var drags = 0

    private fun rows(size: Int) = flat_thread_rows(
        (1..size).map { n ->
            inbox_item_to_email(
                InboxItem(
                    id = "m$n",
                    thread_token = "t$n",
                    thread_message_count = 1,
                    sender_name = "Alex",
                    sender_email = "alex@example.com",
                    subject = "Notes $n",
                    preview = "",
                    timestamp = "2026-07-%02dT10:00:00Z".format((n % 28) + 1),
                    is_read = true,
                    is_starred = false,
                    is_encrypted = false,
                    has_attachments = false,
                    is_trashed = false,
                    is_archived = false,
                    is_spam = false,
                    labels = emptyList(),
                    raw_item = MailItem(id = "m$n"),
                ),
            )
        },
    )

    private fun show() {
        rule.setContent {
            AsterTheme(use_dark_theme = false) {
                Column(Modifier.fillMaxSize()) {
                    search_results_list(
                        threads = rows(count),
                        select_mode = false,
                        selected_ids = emptyList(),
                        on_open_email = {},
                        on_toggle_selection = {},
                        on_enter_select_mode = {},
                        on_toggle_star = {},
                        on_drag = { drags += 1 },
                        modifier = Modifier.weight(1f).testTag("results"),
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun `dragging the results reports one drag`() {
        show()
        rule.onNodeWithTag("results").performTouchInput { swipeUp() }
        rule.waitForIdle()

        assertEquals(1, drags)
    }

    @Test
    fun `new results without a gesture report nothing`() {
        show()
        rule.runOnIdle { count = 5 }
        rule.waitForIdle()

        assertEquals(0, drags)
    }
}
