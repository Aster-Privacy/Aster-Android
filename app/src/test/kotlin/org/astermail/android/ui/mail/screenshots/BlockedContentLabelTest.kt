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
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.R
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.mail.ExternalContentCounts
import org.astermail.android.ui.mail.ExternalContentItem
import org.astermail.android.ui.mail.ExternalContentType
import org.astermail.android.ui.mail.external_content_banner
import org.astermail.android.ui.mail.traffic_saver_banner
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
class BlockedContentLabelTest {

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

    private fun text(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun show(counts: ExternalContentCounts) {
        rule.setContent {
            AsterTheme(use_dark_theme = false) {
                external_content_banner(counts = counts, on_allow_once = {}, on_always_allow = null)
            }
        }
    }

    @Test
    fun `images alone say they are blocked`() {
        show(ExternalContentCounts(image_count = 3, tracker_count = 0, font_count = 0, css_count = 0))
        rule.onNodeWithText("3 images blocked").assertExists()
    }

    @Test
    fun `mixed content is listed as blocked`() {
        show(ExternalContentCounts(image_count = 3, tracker_count = 0, font_count = 1, css_count = 0))
        rule.onNodeWithText("Blocked: 3 images, 1 font").assertExists()
    }

    @Test
    fun `the data saver bar says images are blocked`() {
        rule.setContent {
            AsterTheme(use_dark_theme = false) {
                traffic_saver_banner(
                    counts = ExternalContentCounts(image_count = 1, tracker_count = 0, font_count = 0, css_count = 0),
                    on_load_once = {},
                    on_disable_traffic_saving = {},
                )
            }
        }
        rule.onNodeWithText("1 image blocked").assertExists()
    }

    @Test
    fun `tapping the text opens the explanation`() {
        show(
            ExternalContentCounts(
                image_count = 1,
                tracker_count = 0,
                font_count = 0,
                css_count = 0,
                items = listOf(ExternalContentItem(ExternalContentType.image, "https://example.com/a.png")),
            ),
        )
        rule.onNodeWithTag("compact_banner_label").performClick()
        rule.waitForIdle()
        rule.onNodeWithText(text(R.string.blocked_content_details_title)).assertExists()
    }
}
