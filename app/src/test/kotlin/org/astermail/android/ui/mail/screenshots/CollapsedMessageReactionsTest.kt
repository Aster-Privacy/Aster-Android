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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.design.AsterTheme
import org.astermail.android.mail.DecryptedReaction
import org.astermail.android.ui.mail.ThreadMessage
import org.astermail.android.ui.mail.collapsed_message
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
class CollapsedMessageReactionsTest {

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

    @Test
    fun `a collapsed message shows its reactions`() {
        val message = ThreadMessage(
            id = "message_1",
            sender_name = "Sample Sender",
            sender_email = "sender@example.com",
            to_label = "me",
            timestamp = 0L,
            body = "Sample body",
        )
        compose_rule.setContent {
            AsterTheme(use_dark_theme = false) {
                collapsed_message(
                    msg = message,
                    my_email = "me@example.com",
                    on_expand = {},
                    reactions = listOf(
                        DecryptedReaction(
                            reaction_mail_item_id = "reaction_1",
                            emoji = "\uD83D\uDC4D",
                            reactor_email = "friend@example.com",
                        ),
                    ),
                )
            }
        }
        compose_rule.onNodeWithTag("reaction_chip_row").assertIsDisplayed()
        compose_rule.onNodeWithText("\uD83D\uDC4D", useUnmergedTree = true).assertIsDisplayed()
    }
}
