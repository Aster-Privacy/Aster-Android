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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.mail.MessageAttachment
import org.astermail.android.ui.mail.attachment_section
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
class AttachmentOpeningTest {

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

    private fun settle() {
        repeat(5) {
            rule.waitForIdle()
            rule.mainClock.advanceTimeBy(100)
        }
        rule.waitForIdle()
    }

    @Test
    fun `an attachment that is opening shows a spinner and ignores a second tap`() {
        rule.mainClock.autoAdvance = false
        var opening by mutableStateOf<String?>(null)
        val taps = mutableListOf<String>()
        rule.setContent {
            AsterTheme(use_dark_theme = false) {
                attachment_section(
                    attachments = listOf(
                        MessageAttachment("a1", "one.pdf", "application/pdf", 10L),
                        MessageAttachment("a2", "two.pdf", "application/pdf", 10L),
                    ),
                    on_tap = {
                        taps.add(it.id)
                        opening = it.id
                    },
                    on_download = {},
                    opening_attachment_id = opening,
                )
            }
        }
        rule.mainClock.advanceTimeBy(500)
        rule.onAllNodesWithTag("attachment_opening", useUnmergedTree = true).assertCountEquals(0)

        rule.onNodeWithText("one.pdf", substring = true).performSemanticsAction(SemanticsActions.OnClick)
        settle()
        rule.onAllNodesWithTag("attachment_opening", useUnmergedTree = true).assertCountEquals(1)

        rule.onNodeWithText("one.pdf", substring = true).performSemanticsAction(SemanticsActions.OnClick)
        settle()
        assertEquals(listOf("a1"), taps)
    }
}
