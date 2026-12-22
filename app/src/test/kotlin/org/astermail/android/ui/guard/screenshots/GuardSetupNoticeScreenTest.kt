//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the AGPLv3 as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// AGPLv3 for more details.
//
// You should have received a copy of the AGPLv3
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//


package org.astermail.android.ui.guard.screenshots

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import org.astermail.android.R
import org.astermail.android.design.AsterTheme
import org.astermail.android.guard.GuardKeysNotSavedException
import org.astermail.android.guard.guard_error_message
import org.astermail.android.guard.guard_error_message_for
import org.astermail.android.guard.guard_passkey_failure
import org.astermail.android.guard.guard_step_up_field
import org.astermail.android.ui.guard.guard_setup_notice
import org.astermail.android.ui.guard.guard_setup_phase
import org.astermail.android.ui.guard.guard_setup_screen
import org.astermail.android.ui.guard.guard_setup_step
import org.astermail.android.ui.guard.guard_setup_ui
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
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GuardSetupNoticeScreenTest {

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

    private fun text(res: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(res)

    private fun show(state: guard_setup_ui) {
        compose_rule.mainClock.autoAdvance = false
        compose_rule.setContent {
            AsterTheme(use_dark_theme = false) {
                guard_setup_screen(
                    state = state.copy(step = guard_setup_step.password),
                    on_start = {},
                    on_toggle = {},
                    on_toggle_scope = {},
                    on_to_rescue = {},
                    on_save_file = {},
                    on_print = {},
                    on_copy = {},
                    on_to_confirm = {},
                    on_confirm_input = {},
                    on_confirm = {},
                    on_password = {},
                    on_totp = {},
                    on_submit = {},
                    on_join = {},
                    on_restart_join = {},
                    on_retry = {},
                    on_step_back = {},
                    on_close = {},
                )
            }
        }
        compose_rule.mainClock.advanceTimeBy(1_500)
    }

    private fun assert_message(message: String) {
        compose_rule.onAllNodesWithContentDescription(message).assertCountEquals(1)
        compose_rule.onAllNodesWithText(message, substring = true).assertCountEquals(0)
    }

    private fun assert_field_error(message: String) {
        compose_rule.onAllNodesWithText(message).assertCountEquals(1)
        compose_rule.onAllNodesWithContentDescription(message).assertCountEquals(0)
    }

    @Test
    fun a_lost_key_is_a_message() {
        show(guard_setup_ui(notice = guard_setup_notice.key_lost))
        assert_message(text(R.string.guard_setup_key_lost))
    }

    @Test
    fun a_missing_screen_lock_is_a_message() {
        show(guard_setup_ui(notice = guard_setup_notice.no_lock_screen))
        assert_message(text(R.string.guard_setup_no_lock_screen))
    }

    @Test
    fun too_many_attempts_is_a_message() {
        show(guard_setup_ui(notice = guard_setup_notice.locked_out))
        assert_message(text(R.string.guard_error_too_many))
    }

    @Test
    fun a_locked_account_is_a_message() {
        val error = guard_error_message(R.string.guard_step_up_locked_soon, step_up_field = guard_step_up_field.all)
        show(guard_setup_ui(notice = guard_setup_notice.failed, failed_phase = guard_setup_phase.register, error = error))
        assert_message(text(R.string.guard_step_up_locked_soon))
    }

    @Test
    fun a_required_update_is_a_message() {
        val error = guard_error_message(R.string.error_client_upgrade_required)
        show(guard_setup_ui(notice = guard_setup_notice.failed, failed_phase = guard_setup_phase.register, error = error))
        assert_message("${text(R.string.guard_setup_failed_register)} ${text(R.string.error_client_upgrade_required)}")
    }

    @Test
    fun a_passkey_failure_is_a_message() {
        show(guard_setup_ui(passkey_failure = guard_passkey_failure.no_passkey))
        assert_message(text(R.string.guard_passkey_none))
    }

    @Test
    fun unsaved_keys_show_only_the_storage_message() {
        show(
            guard_setup_ui(
                notice = guard_setup_notice.failed,
                failed_phase = guard_setup_phase.register,
                error = guard_error_message_for(GuardKeysNotSavedException()),
            ),
        )
        assert_message(text(R.string.guard_error_keys_not_saved))
    }

    @Test
    fun a_wrong_password_stays_on_its_field() {
        val error = guard_error_message(R.string.guard_step_up_password_wrong, step_up_field = guard_step_up_field.password)
        show(guard_setup_ui(show_totp = true, notice = guard_setup_notice.wrong_password, error = error))
        assert_field_error(text(R.string.guard_step_up_password_wrong))
    }

    @Test
    fun a_wrong_code_stays_on_its_field() {
        val error = guard_error_message(R.string.guard_step_up_code_wrong, step_up_field = guard_step_up_field.code)
        show(guard_setup_ui(show_totp = true, notice = guard_setup_notice.failed, error = error))
        assert_field_error(text(R.string.guard_step_up_code_wrong))
    }
}
