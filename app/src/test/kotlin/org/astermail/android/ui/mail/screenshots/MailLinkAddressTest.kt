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
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.design.AsterTheme
import org.astermail.android.security.LockdownStore
import org.astermail.android.ui.mail.mail_link_host
import org.astermail.android.ui.mail.mail_link_requests
import org.astermail.android.ui.mail.open_mail_link
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
class MailLinkAddressTest {
    private val application: Application = ApplicationProvider.getApplicationContext()
    private val link = "https://shop.example/" + "page/".repeat(60)

    @get:Rule(order = 0)
    val register_activity = object : ExternalResource() {
        override fun before() {
            val name = ComponentName(application, ComponentActivity::class.java)
            val packages = shadowOf(application.packageManager)
            packages.addActivityIfNotPresent(name)
            packages.addIntentFilterForActivity(
                name,
                IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) },
            )
        }
    }

    @get:Rule(order = 1)
    val compose_rule = createComposeRule()

    @After
    fun tear_down() {
        mail_link_requests.close_all()
        LockdownStore.set_enabled(application, false)
    }

    private fun address_layout(lockdown: Boolean): TextLayoutResult {
        LockdownStore.set_enabled(application, lockdown)
        compose_rule.setContent {
            AsterTheme(use_dark_theme = false) { mail_link_host(warn = true) }
        }
        compose_rule.runOnIdle { open_mail_link(link) }
        compose_rule.waitForIdle()
        val layouts = mutableListOf<TextLayoutResult>()
        compose_rule.onNodeWithText(link, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single()
    }

    @Test
    fun the_whole_address_is_shown_in_lockdown() {
        val layout = address_layout(lockdown = true)
        assertTrue(layout.lineCount > 3)
        assertFalse(layout.hasVisualOverflow)
    }

    @Test
    fun the_address_stays_short_outside_lockdown() {
        assertEquals(3, address_layout(lockdown = false).lineCount)
    }
}
