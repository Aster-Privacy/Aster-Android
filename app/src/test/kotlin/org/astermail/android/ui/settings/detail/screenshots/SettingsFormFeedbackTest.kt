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

package org.astermail.android.ui.settings.detail.screenshots

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import androidx.test.core.app.ApplicationProvider
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.astermail.android.R
import org.astermail.android.api.imports.ImportApi
import org.astermail.android.billing.PlanLimitsUiState
import org.astermail.android.billing.PlanLimitsViewModel
import org.astermail.android.design.AsterTheme
import org.astermail.android.settings.ChangePasswordUiState
import org.astermail.android.settings.ChangePasswordViewModel
import org.astermail.android.templates.DecryptedTemplate
import org.astermail.android.templates.TemplatesUiState
import org.astermail.android.templates.TemplatesViewModel
import org.astermail.android.twofactor.TwoFactorMode
import org.astermail.android.twofactor.TwoFactorUiState
import org.astermail.android.twofactor.TwoFactorViewModel
import org.astermail.android.ui.common.app_toast
import org.astermail.android.ui.settings.detail.ChangePasswordScreen
import org.astermail.android.ui.settings.detail.ImportScreen
import org.astermail.android.ui.settings.detail.ImportUploadManager
import org.astermail.android.ui.settings.detail.ImportUploadState
import org.astermail.android.ui.settings.detail.ImportViewModel
import org.astermail.android.ui.settings.detail.TemplatesScreen
import org.astermail.android.ui.settings.detail.TwoFactorScreen
import org.astermail.android.ui.settings.detail.VacationReplyScreen
import org.astermail.android.ui.settings.detail.same_signature_content
import org.astermail.android.ui.settings.detail.signature_edit_modal
import org.astermail.android.vacation.VacationReplyUiState
import org.astermail.android.vacation.VacationReplyViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
class SettingsFormFeedbackTest {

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

    private fun text(res: Int): String =
        ApplicationProvider.getApplicationContext<Application>().getString(res)

    private fun settle() {
        repeat(20) {
            rule.mainClock.advanceTimeBy(100)
            rule.waitForIdle()
        }
    }

    private lateinit var back: OnBackPressedDispatcher
    private var left = 0

    @After
    fun tear_down() {
        app_toast.dismiss()
    }

