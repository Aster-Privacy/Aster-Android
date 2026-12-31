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

package org.astermail.android.ui.upgrade.screenshots

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.R
import org.astermail.android.design.AsterTheme
import org.astermail.android.mail.MailKeyUpgradePhase
import org.astermail.android.mail.MailKeyUpgradeState
import org.astermail.android.ui.upgrade.mail_key_upgrade_window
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
class mail_key_upgrade_window_test {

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

    private fun settle() {
        repeat(20) {
            rule.mainClock.advanceTimeBy(100)
            rule.waitForIdle()
        }
    }

    private fun tap(label: Int) {
        rule.onNode(hasText(text(label)) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        settle()
    }

    private var retries = 0

    private fun open(phase: MailKeyUpgradePhase) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            AsterTheme(use_dark_theme = false) {
                mail_key_upgrade_window(
                    active = true,
                    state = MailKeyUpgradeState(phase = phase, processed = 3, forced = true),
                    on_retry = { retries += 1 },
                )
            }
        }
        settle()
    }

    @Test
    fun a_failed_update_can_be_put_off() {
        open(MailKeyUpgradePhase.FAILED)

        tap(R.string.upgrade_not_now)
        rule.onNodeWithText(text(R.string.mail_key_upgrade_title)).assertDoesNotExist()
        assertEquals(0, retries)
    }

    @Test
    fun a_failed_update_can_be_tried_again() {
        open(MailKeyUpgradePhase.FAILED)

        tap(R.string.mail_key_upgrade_retry)
        assertEquals(1, retries)
    }

    @Test
    fun a_running_update_offers_no_way_out() {
        open(MailKeyUpgradePhase.RUNNING)

        rule.onNodeWithText(text(R.string.mail_key_upgrade_title)).assertExists()
        rule.onNodeWithText(text(R.string.upgrade_not_now)).assertDoesNotExist()
    }
}
