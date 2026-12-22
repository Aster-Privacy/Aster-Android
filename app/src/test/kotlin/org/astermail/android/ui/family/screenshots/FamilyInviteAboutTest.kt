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

package org.astermail.android.ui.family.screenshots

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.api.family.FamilyInvitation
import org.astermail.android.api.family.FamilyReplacedPlan
import org.astermail.android.design.AsterTheme
import org.astermail.android.ui.family.family_invite_banner
import org.astermail.android.ui.family.invite_about_dialog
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
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FamilyInviteAboutTest {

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

    private val invitation = FamilyInvitation(
        state = "ready",
        id = "one",
        owner_name = "Sam Example",
        plan_name = "Family",
        allocated_storage_bytes = 0,
    )

    private val general_plan_text =
        "If you already pay for a plan, it ends as soon as you join, and the remaining time isn't refunded. " +
            "If you subscribed through Google Play, also cancel the subscription there, because joining doesn't cancel it."

    private fun text_exists(text: String) = compose_rule.onNodeWithText(text).assertExists()

    @Test
    fun `information button is labelled, full size, and opens and closes the explanation`() {
        var answers = 0
        compose_rule.setContent {
            AsterTheme { family_invite_banner(invitation, false, { answers += 1 }, { answers += 1 }) }
        }
        val button = compose_rule.onNodeWithContentDescription("About joining a family plan")
        button.assertIsDisplayed().assertHasClickAction().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        compose_rule.onNodeWithText("What joining means").assertDoesNotExist()

        button.performClick()
        text_exists("What joining means")
        text_exists("What you get")
        text_exists("Your own private, encrypted inbox")
        text_exists("The plan owner can't read your mail or see your password.")
        text_exists("The plan owner can set security rules and choose how long spam and trash are kept.")
        text_exists(general_plan_text)

        compose_rule.onNodeWithText("Got it").performClick()
        compose_rule.waitForIdle()
        compose_rule.onNodeWithText("What joining means").assertDoesNotExist()
        assertEquals(0, answers)
    }

    @Test
    fun `explanation names the plan that ends`() {
        compose_rule.setContent {
            AsterTheme {
                invite_about_dialog(
                    invitation.copy(replaces_plan = FamilyReplacedPlan("Nova", "google_play")),
                    on_dismiss = {},
                )
            }
        }
        text_exists(
            "Your Nova plan ends right away with no refund. Joining doesn't cancel your Google Play subscription, " +
                "so cancel it in Google Play to stop future charges.",
        )
        compose_rule.onNodeWithText(general_plan_text).assertDoesNotExist()
    }
}
