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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.api.mail.ThreadMessageItem
import org.astermail.android.design.AsterTheme
import org.astermail.android.mail.ThreadMessageDecrypted
import org.junit.Assert.assertEquals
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
class LockedReplyScrollTest {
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

    @Test
    fun scrolling_back_to_a_locked_reply_preserves_retry_and_recovery_actions() {
        val message = ThreadMessageDecrypted(
            id = "reply",
            sender_name = "",
            sender_email = "",
            to_label = "",
            timestamp = "",
            body_text = "",
            body_html = null,
            is_encrypted = true,
            is_read = false,
            is_undecryptable = true,
            is_sealed_to_missing_keys = true,
            raw_item = ThreadMessageItem(id = "reply", item_type = "received"),
        )
        var retries = 0
        var recoveries = 0
        val allow_recovery = mutableStateOf(true)
        rule.setContent {
            AsterTheme {
                val reply = mapped_thread_messages_state(listOf(message), emptyMap()).single()
                LazyColumn(Modifier.height(480.dp).testTag("thread")) {
                    items(24) { Box(Modifier.fillMaxWidth().height(96.dp)) }
                    item(key = reply.id) {
                        if (reply.is_undecryptable) locked_message_body(
                            title = "Locked reply",
                            explanation = "This reply is unavailable.",
                            recover_label = "Recover",
                            retry_label = "Retry",
                            on_body_ready = {},
                            on_recover_data = if (allow_recovery.value) ({ recoveries++ }) else null,
                            on_retry_decrypt = { retries++ },
                            retry_in_progress = false,
                        )
                    }
                }
            }
        }
        val thread = rule.onNodeWithTag("thread")
        repeat(3) {
            thread.performScrollToIndex(24)
            rule.onNodeWithTag("retry_decrypt").assertIsDisplayed().performClick()
            rule.onNodeWithTag("recover_data_from_message").assertIsDisplayed().performClick()
            thread.performScrollToIndex(0)
        }
        rule.runOnIdle { allow_recovery.value = false }
        thread.performScrollToIndex(24)
        rule.onNodeWithTag("recover_data_from_message").assertDoesNotExist()
        rule.onNodeWithTag("retry_decrypt").assertIsDisplayed().performClick()
        rule.runOnIdle {
            assertEquals(4, retries)
            assertEquals(3, recoveries)
        }
    }
}
