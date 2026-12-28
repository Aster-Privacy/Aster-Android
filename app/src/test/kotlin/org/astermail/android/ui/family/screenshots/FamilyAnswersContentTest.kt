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
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import kotlinx.serialization.json.Json
import org.astermail.android.R
import org.astermail.android.api.family.FamilyConsentRequest
import org.astermail.android.api.family.FamilyMemberRetention
import org.astermail.android.api.family.FamilySecurityPolicy
import org.astermail.android.api.family.FamilyPlanPolicy
import org.astermail.android.api.family.FamilyMemberPlanPolicy
import org.astermail.android.api.family.FamilyRetentionRule
import org.astermail.android.design.AsterTheme
import org.astermail.android.family.family_answers_state
import org.astermail.android.ui.family.family_answer_actions
import org.astermail.android.ui.family.family_answers_content
import org.astermail.android.ui.family.invite_date
import org.astermail.android.ui.family.family_invite_notice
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
@Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FamilyAnswersContentTest {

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

    private val calls = mutableListOf<String>()
    private val rule = FamilyRetentionRule(version = 4, trash_days = 7, spam_days = null)
    private val actions = family_answer_actions(
        on_accept_rule = { calls += "accept" },
        on_decline_rule = { calls += "decline" },
        on_confirm_decline = { calls += "confirm" },
        on_cancel_decline = { calls += "keep" },
        on_cancel_rule = { calls += "cancel ${it.version}" },
        on_answer = { request, accepted -> calls += "answer ${request.id} $accepted" },
        on_dismiss = { calls += "dismiss ${it.id}" },
        on_answer_plan = { plan, accepted -> calls += "plan ${plan.payload_hash} $accepted" },
    )

    private fun show(state: family_answers_state) {
        compose_rule.setContent {
            AsterTheme { Column { family_answers_content(state, actions) } }
        }
    }

    private fun node(@StringRes text: Int, vararg values: Any) = compose_rule.onNodeWithText(
        ApplicationProvider.getApplicationContext<Application>().getString(text, *values),
        useUnmergedTree = true,
    )

    private fun answers(state: String, needs_answer: Boolean, declining: Boolean = false) = family_answers_state(
        account_id = "one",
        policy = FamilyMemberRetention(
            enforce_on_members = true,
            plan_rule = rule,
            state = state,
            needs_answer = needs_answer,
            limit_starts_at = "2099-01-01T12:00:00Z",
        ),
        declining_rule = rule.takeIf { declining },
    )

    @Test
    fun a_failed_load_shows_nothing() {
        show(family_answers_state(account_id = "one", load_failed = true))
        node(R.string.family_answers_section).assertDoesNotExist()
    }

    @Test
    fun pending_changes_show_one_notice_that_can_be_reviewed_or_put_off() {
        val notice = family_invite_notice(
            invitation = null,
            is_busy = false,
            on_accept = {},
            on_decline = {},
            has_changes = true,
            on_review_changes = { calls += "review" },
            on_dismiss_changes = { calls += "later" },
        )
        compose_rule.setContent { AsterTheme { notice.banner() } }
        node(R.string.family_changes_notice_title).assertExists()
        node(R.string.family_changes_notice_review).performClick()
        node(R.string.family_invite_not_now).performClick()
        assertEquals(listOf("review", "later"), calls)
    }

    @Test
    fun waiting_plan_settings_can_be_accepted() {
        val plan = FamilyMemberPlanPolicy(
            current = FamilyPlanPolicy(security = FamilySecurityPolicy(require_2fa = true)),
            payload_hash = "abc123",
            needs_answer = true,
            applied = FamilyPlanPolicy(),
        )
        show(family_answers_state(account_id = "one", plan_policy = plan))
        node(R.string.family_plan_policy_ask).assertExists()
        node(R.string.accept).performClick()
        assertEquals(listOf("plan abc123 true"), calls)
    }

    @Test
    fun a_waiting_rule_names_its_start_and_can_be_canceled() {
        show(answers("accepted", needs_answer = false))
        node(R.string.family_rule_wait_title, invite_date("2099-01-01T12:00:00Z").orEmpty()).assertExists()
        node(R.string.family_rule_wait_note).assertExists()
        node(R.string.family_rule_wait_cancel).performClick()
        assertEquals(listOf("cancel 4"), calls)
    }

    @Test
    fun declining_while_an_earlier_rule_waits_says_it_does_not_start() {
        show(answers("accepted", needs_answer = true, declining = true))
        node(R.string.family_rule_decline_waiting).assertExists()
        node(R.string.family_rule_decline_keeps).assertDoesNotExist()
    }

    @Test
    fun a_withdrawn_request_shows_no_effects_and_can_be_dismissed() {
        val change = """{"old":null,"new":{"trash_retention_days":30,"enforce_on_members":true}}"""
        val request = FamilyConsentRequest(
            id = "r1",
            kind = "retention_policy",
            status = "cancelled",
            change = Json.parseToJsonElement(change),
        )
        show(family_answers_state(account_id = "one", requests = listOf(request)))
        node(R.string.family_answers_withdrawn).assertExists()
        node(R.string.family_request_deletes).assertDoesNotExist()
        node(R.string.accept).assertDoesNotExist()
        node(R.string.dismiss).performClick()
        assertEquals(listOf("dismiss r1"), calls)
    }
}
