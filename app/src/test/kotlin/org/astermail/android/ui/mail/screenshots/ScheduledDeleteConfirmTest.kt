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

package org.astermail.android.ui.mail.screenshots

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.mockk.mockk
import io.mockk.verify
import org.astermail.android.R
import org.astermail.android.api.mail.MailItem
import org.astermail.android.design.AsterTheme
import org.astermail.android.mail.InboxItem
import org.astermail.android.mail.MailViewModel
import org.astermail.android.ui.mail.inbox_scheduled_sheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class ScheduledDeleteConfirmTest {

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

    private val model = mockk<MailViewModel>(relaxed = true)
    private var is_open by mutableStateOf(true)
    private var leaves = 0

    private fun text(res: Int): String =
        ApplicationProvider.getApplicationContext<Application>().getString(res)

    private fun scheduled_item() = InboxItem(
        id = "s1",
        thread_token = null,
        thread_message_count = 1,
        sender_name = "Alex",
        sender_email = "alex@example.com",
        subject = "Notes from Thursday",
        preview = "",
        timestamp = "2027-01-05T09:00:00Z",
        is_read = true,
        is_starred = false,
        is_encrypted = true,
        has_attachments = false,
        is_trashed = false,
        is_archived = false,
        is_spam = false,
        labels = emptyList(),
        raw_item = MailItem(id = "s1", item_type = "scheduled", send_status = "pending"),
        to_addresses = listOf("sam@example.com"),
    )

    private fun ask_to_delete() {
        rule.setContent {
            AsterTheme(use_dark_theme = false) {
                if (is_open) {
                    inbox_scheduled_sheet(
                        item = scheduled_item(),
                        mail_vm = model,
                        on_close = { is_open = false },
                        on_leave = { leaves += 1 },
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("sel_overflow_scheduled_delete").performClick()
        rule.waitForIdle()
    }

    @Test
    fun `delete asks first and removes the message once it is confirmed`() {
        ask_to_delete()
        rule.onNodeWithText(text(R.string.confirm_delete_permanent_title)).assertExists()
        verify(exactly = 0) { model.delete_scheduled(any()) }
        assertEquals(0, leaves)

        rule.onNodeWithText(text(R.string.swipe_delete_forever)).performClick()
        rule.waitForIdle()

        verify(exactly = 1) { model.delete_scheduled("s1") }
        assertEquals(1, leaves)
        assertFalse(is_open)
    }

    @Test
    fun `canceling keeps the scheduled message`() {
        ask_to_delete()
        rule.onNodeWithText(text(R.string.cancel)).performClick()
        rule.waitForIdle()

        verify(exactly = 0) { model.delete_scheduled(any()) }
        assertEquals(0, leaves)
        assertFalse(is_open)
    }
}