    private fun show(content: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            AsterTheme(use_dark_theme = false) { content() }
        }
        settle()
    }

    private fun press_back() {
        rule.runOnUiThread { back.onBackPressed() }
        settle()
    }

    private fun tap(res: Int) {
        rule.onNode(hasText(text(res)) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        settle()
    }

    private fun assert_asked(times: Int) {
        rule.onAllNodesWithText(text(R.string.contact_discard_changes_title)).assertCountEquals(times)
    }

    @Test
    fun `importing from outlook opens other accounts in the app`() {
        val api = mockk<ImportApi>()
        coEvery { api.list_jobs() } returns emptyList()
        val uploads = mockk<ImportUploadManager>(relaxed = true)
        every { uploads.state } returns MutableStateFlow(ImportUploadState())
        val opened = mutableListOf<String>()
        show { ImportScreen(on_back = {}, on_open = { opened += it }, embedded = true, vm = ImportViewModel(api, uploads)) }

        tap(R.string.import_provider_outlook)

        assertEquals(listOf("external_accounts"), opened)
    }

    @Test
    fun `a changed template is not lost on back`() {
        val opened = DecryptedTemplate(id = "a", name = "Hello", category = "", content = "Hi", sort_order = 0)
        val state = MutableStateFlow(TemplatesUiState(is_loading = false, draft = opened, opened_draft = opened))
        val vm = mockk<TemplatesViewModel>(relaxed = true)
        every { vm.state } returns state
        show { TemplatesScreen(on_back = {}, vm = vm) }
        state.value = state.value.copy(draft = opened.copy(content = "Hi there"))
        settle()

        press_back()
        assert_asked(1)
        verify(exactly = 0) { vm.cancel_edit() }

        tap(R.string.contact_keep_editing)
        assert_asked(0)

        press_back()
        tap(R.string.discard)
        verify(exactly = 1) { vm.cancel_edit() }
    }

    @Test
    fun `an unchanged template closes without a question`() {
        val opened = DecryptedTemplate(id = "a", name = "Hello", category = "", content = "Hi", sort_order = 0)
        val vm = mockk<TemplatesViewModel>(relaxed = true)
        every { vm.state } returns MutableStateFlow(TemplatesUiState(is_loading = false, draft = opened, opened_draft = opened))
        show { TemplatesScreen(on_back = {}, vm = vm) }

        press_back()

        assert_asked(0)
        verify(exactly = 1) { vm.cancel_edit() }
    }

    @Test
    fun `a changed vacation reply is not lost on back`() {
        val vm = mockk<VacationReplyViewModel>(relaxed = true)
        every { vm.state } returns MutableStateFlow(VacationReplyUiState(is_loading = false, subject = "Away", dirty = true))
        val plan_vm = mockk<PlanLimitsViewModel>(relaxed = true)
        every { plan_vm.state } returns MutableStateFlow(PlanLimitsUiState(is_loading = false))
        every { plan_vm.is_feature_locked(any()) } returns false
        show { VacationReplyScreen(on_back = { left += 1 }, vm = vm, plan_vm = plan_vm) }

        press_back()
        assert_asked(1)
        assertEquals(0, left)

        tap(R.string.discard)
        assertEquals(1, left)
    }

    @Test
    fun `a changed signature is not lost on back`() {
        show {
            signature_edit_modal(
                initial = null,
                seed = null,
                seed_name = "",
                is_open = true,
                addresses = emptyList(),
                all_signatures = emptyList(),
                multi = true,
                on_cancel = { left += 1 },
                on_save = { _, _ -> },
                on_delete = {},
            )
        }
        press_back()
        assert_asked(0)
        assertEquals(1, left)

        rule.onAllNodes(hasSetTextAction())[0].performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("Work")) }
        settle()
        press_back()
        assert_asked(1)
        assertEquals(1, left)

        tap(R.string.discard)
        assertEquals(2, left)
    }

    @Test
    fun `only real edits count as a changed formatted signature`() {
        assertTrue(same_signature_content("<b>Ada</b>\u200B<br>", "<b>Ada</b><br/>", is_html = true))
        assertFalse(same_signature_content("<b>Ada L</b>", "<b>Ada</b>", is_html = true))
        assertFalse(same_signature_content("Ada ", "Ada", is_html = false))
    }

    @Test
    fun `turning off two factor shows what went wrong next to the button`() {
        val vm = mockk<TwoFactorViewModel>(relaxed = true)
        every { vm.state } returns MutableStateFlow(
            TwoFactorUiState(is_loading = false, enabled = true, mode = TwoFactorMode.Disable, error = "It did not work"),
        )
        show { TwoFactorScreen(on_back = {}, vm = vm) }

        rule.onAllNodesWithText("It did not work").assertCountEquals(1)
        val message = rule.onNodeWithText("It did not work").fetchSemanticsNode().positionInRoot.y
        val intro = rule.onNodeWithText(text(R.string.confirm_disable_description)).fetchSemanticsNode().positionInRoot.y
        val button = rule.onNode(hasText(text(R.string.disable_two_factor)) and hasClickAction())
            .fetchSemanticsNode().positionInRoot.y
        assertTrue(message > intro)
        assertTrue(message < button)
    }

    private fun backup_codes_screen(mode: TwoFactorMode): TwoFactorViewModel {
        val vm = mockk<TwoFactorViewModel>(relaxed = true)
        every { vm.state } returns MutableStateFlow(
            TwoFactorUiState(is_loading = false, enabled = true, mode = mode, backup_codes = listOf("ABCD-1234")),
        )
        show { TwoFactorScreen(on_back = { left += 1 }, vm = vm) }
        return vm
    }

    @Test
    fun `back asks before new backup codes are lost`() {
        val vm = backup_codes_screen(TwoFactorMode.SetupComplete)
        rule.onNodeWithText(text(R.string.guard_setup_save_file)).assertExists()

        press_back()
        rule.onNodeWithText(text(R.string.backup_codes_leave_title)).assertExists()
        assertEquals(0, left)

        tap(R.string.go_back)
        rule.onNodeWithText("ABCD-1234").assertExists()
        assertEquals(0, left)
        verify(exactly = 0) { vm.acknowledge_backup_codes() }
    }

    @Test
    fun `the back arrow leaves once the backup codes are saved`() {
        val vm = backup_codes_screen(TwoFactorMode.RegenerateComplete)

        rule.onNodeWithTag("back").performSemanticsAction(SemanticsActions.OnClick)
        settle()
        assertEquals(0, left)

        tap(R.string.backup_codes_leave_confirm)
        assertEquals(1, left)
        verify(exactly = 1) { vm.acknowledge_backup_codes() }
    }

    private var asked_message: String? = null
    private var message_on_leaving: String? = null

    private fun password_screen(state: MutableStateFlow<ChangePasswordUiState>) {
        val vm = mockk<ChangePasswordViewModel>(relaxed = true)
        every { vm.state } returns state
        show {
            ChangePasswordScreen(
                on_back = {
                    left += 1
                    message_on_leaving = asked_message
                },
                view_model = vm,
            )
        }
    }

    @Test
    fun `the password page explains the rules and a mismatch`() {
        val state = MutableStateFlow(ChangePasswordUiState(new_password = "Correct horse 9", confirm_password = "Corr"))
        password_screen(state)
        val mismatch = text(R.string.new_password_mismatch)

        rule.onAllNodesWithText(text(R.string.onboarding_password_subtitle).trimEnd('.'), useUnmergedTree = true)
            .assertCountEquals(1)
        rule.onAllNodesWithText(mismatch, useUnmergedTree = true).assertCountEquals(0)

        state.value = state.value.copy(confirm_password = "Correct horse 8")
        settle()
        rule.onAllNodesWithText(mismatch, useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun `a changed password is confirmed`() {
        mockkObject(app_toast)
        try {
            every { app_toast.show(any<String>()) } answers { asked_message = firstArg() }
            val state = MutableStateFlow(ChangePasswordUiState())
            password_screen(state)

            state.value = state.value.copy(success = true)
            settle()
        } finally {
            unmockkObject(app_toast)
        }

        assertEquals(1, left)
        assertEquals(text(R.string.password_changed), message_on_leaving)
    }
}
