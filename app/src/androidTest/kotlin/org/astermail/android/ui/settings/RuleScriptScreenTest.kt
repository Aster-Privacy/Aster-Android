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

package org.astermail.android.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.astermail.android.R
import org.astermail.android.api.labels.LabelItem
import org.astermail.android.api.mail_rules.MailRuleScriptApi
import org.astermail.android.api.mail_rules.SaveRuleScriptRequest
import org.astermail.android.api.mail_rules.StoredRuleScript
import org.astermail.android.billing.PlanLimitsUiState
import org.astermail.android.billing.PlanLimitsViewModel
import org.astermail.android.design.AsterTheme
import org.astermail.android.design.AsterThemeMode
import org.astermail.android.mail_rules.MailRulesUiState
import org.astermail.android.mail_rules.MailRulesViewModel
import org.astermail.android.mail_rules.sieve.RuleScriptViewModel
import org.astermail.android.settings.SettingsUiState
import org.astermail.android.settings.SettingsViewModel
import org.astermail.android.ui.capture_device_screenshot
import org.astermail.android.ui.settings.mail_rules.RuleScriptScreen
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RuleScriptScreenTest {

    @get:Rule
    val compose_rule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private class FixedScriptApi(private val stored: StoredRuleScript?) : MailRuleScriptApi {
        override suspend fun get_script(): StoredRuleScript? = stored
        override suspend fun save_script(request: SaveRuleScriptRequest) = Unit
        override suspend fun delete_script(base_revision: String) = Unit
    }

    private fun show(theme: AsterThemeMode, stored: StoredRuleScript? = null) {
        val receipts = LabelItem(
            id = "f1",
            label_token = "tok-1",
            encrypted_name = "Receipts",
            folder_type = "folder",
            item_count = 0L,
        )
        val settings_vm = mockk<SettingsViewModel>(relaxed = true)
        every { settings_vm.state } returns MutableStateFlow(
            SettingsUiState(
                labels = listOf(receipts),
                is_loading = false,
                all_labels_fetched = true,
                tags_loaded = true,
            ),
        )
        val rules_vm = mockk<MailRulesViewModel>(relaxed = true)
        every { rules_vm.state } returns MutableStateFlow(MailRulesUiState(is_loading = false))
        val limits_vm = mockk<PlanLimitsViewModel>(relaxed = true)
        every { limits_vm.state } returns MutableStateFlow(PlanLimitsUiState(is_loading = false))
        val script_vm = RuleScriptViewModel(FixedScriptApi(stored), mockk(relaxed = true))
        compose_rule.setContent {
            AsterTheme(theme_mode = theme) {
                RuleScriptScreen(
                    on_back = {},
                    script_vm = script_vm,
                    rules_vm = rules_vm,
                    limits_vm = limits_vm,
                    settings_vm = settings_vm,
                )
            }
        }
        compose_rule.waitForIdle()
    }

    private fun wait_for(text: String) {
        compose_rule.waitUntil(10_000) {
            runCatching { compose_rule.onNodeWithText(text, substring = true).assertExists() }.isSuccess
        }
    }

    private fun check_script(theme: AsterThemeMode) {
        show(theme)
        capture_device_screenshot("rule_script_${theme.name}_1_empty")

        compose_rule.onNodeWithTag("rule_script_source")
            .performTextReplacement("require \"fileinto\";\nredirect \"sam@example.com\";")
        val line = context.getString(R.string.rule_script_line, "2", "")
        wait_for(line.trim())
        compose_rule.onNodeWithTag("rule_script_save").assertIsNotEnabled()
        capture_device_screenshot("rule_script_${theme.name}_2_problem")

        compose_rule.onNodeWithTag("rule_script_source").performTextReplacement(
            "require \"fileinto\";\nif header :contains \"subject\" \"invoice\" {\n  fileinto \"Receipts\";\n}",
        )
        val effects = context.getString(R.string.rule_script_effects_title)
        wait_for(effects)
        compose_rule.onNodeWithText(effects).performScrollTo().assertIsDisplayed()
        capture_device_screenshot("rule_script_${theme.name}_3_effects")
        compose_rule.onNodeWithTag("rule_script_save").performScrollTo()
        compose_rule.waitForIdle()
        capture_device_screenshot("rule_script_${theme.name}_4_lower")
        compose_rule.onNodeWithContentDescription(context.getString(R.string.rule_script_notes_title))
            .performScrollTo()
            .performClick()
        wait_for(context.getString(R.string.got_it))
        compose_rule.onNodeWithText(context.getString(R.string.rule_script_note_spam), substring = true)
            .assertIsDisplayed()
        capture_device_screenshot("rule_script_${theme.name}_5_notes")
    }

    private fun example_count() = compose_rule
        .onAllNodesWithText("fileinto :create \"Invoices\"", substring = true, useUnmergedTree = true)
        .fetchSemanticsNodes().size

    @Test
    fun the_example_shows_when_no_script_is_saved() {
        show(AsterThemeMode.light)
        compose_rule.waitUntil(10_000) { example_count() == 1 }
    }

    @Test
    fun an_unreadable_script_leaves_the_field_empty() {
        show(AsterThemeMode.light, StoredRuleScript("r1", "AAAA", "AAAA", true))
        val message = context.getString(R.string.rule_script_unreadable)
        compose_rule.waitUntil(10_000) {
            compose_rule.onAllNodesWithContentDescription(message).fetchSemanticsNodes().size == 1
        }
        compose_rule.onNodeWithContentDescription(message).assertIsDisplayed()
        compose_rule.onNodeWithTag("rule_script_source").assertExists()
        assertEquals(0, example_count())
        capture_device_screenshot("rule_script_unreadable")
    }

    @Test
    fun a_script_shows_its_problems_then_its_effects_in_light() = check_script(AsterThemeMode.light)

    @Test
    fun a_script_shows_its_problems_then_its_effects_in_dark() = check_script(AsterThemeMode.dark)
}
